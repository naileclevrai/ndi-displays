package dev.nano.ndidisplays.client.ndi;

import com.mojang.logging.LogUtils;
import me.walkerknapp.devolay.Devolay;
import me.walkerknapp.devolay.DevolayFinder;
import me.walkerknapp.devolay.DevolayReceiver;
import me.walkerknapp.devolay.DevolayRouter;
import me.walkerknapp.devolay.DevolaySource;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side NDI runtime: initialises the NDI library, discovers sources on the
 * network, and owns one {@link NdiStream} per requested source name. Streams that
 * no wall has rendered for a while are shut down automatically.
 *
 * Reception is per-client on purpose — every viewer pulls the stream themselves,
 * exactly like every media server / processor on a real stage network would.
 */
public final class NdiManager {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long STREAM_IDLE_TIMEOUT_MS = 15_000;

    private static volatile boolean initAttempted;
    private static volatile boolean available;
    private static volatile String status = "NDI not initialised";
    private static volatile List<String> sourceNames = List.of();

    private static DevolayFinder finder;
    private static Thread finderThread;
    private static final Map<String, NdiStream> streams = new ConcurrentHashMap<>();
    /** Map-key prefix for receivers the relay uploader forces local, beside the walls' own. */
    private static final String LOCAL_KEY = "\u0000local\u0000";
    /** Set once the finder has had time to see the LAN, so AUTO relay does not fire at startup. */
    private static volatile long discoveryReadyAt = Long.MAX_VALUE;
    private static long lastRelayCheck;

    /** Kept short so a blocking discovery wait cannot stall receiver creation for long. */
    private static final int FIND_WAIT_MS = 500;

    /**
     * Serialises every call into the {@link DevolayFinder}, and guards the lifetime of the
     * {@link DevolaySource} handles it hands out.
     *
     * Two separate hazards need this one lock:
     *
     * 1. Devolay marks {@code getCurrentSources()} synchronized but leaves
     *    {@code waitForSources()} unsynchronized, so without an external lock
     *    {@code NDIlib_find_wait_for_sources} can run on the finder thread while
     *    {@code NDIlib_find_get_current_sources} runs on a receive thread. A single NDI
     *    find instance is not safe for concurrent calls, and the latter also frees the
     *    previous source array while the former may be mutating the same list.
     *
     * 2. {@code getCurrentSources()} calls {@code close()} — and therefore
     *    {@code deallocSource()} — on every handle it returned the previous time, so a
     *    source is only valid between one call and the next. Retaining those handles is a
     *    native use-after-free: {@code new DevolayReceiver(source, …)} reads
     *    {@code structPointer} directly with no closed check, so it would build a receiver
     *    from freed memory.
     *
     * So every read of a DevolaySource happens under this lock, and receivers are
     * constructed before it is released — a receiver copies the source's connection
     * details, so it stays valid once created.
     */
    private static final Object SOURCE_LOCK = new Object();

    private NdiManager() {
    }

    public static synchronized void ensureInit() {
        if (initAttempted) {
            return;
        }
        initAttempted = true;
        try {
            Devolay.loadLibraries();
            finder = new DevolayFinder();
            available = true;
            status = "NDI runtime loaded";
            finderThread = new Thread(NdiManager::runFinderLoop, "NDI-Finder");
            finderThread.setDaemon(true);
            finderThread.start();
            discoveryReadyAt = System.currentTimeMillis() + 3_000;
            LOGGER.info("[ndidisplays] NDI runtime initialised: {}", ndiVersion());
        } catch (Throwable t) {
            available = false;
            status = "NDI runtime not found — install the NDI runtime (ndi.video/tools)";
            LOGGER.warn("[ndidisplays] Could not initialise NDI: {}", t.toString());
        }
    }

    private static void runFinderLoop() {
        while (true) {
            try {
                // Only the names escape this block — they are copied into Java strings
                // while the handles are still alive.
                List<String> names;
                synchronized (SOURCE_LOCK) {
                    finder.waitForSources(FIND_WAIT_MS);
                    DevolaySource[] found = finder.getCurrentSources();
                    names = new ArrayList<>(found.length);
                    for (DevolaySource src : found) {
                        names.add(src.getSourceName());
                    }
                }
                sourceNames = List.copyOf(names);
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                LOGGER.warn("[ndidisplays] NDI finder error: {}", t.toString());
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    /** The loaded NDI runtime's own version string, for diagnosing runtime/binding mismatches. */
    private static String ndiVersion() {
        try {
            return Devolay.getNDIVersion();
        } catch (Throwable t) {
            return "version unavailable";
        }
    }

    public static boolean isAvailable() {
        ensureInit();
        return available;
    }

    public static String getStatus() {
        ensureInit();
        if (!available && dev.nano.ndidisplays.client.relay.RelayClient.isActive()) {
            return "No local NDI runtime — walls use the server relay";
        }
        return status;
    }

    /**
     * Names of every source a wall can show: those visible on this machine's network, plus
     * those the Minecraft server can relay.
     */
    public static List<String> getSourceNames() {
        ensureInit();
        List<String> relayed = dev.nano.ndidisplays.client.relay.RelayClient.catalog();
        if (relayed.isEmpty()) {
            return sourceNames;
        }
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(sourceNames);
        all.addAll(relayed);
        return List.copyOf(all);
    }

    /** Names of the NDI sources visible on this machine's own network only. */
    public static List<String> getLocalSourceNames() {
        ensureInit();
        return sourceNames;
    }

    /** Whether the local finder has had a few seconds to discover the LAN. */
    public static boolean localDiscoveryReady() {
        return System.currentTimeMillis() >= discoveryReadyAt;
    }

    /** Whether a local source matches {@code name} by the same rule receivers connect with. */
    public static boolean hasLocalSource(String name) {
        if (name == null || name.isBlank() || !isAvailable()) {
            return false;
        }
        String needle = name.toLowerCase(Locale.ROOT);
        for (String sourceName : sourceNames) {
            if (sourceName.equals(name) || sourceName.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Points an existing receiver at the source matching {@code name}. Exact match first,
     * then a case-insensitive substring match so "OBS" finds "STAGE-PC (OBS)".
     *
     * The receiver is retargeted with {@code connect()} rather than recreated: every JVM
     * crash observed on NDI 6 has been inside {@code NDIlib_recv_destroy}, so receivers
     * are built once per stream and live until the stream ends. The source handle is only
     * touched inside {@link #SOURCE_LOCK}, because the finder frees the previous poll's
     * handles on every new poll.
     *
     * @return false when NDI is unavailable or no source currently matches
     */
    static boolean connectReceiver(DevolayReceiver receiver, String name) {
        if (name == null || name.isBlank() || !isAvailable()) {
            return false;
        }
        String needle = name.toLowerCase(Locale.ROOT);
        synchronized (SOURCE_LOCK) {
            DevolaySource match = null;
            for (DevolaySource src : finder.getCurrentSources()) {
                String sourceName = src.getSourceName();
                if (sourceName.equals(name)) {
                    match = src;
                    break;
                }
                if (match == null && sourceName.toLowerCase(Locale.ROOT).contains(needle)) {
                    match = src;
                }
            }
            if (match == null) {
                return false;
            }
            receiver.connect(match);
            return true;
        }
    }

    /**
     * Points a router at the source matching {@code name}, or clears it when nothing
     * matches. Same handle-lifetime rule as {@link #connectReceiver}: the DevolaySource is
     * only touched inside {@link #SOURCE_LOCK}, because the finder frees the previous
     * poll's handles on every new poll.
     *
     * @return true when the router is now pointed at a live source
     */
    public static boolean routeTo(DevolayRouter router, String name) {
        if (router == null || !isAvailable()) {
            return false;
        }
        if (name == null || name.isBlank()) {
            router.clearSource();
            return false;
        }
        String needle = name.toLowerCase(Locale.ROOT);
        synchronized (SOURCE_LOCK) {
            DevolaySource match = null;
            for (DevolaySource src : finder.getCurrentSources()) {
                String sourceName = src.getSourceName();
                if (sourceName.equals(name)) {
                    match = src;
                    break;
                }
                if (match == null && sourceName.toLowerCase(Locale.ROOT).contains(needle)) {
                    match = src;
                }
            }
            if (match == null) {
                router.clearSource();
                return false;
            }
            router.setSource(match);
            return true;
        }
    }

    /**
     * Called from renderers; returns null when no name is set, or when the source can come
     * neither from local NDI nor from the server relay.
     *
     * A source this machine cannot receive itself is drawn from the Minecraft server's relay
     * when the server offers it, which works with no NDI runtime installed at all.
     */
    public static NdiStream acquire(String sourceName) {
        if (sourceName == null || sourceName.isBlank()) {
            return null;
        }
        NdiStream stream = streams.get(sourceName);
        if (stream == null) {
            String relay = dev.nano.ndidisplays.client.relay.RelayClient.relayNameFor(sourceName);
            if (relay != null) {
                stream = streams.computeIfAbsent(sourceName, n -> NdiStream.relayed(n, relay));
            } else if (isAvailable()) {
                stream = streams.computeIfAbsent(sourceName, NdiStream::new);
            } else {
                return null;
            }
        }
        stream.touch();
        return stream;
    }

    /** A local receiver regardless of relay settings, for uploading this source to the relay. */
    public static NdiStream acquireLocal(String sourceName) {
        if (sourceName == null || sourceName.isBlank() || !isAvailable()) {
            return null;
        }
        // A wall on this machine already receiving the source locally: share its receiver
        // rather than pulling the same stream off the LAN twice.
        NdiStream stream = streams.get(sourceName);
        if (stream == null || stream.isRelayed()) {
            stream = streams.computeIfAbsent(LOCAL_KEY + sourceName, k -> new NdiStream(sourceName));
        }
        stream.touch();
        return stream;
    }

    /** Relay source names that walls on this client are drawing. */
    public static java.util.Set<String> relayedNames() {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (NdiStream stream : streams.values()) {
            if (stream.isRelayed()) {
                names.add(stream.getRelayName());
            }
        }
        return names;
    }

    /** Every relayed stream fed by relay source {@code relayName}. */
    public static void forEachRelayed(String relayName, java.util.function.Consumer<NdiStream> action) {
        for (NdiStream stream : streams.values()) {
            if (stream.isRelayed() && relayName.equals(stream.getRelayName())) {
                action.accept(stream);
            }
        }
    }

    /** Client tick: shut down streams nothing has rendered recently. */
    public static void tick() {
        dev.nano.ndidisplays.client.relay.RelayClient.tick();
        if (streams.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastRelayCheck > 1_000) {
            lastRelayCheck = now;
            switchSources(now);
        }
        streams.entrySet().removeIf(e -> {
            if (now - e.getValue().getLastUsed() > STREAM_IDLE_TIMEOUT_MS) {
                e.getValue().shutdown();
                return true;
            }
            return false;
        });
    }

    /**
     * Moves a wall between local reception and the relay when that choice changes: the server
     * starts or stops offering a source, the LAN gains or loses it, or the mode is changed.
     * The stream is only dropped here; the next render re-acquires it from the right place.
     */
    private static void switchSources(long now) {
        streams.entrySet().removeIf(e -> {
            if (e.getKey().startsWith(LOCAL_KEY)) {
                return false;
            }
            NdiStream stream = e.getValue();
            String relay = dev.nano.ndidisplays.client.relay.RelayClient.relayNameFor(e.getKey());
            boolean drop;
            if (stream.isRelayed()) {
                drop = !java.util.Objects.equals(relay, stream.getRelayName());
            } else {
                // A local receiver whose source is on the LAN never moves (relayNameFor is null
                // for it in AUTO); one that is waiting on a source the LAN does not have does.
                drop = relay != null && now - stream.getCreatedAt() > 3_000;
            }
            if (drop) {
                stream.shutdown();
            }
            return drop;
        });
    }

    public static void shutdownAll() {
        streams.values().forEach(NdiStream::shutdown);
        streams.clear();
    }
}
