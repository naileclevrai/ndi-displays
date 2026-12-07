# Rendering performance validation

Changes in this pass:

- Shader-pack LED walls retain their baked output while the uploaded video revision,
  geometry, brightness, gamma, crop and transparency remain unchanged. A new video
  frame or a settings change invalidates the cache immediately. Test patterns are static.
- Projector shadow maps share at most 30 updates per second. Measured CPU submission
  time reduces this rate further when shadow passes are expensive, targeting a 15%
  wall-time share. The oldest visible map wins. With multiple projectors, each map
  updates less frequently; shadow resolution is unchanged.
- Automatic camera scheduling stops additional captures when their predicted cost
  would exceed half the target frame period (10 ms at the default 50 FPS target).
  One due capture is still allowed to avoid starvation. An individual capture may
  exceed this budget. The explicit capturesPerFrame override keeps its old behavior.
- The small isolation framebuffer and baked LED wall textures are released on logout,
  including queued block entity references.

## Reproducible in-game checks

Use the same world, player position, resolution, render distance and shader settings
for the original and modified build. Disable VSync / frame caps when comparing
throughput, then repeat with your normal cap to check frame-time spikes.

1. Run `gradlew.bat runClient -PperfLog` with Java 17. Record FPS, capture cost,
   captures/second and delivered feed rates after a warm-up period.
2. Compare no cameras, one watched camera and several watched cameras. Unwatched
   cameras should not start capture work. Check drone and active-camera feeds too.
3. With a shader pack, show a static wall test pattern; then live video. Verify crop,
   gamma, dimmer, pixel density and transparency changes appear immediately.
   A paused source should retain its last frame; changing source should replace it.
4. Compare one and several visible projectors. Move an entity through the beam and
   verify shadows still update, accepting their reduced temporal cadence. Look away,
   wait more than 10 seconds, and return to verify map recreation.
5. Change dimension / leave and rejoin the world; verify feeds and shadows recover.

No measured FPS or memory improvement is claimed until these checks are run in a
real client. CPU timings do not measure asynchronous GPU execution; use a GPU
profiler for GPU-bound scenes.
