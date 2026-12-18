package dev.orthlib.integration.cubature;

import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.WorldObservations;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubeProvider;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Loaded-only observations for the separately qualified, exact Cubature artifact.
 * The host owns the thread, world lifetime and exclusion of mutation during each operation.
 * Returned block states are immutable values; observing them invokes no material, light, tile,
 * collision or other foreign world callback. Snapshots must be reread before acting on them.
 */
public final class CubatureObservations {
    private CubatureObservations() {}

    /**
     * Binds one service to an actual cubic world and its provider. The supplier must return that
     * same world object while current, or null/a replacement after retirement. It must not load,
     * mutate or reenter observation. The identity describes this lifetime, not a block revision.
     *
     * <p>The captured domain is the owner's half-open height range and full integer X/Z storage
     * coordinates. World borders and gameplay movement rules remain consumer policy.</p>
     */
    public static WorldObservations<IBlockState> create(OwnerIdentity identity, ICubicWorld world,
            Runnable requireThread, Supplier<ICubicWorld> currentWorld) {
        Objects.requireNonNull(requireThread).run();
        Objects.requireNonNull(identity);
        Objects.requireNonNull(world);
        Objects.requireNonNull(currentWorld);
        if (!world.isCubicWorld()) throw new IllegalArgumentException("A cubic world is required");
        ICubeProvider provider = Objects.requireNonNull(world.getCubeCache());
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        var domain = new BlockVolume(Integer.MIN_VALUE, minY, Integer.MIN_VALUE,
            (long) Integer.MAX_VALUE + 1, maxY, (long) Integer.MAX_VALUE + 1);
        return new WorldObservations<>(identity, domain, requireThread,
            () -> currentWorld.get() == world && world.isCubicWorld()
                && world.getCubeCache() == provider
                && world.getMinHeight() == minY && world.getMaxHeight() == maxY ? identity : null,
            position -> read(provider, position));
    }

    private static WorldObservations.Cell<IBlockState> read(ICubeProvider provider, BlockPosition position) {
        int cubeX = position.x() >> 4;
        int cubeY = position.y() >> 4;
        int cubeZ = position.z() >> 4;
        ICube cube = provider.getLoadedCube(cubeX, cubeY, cubeZ);
        if (cube == null) return new WorldObservations.Missing<>(WorldObservations.MissingReason.ABSENT);
        // The exact owner's BlankCube rejects every position through this public API.
        if (!cube.containsBlockPos(new BlockPos(position.x(), position.y(), position.z()))) {
            return new WorldObservations.Missing<>(WorldObservations.MissingReason.PLACEHOLDER);
        }
        if (!cube.isCubeLoaded()) return new WorldObservations.Missing<>(WorldObservations.MissingReason.NOT_READY);
        IBlockState state = Objects.requireNonNull(cube.getBlockState(position.x(), position.y(), position.z()));
        if (!cube.isCubeLoaded() || provider.getLoadedCube(cubeX, cubeY, cubeZ) != cube) {
            return new WorldObservations.Missing<>(WorldObservations.MissingReason.NOT_READY);
        }
        return new WorldObservations.Present<>(state);
    }
}
