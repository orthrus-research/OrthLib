package dev.orthlib.minecraft.geometry;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.ShapeSet;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.IChunkProvider;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The player's reach segment and the traces along it, held to the composition they had before the eyes were found
 * once for a trace: the end is the eyes plus the look times the reach, through {@link Vec3d#add}, and the block or
 * the world is traced from the eyes to that end. The player, world and block are made without their constructors and
 * hold only what these calls read; the eye height is the game's own, from the player's flags and size.
 */
class GamePickingReachTest {
    private static final BlockPos MACHINE = new BlockPos(1203, 64, -873);
    private static final ShapeSet<Integer> SHAPES = ShapeSet.of(List.of(
            new IndexedShape<>(0, Bounds3.of(0, 0, 0, 1, 0.5, 1)),
            new IndexedShape<>(1, Bounds3.of(0.25, 0.5, 0.25, 0.75, 1, 0.75))), 8);

    @BeforeAll static void bootstrap() { net.minecraft.init.Bootstrap.register(); }

    /** A player whose flags are fields; the game's getEyeHeight reads them through these overrides. */
    static class Player extends EntityPlayer {
        boolean sneaking, flying;

        Player() { super(null, null); }

        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isSneaking() { return sneaking; }
        @Override public boolean isElytraFlying() { return flying; }
    }

    /** The segments the block was asked to trace, and its answer: GamePicking's trace of its shapes. */
    static final class Machine extends Block {
        final List<Vec3d[]> asked = new ArrayList<>();

        Machine() { super(Material.IRON); }

        @SuppressWarnings("deprecation")
        @Override public @Nullable RayTraceResult collisionRayTrace(
                IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
            asked.add(new Vec3d[] {start, end});
            return GamePicking.trace(SHAPES, pos, start, end);
        }
    }

    /** A world of air with the machine at {@link #MACHINE}. */
    static class OneMachine extends World {
        static IBlockState machine;

        OneMachine() { super(null, null, null, null, false); }

        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return MACHINE.equals(pos) ? machine : Blocks.AIR.getDefaultState();
        }
    }

    private static Machine block;
    private static World world;

    private static void world() throws Exception {
        block = new Machine();
        OneMachine.machine = block.getDefaultState();
        world = allocate(OneMachine.class);
    }

    /** Players two to five blocks from the machine, aiming near it, in every pose that changes the eye height. */
    private static List<Player> players() throws Exception {
        var random = new SplittableRandom(0x06_0e);
        var players = new ArrayList<Player>();
        float[] heights = {1.8F, 1.65F, 0.6F};
        for (int i = 0; i < 400; i++) {
            Player p = allocate(Player.class);
            p.world = world;
            p.capabilities = new net.minecraft.entity.player.PlayerCapabilities();
            p.capabilities.isCreativeMode = i % 6 == 5;
            p.eyeHeight = p.getDefaultEyeHeight();
            p.height = heights[i % 3];
            p.sneaking = i % 4 == 1;
            p.flying = i % 5 == 2;
            set(EntityPlayer.class, p, "sleeping", i % 7 == 3);
            p.getAttributeMap().registerAttribute(EntityPlayer.REACH_DISTANCE).setBaseValue(i % 2 == 0 ? 5.0 : 4.5);
            Vec3d eye = new Vec3d(MACHINE.getX() + random.nextDouble(-2, 3), MACHINE.getY() + random.nextDouble(-1, 2),
                    MACHINE.getZ() - random.nextDouble(2, 5));
            Vec3d aim = new Vec3d(MACHINE.getX() + random.nextDouble(-0.2, 1.2),
                    MACHINE.getY() + random.nextDouble(-0.2, 1.2), MACHINE.getZ() + random.nextDouble(-0.2, 1.2));
            Vec3d look = aim.subtract(eye).normalize();
            p.posX = eye.x;
            p.posY = eye.y - p.getEyeHeight();
            p.posZ = eye.z;
            p.rotationPitch = (float) Math.toDegrees(-Math.asin(look.y));
            p.rotationYaw = p.rotationYawHead = (float) Math.toDegrees(Math.atan2(-look.x, look.z));
            players.add(p);
        }
        return players;
    }

    /** The eyes and the reach end, as they were found: the end through Vec3d.add, the eyes found again for the start. */
    private static Vec3d eyesAsBefore(EntityPlayer player) {
        return new Vec3d(player.posX, player.posY + player.getEyeHeight(), player.posZ);
    }

    private static Vec3d reachEndAsBefore(EntityPlayer player, double reach) {
        Vec3d look = player.getLook(1.0F);
        return eyesAsBefore(player).add(look.x * reach, look.y * reach, look.z * reach);
    }

    private static void assertSame(Vec3d expected, Vec3d actual, String what) {
        assertEquals(Double.doubleToRawLongBits(expected.x), Double.doubleToRawLongBits(actual.x), what + " x");
        assertEquals(Double.doubleToRawLongBits(expected.y), Double.doubleToRawLongBits(actual.y), what + " y");
        assertEquals(Double.doubleToRawLongBits(expected.z), Double.doubleToRawLongBits(actual.z), what + " z");
    }

    private static void assertSame(@Nullable RayTraceResult expected, @Nullable RayTraceResult actual, String what) {
        if (expected == null) {
            assertNull(actual, what);
            return;
        }
        assertNotNull(actual, what);
        assertEquals(expected.typeOfHit, actual.typeOfHit, what);
        assertEquals(expected.getBlockPos(), actual.getBlockPos(), what);
        assertEquals(expected.sideHit, actual.sideHit, what);
        assertEquals(expected.subHit, actual.subHit, what);
        assertEquals(expected.hitInfo, actual.hitInfo, what);
        assertSame(expected.hitVec, actual.hitVec, what + " point");
    }

    @Test void theReachEndIsTheEyesPlusTheLookTimesTheReach() throws Exception {
        world();
        double[] reaches = {5.0, 4.5, 0.25, 1e-3, 64, Math.nextUp(0.0)};
        int poses = 0;
        for (Player player : players()) {
            for (double reach : reaches) {
                assertSame(reachEndAsBefore(player, reach), GamePicking.reachEnd(player, reach), "reach " + reach);
            }
            assertSame(eyesAsBefore(player), GamePicking.eyes(player), "eyes");
            if (player.isSneaking() || player.isPlayerSleeping() || player.height != 1.8F) poses++;
        }
        assertTrue(poses > 200, "poses that change the eye height " + poses);
        for (double reach : new double[] {0, -0.0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> GamePicking.reachEnd(null, reach), "reach " + reach);
        }
    }

    @Test void aBlockIsTracedFromTheEyesToTheReachEnd() throws Exception {
        world();
        int hits = 0;
        for (Player player : players()) {
            for (double reach : new double[] {GamePicking.serverReach(player), GamePicking.crosshairReach(player), 2.5}) {
                Vec3d start = eyesAsBefore(player), end = reachEndAsBefore(player, reach);
                RayTraceResult expected = GamePicking.trace(SHAPES, MACHINE, start, end);
                block.asked.clear();
                RayTraceResult actual = GamePicking.traceBlock(world, player, MACHINE, reach);
                assertEquals(1, block.asked.size(), "one trace of the block");
                assertSame(start, block.asked.get(0)[0], "start");
                assertSame(end, block.asked.get(0)[1], "end");
                assertSame(expected, actual, "reach " + reach);
                if (expected != null) hits++;
            }
        }
        assertTrue(hits > 250 && hits < 1100, "hits and misses " + hits);
        Player player = players().get(0);
        assertThrows(IllegalArgumentException.class, () -> GamePicking.traceBlock(world, player, MACHINE, 0));
        assertThrows(NullPointerException.class, () -> GamePicking.traceBlock(null, player, MACHINE, 5));
        assertThrows(NullPointerException.class, () -> GamePicking.traceBlock(world, player, null, 5));
        assertThrows(NullPointerException.class, () -> GamePicking.traceBlock(world, null, MACHINE, 5));
    }

    @Test void theViewIsTracedFromTheEyesToTheReachEnd() throws Exception {
        world();
        int hits = 0;
        for (Player player : players()) {
            double reach = GamePicking.crosshairReach(player);
            RayTraceResult expected = world.rayTraceBlocks(eyesAsBefore(player), reachEndAsBefore(player, reach),
                    false, false, true);
            RayTraceResult actual = GamePicking.traceView(player, reach);
            assertSame(expected, actual, "view");
            if (expected != null && expected.hitInfo != null) hits++;
        }
        assertTrue(hits > 100, "machine hits " + hits);
        assertThrows(IllegalArgumentException.class, () -> GamePicking.traceView(null, Double.NaN));
        assertThrows(NullPointerException.class, () -> GamePicking.traceView(null, 5));
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        Field instance = unsafe.getDeclaredField("theUnsafe");
        instance.setAccessible(true);
        return (T) unsafe.getMethod("allocateInstance", Class.class).invoke(instance.get(null), type);
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
