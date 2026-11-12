package dev.nano.ndidisplays.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.Map;

/**
 * Flying bumper of an LED wall: the steel header bar bolted on top of the first row of
 * cabinets, the one point a real wall is lifted by. A square tube runs the width of the
 * cabinet under it, a pickup plate with a hole stands on the tube, and a bow shackle goes
 * through the hole for the hook of a chain hoist. Under a truss the shackle gives way to a
 * truss adapter: two straps up to a half-coupler on the bottom chord.
 *
 * <p>The bar sits in the cell above a cabinet, on the cabinet's own plane (the back of the
 * cell, like {@link LedPanelBlock}), so {@link #FACING} is the facing of the screen it
 * carries. Bumpers side by side on one wall join into one bar ({@link #JOINED_LEFT},
 * {@link #JOINED_RIGHT}): the end plates only close the outer ends.
 *
 * <p>Concert Stage Craft carries it as a hoist load (namespace {@code ndi*} and the
 * {@code concertstage:hoist_load} tag) with the cabinets hanging under it, and draws its
 * hook down onto the shackle ({@link #shackleCrown}, see
 * {@link dev.nano.ndidisplays.compat.concertstage.CscHoists}).
 */
public class LedBumperBlock extends HorizontalDirectionalBlock {

    /** Another bumper of the same wall on the viewer's left: the left end plate goes. */
    public static final BooleanProperty JOINED_LEFT = BooleanProperty.create("joined_left");
    /** Another bumper of the same wall on the viewer's right. */
    public static final BooleanProperty JOINED_RIGHT = BooleanProperty.create("joined_right");
    /** A truss right above: the bar hangs on a truss adapter instead of a shackle. */
    public static final BooleanProperty CLAMPED = BooleanProperty.create("clamped");

    /**
     * Where the hook of a hoist bears, in the north-authored model frame (px): the inside of the
     * shackle bow, over the pickup hole, on the cabinet plane.
     */
    public static final double CROWN_X = 8.0, CROWN_Y = 7.4, CROWN_Z = 14.75;

    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> SHAPES_CLAMPED = new EnumMap<>(Direction.class);

    static {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            VoxelShape bar = Shapes.or(box(d, 0, 0, 13.25, 16, 3.2, 16), box(d, 1, 3, 14.4, 15, 5.5, 15.1));
            SHAPES.put(d, Shapes.or(bar, box(d, 7.4, 3.8, 13.3, 8.6, 8.2, 16)));
            SHAPES_CLAMPED.put(d, Shapes.or(bar, box(d, 6.5, 3.8, 13.3, 9.5, 16, 16)));
        }
    }

    public LedBumperBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(JOINED_LEFT, false)
                .setValue(JOINED_RIGHT, false)
                .setValue(CLAMPED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, JOINED_LEFT, JOINED_RIGHT, CLAMPED);
    }

    /**
     * North-authored box (px) turned to {@code facing}, the same turn as the blockstate's
     * {@code y} rotation: east is 90, south 180, west 270.
     */
    static VoxelShape box(Direction facing, double x0, double y0, double z0, double x1, double y1, double z1) {
        return switch (facing) {
            case SOUTH -> Block.box(16 - x1, y0, 16 - z1, 16 - x0, y1, 16 - z0);
            case EAST -> Block.box(16 - z1, y0, x0, 16 - z0, y1, x1);
            case WEST -> Block.box(z0, y0, 16 - x1, z1, y1, 16 - x0);
            default -> Block.box(x0, y0, z0, x1, y1, z1);
        };
    }

    /** A north-authored point (px) turned to {@code facing}, in blocks within the cell. */
    static Vec3 turn(Direction facing, double x, double y, double z) {
        return switch (facing) {
            case SOUTH -> new Vec3((16 - x) / 16.0, y / 16.0, (16 - z) / 16.0);
            case EAST -> new Vec3((16 - z) / 16.0, y / 16.0, x / 16.0);
            case WEST -> new Vec3(z / 16.0, y / 16.0, (16 - x) / 16.0);
            default -> new Vec3(x / 16.0, y / 16.0, z / 16.0);
        };
    }

    /** World point the hook of a hoist bears on when it carries this bumper. */
    public static Vec3 shackleCrown(BlockState state, BlockPos pos) {
        Vec3 local = turn(state.getValue(FACING), CROWN_X, CROWN_Y, CROWN_Z);
        return local.add(pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * The cell next to this bumper that is closest to its shackle: the bar hugs the back of its
     * own cell, so a hoist whose hook hangs one cell behind the screen line still reaches it.
     */
    public static BlockPos cellBehind(BlockState state, BlockPos pos) {
        return pos.relative(state.getValue(FACING).getOpposite());
    }

    public static boolean isBumper(BlockState state) {
        return state.getBlock() instanceof LedBumperBlock;
    }

    /**
     * A truss the bar can clamp to: Concert Stage Craft trusses, and any block of another mod
     * whose registry path names a truss (Theatrical's own pipes and trusses). Matched by name so
     * neither mod is a dependency.
     */
    public static boolean isTruss(BlockState state) {
        if (state.isAir() || state.getBlock() instanceof LedBumperBlock) {
            return false;
        }
        ResourceLocation key = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (key.getNamespace().equals("minecraft")) {
            return false;
        }
        String path = key.getPath();
        return path.contains("truss") && !path.contains("base") && !path.contains("stair");
    }

    private BlockState connect(BlockState state, BlockGetter level, BlockPos pos) {
        Direction facing = state.getValue(FACING);
        Direction right = facing.getCounterClockWise();
        return state
                .setValue(JOINED_RIGHT, sameWall(level.getBlockState(pos.relative(right)), facing))
                .setValue(JOINED_LEFT, sameWall(level.getBlockState(pos.relative(right.getOpposite())), facing))
                .setValue(CLAMPED, isTruss(level.getBlockState(pos.above())));
    }

    private static boolean sameWall(BlockState other, Direction facing) {
        return other.getBlock() instanceof LedBumperBlock && other.getValue(FACING) == facing;
    }

    @Override
    @Nullable
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState below = ctx.getLevel().getBlockState(ctx.getClickedPos().below());
        Direction facing;
        if (below.getBlock() instanceof LedPanelBlock && !below.getValue(LedPanelBlock.DIAGONAL)) {
            facing = below.getValue(LedPanelBlock.FACING);      // the bar takes the plane of its cabinet
        } else if (below.getBlock() instanceof LedBumperBlock) {
            facing = below.getValue(FACING);
        } else {
            facing = ctx.getHorizontalDirection().getOpposite();
        }
        return connect(defaultBlockState().setValue(FACING, facing), ctx.getLevel(), ctx.getClickedPos());
    }

    @Override
    @SuppressWarnings("deprecation")
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighbor, LevelAccessor level,
                                  BlockPos pos, BlockPos neighborPos) {
        return connect(state, level, pos);
    }

    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return (state.getValue(CLAMPED) ? SHAPES_CLAMPED : SHAPES).get(state.getValue(FACING));
    }
}
