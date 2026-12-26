package dev.orthlib.minecraft.geometry;

import dev.orthlib.api.geometry.PickResult;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.Segment3;
import dev.orthlib.api.geometry.ShapeHit;
import dev.orthlib.api.geometry.ShapeSet;
import java.util.Objects;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * Picking on the game's types, on both sides: a trace of a {@link ShapeSet} that
 * answers the game's {@link RayTraceResult}, the typed hit read back from it, and
 * the player's reach, in two rules named apart. Common side: no client class or member is used, so a
 * dedicated server can call it.
 *
 * <p>Client and server get the same hit when they trace the same shapes along the
 * same segment; which shapes a block has stays the consumer's policy.
 */
public final class GamePicking {
    private GamePicking() {}

    /**
     * Traces the segment from {@code start} to {@code end}, in world coordinates,
     * against {@code shapes}, given in the coordinates of the block at {@code pos}:
     * the job of the game's {@code Block.collisionRayTrace}. The segment is moved to
     * the block before picking and the hit moved back, as the game's own block
     * trace does.
     *
     * <p>A hit is a block result at {@code pos} with the hit point, the facing of the
     * hit's outward normal as {@code sideHit}, the {@link ShapeHit} as
     * {@code hitInfo} and its shape index as {@code subHit}. The result's
     * {@code hitVec} is in world coordinates; the {@code ShapeHit}'s position is
     * in the block's own coordinates, as its shapes are. A miss is
     * {@code null}, as the game answers. So is a segment of no length, and a pick
     * the geometry refuses on numeric grounds: this method never throws into the
     * game for its input's numbers.
     */
    public static <T> @Nullable RayTraceResult trace(ShapeSet<T> shapes, BlockPos pos, Vec3d start, Vec3d end) {
        Objects.requireNonNull(shapes);
        Objects.requireNonNull(pos);
        Objects.requireNonNull(start);
        Objects.requireNonNull(end);
        PickResult<T> result;
        try {
            Segment3 segment = new Segment3(
                    new Point3(start.x - pos.getX(), start.y - pos.getY(), start.z - pos.getZ()),
                    new Point3(end.x - pos.getX(), end.y - pos.getY(), end.z - pos.getZ()));
            result = shapes.pick(segment);
        } catch (IllegalArgumentException refused) {
            return null;
        }
        if (!(result instanceof PickResult.Hit<T>(ShapeHit<T> hit))) return null;
        Point3 at = hit.position();
        var game = new RayTraceResult(new Vec3d(at.x() + pos.getX(), at.y() + pos.getY(), at.z() + pos.getZ()),
                facing(hit.normal()), pos);
        game.hitInfo = hit;
        game.subHit = hit.shapeIndex();
        return game;
    }

    /** The hit a {@link #trace} put in {@code result}, or {@code null} if it holds none. */
    public static @Nullable ShapeHit<?> shapeHit(@Nullable RayTraceResult result) {
        return result != null && result.hitInfo instanceof ShapeHit<?> hit ? hit : null;
    }

    /**
     * The hit a {@link #trace} put in {@code result} if its value is a {@code type},
     * or {@code null}.
     */
    @SuppressWarnings("unchecked")
    public static <T> @Nullable ShapeHit<T> shapeHit(@Nullable RayTraceResult result, Class<T> type) {
        Objects.requireNonNull(type);
        ShapeHit<?> hit = shapeHit(result);
        return hit != null && type.isInstance(hit.value()) ? (ShapeHit<T>) hit : null;
    }

    /**
     * The reach of the player's crosshair: the {@code REACH_DISTANCE} attribute,
     * less 0.5 outside creative, in the game's float arithmetic, as the client's
     * {@code PlayerControllerMP.getBlockReachDistance} computes it. It is computed
     * here from data both sides hold, so it is the same on both sides: <b>use this
     * reach when client and server must get the same hit</b>, for a server re-trace
     * of what the player aimed at.
     */
    public static double crosshairReach(EntityPlayer player) {
        Objects.requireNonNull(player);
        return crosshairReach(player.getEntityAttribute(EntityPlayer.REACH_DISTANCE).getAttributeValue(),
                player.capabilities.isCreativeMode);
    }

    /** The crosshair rule on its own: the attribute as a float, less 0.5 outside creative. */
    static double crosshairReach(double attribute, boolean creative) {
        float reach = (float) attribute;
        return creative ? reach : reach - 0.5F;
    }

    /**
     * The server's reach: the raw {@code REACH_DISTANCE} attribute, as the server's
     * {@code PlayerInteractionManager.getBlockReachDistance} returns it. Outside
     * creative it is 0.5 longer than {@link #crosshairReach}, so a trace along it
     * can hit a block the player's crosshair did not reach: <b>it does not give
     * client and server the same hit</b>. Use it to match the server's own limit.
     */
    public static double serverReach(EntityPlayer player) {
        Objects.requireNonNull(player);
        return player.getEntityAttribute(EntityPlayer.REACH_DISTANCE).getAttributeValue();
    }

    /** The player's eyes, where a reach segment starts. */
    public static Vec3d eyes(EntityPlayer player) {
        Objects.requireNonNull(player);
        return new Vec3d(player.posX, player.posY + player.getEyeHeight(), player.posZ);
    }

    /**
     * Where a reach segment ends: {@code reach} along the player's look from
     * {@link #eyes}. The reach is the caller's, {@link #crosshairReach} or
     * {@link #serverReach}.
     */
    public static Vec3d reachEnd(EntityPlayer player, double reach) {
        checkReach(reach);
        Vec3d look = player.getLook(1.0F);
        return along(eyes(player), look, reach);
    }

    private static void checkReach(double reach) {
        if (!Double.isFinite(reach) || reach <= 0) throw new IllegalArgumentException("Reach must be finite and positive");
    }

    /** {@code reach} along {@code look} from {@code eyes}: the sums {@link Vec3d#add} makes, without the call. */
    private static Vec3d along(Vec3d eyes, Vec3d look, double reach) {
        return new Vec3d(eyes.x + look.x * reach, eyes.y + look.y * reach, eyes.z + look.z * reach);
    }

    /**
     * Traces the player's reach segment against the block at {@code pos} alone,
     * through that block's own {@code collisionRayTrace}. A block that traces with
     * {@link #trace} answers with its typed hit. {@code null} on a miss.
     */
    public static @Nullable RayTraceResult traceBlock(World world, EntityPlayer player, BlockPos pos, double reach) {
        Objects.requireNonNull(world);
        Objects.requireNonNull(pos);
        // The eyes are found once and are both the segment's start and where its end is measured from. The second
        // look at them cost a getEyeHeight, whose flags are two locked reads of the player's data, and a Vec3d.
        checkReach(reach);
        Vec3d look = player.getLook(1.0F);
        Vec3d eyes = eyes(player);
        Vec3d end = along(eyes, look, reach);
        IBlockState state = world.getBlockState(pos);
        return state.collisionRayTrace(world, pos, eyes, end);
    }

    /**
     * Traces the player's reach segment through the player's world, as the game's
     * client-only {@code Entity.rayTrace} does for the crosshair: fluids ignored,
     * blocks without a collision box ignored, the last block passed reported on a
     * miss.
     */
    public static @Nullable RayTraceResult traceView(EntityPlayer player, double reach) {
        checkReach(reach);
        Vec3d look = player.getLook(1.0F);
        Vec3d eyes = eyes(player);
        return player.world.rayTraceBlocks(eyes, along(eyes, look, reach), false, false, true);
    }

    /** The facing nearest an outward unit normal; on equal components X before Y before Z. */
    static EnumFacing facing(Point3 normal) {
        double nx = normal.x(), ny = normal.y(), nz = normal.z();
        double x = Math.abs(nx), y = Math.abs(ny), z = Math.abs(nz);
        // The facings of Facings: west is MIN_X, down MIN_Y, north MIN_Z.
        if (x >= y && x >= z) return nx < 0 ? EnumFacing.WEST : EnumFacing.EAST;
        if (y >= z) return ny < 0 ? EnumFacing.DOWN : EnumFacing.UP;
        return nz < 0 ? EnumFacing.NORTH : EnumFacing.SOUTH;
    }
}
