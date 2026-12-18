package dev.orthlib.verification.world;

import io.github.opencubicchunks.cubicchunks.api.util.CubePos;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubeProvider;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import java.util.function.Predicate;

/** Separate public seam instrument; never inserted into the native world's provider fields. */
final class WorldProbeFacade implements ICubicWorld {
    private final ICubicWorld world;
    private final ICubeProvider actual;
    private final ICube forced;
    private final boolean force;
    private int loadedLookups;
    private int forbiddenCalls;
    private final ICubeProvider provider = new ICubeProvider() {
        @Override public ICube getLoadedCube(int x, int y, int z) {
            loadedLookups++;
            return force ? forced : actual.getLoadedCube(x, y, z);
        }
        @Override public ICube getLoadedCube(CubePos pos) { return getLoadedCube(pos.getX(), pos.getY(), pos.getZ()); }
        @Override public ICube getCube(int x, int y, int z) { throw forbidden(); }
        @Override public ICube getCube(CubePos pos) { throw forbidden(); }
        @Override public Chunk getLoadedColumn(int x, int z) { throw forbidden(); }
        @Override public Chunk provideColumn(int x, int z) { throw forbidden(); }
    };

    WorldProbeFacade(ICubicWorld world) { this(world, null, false); }
    WorldProbeFacade(ICubicWorld world, ICube selected) { this(world, selected, true); }
    private WorldProbeFacade(ICubicWorld world, ICube selected, boolean force) {
        this.world = world;
        actual = world.getCubeCache();
        forced = selected;
        this.force = force;
    }
    int loadedLookups() { return loadedLookups; }
    int forbiddenCalls() { return forbiddenCalls; }
    private IllegalStateException forbidden() {
        forbiddenCalls++;
        return new IllegalStateException("Forbidden world or provider call in loaded-only seam fixture");
    }

    @Override public boolean isCubicWorld() { return world.isCubicWorld(); }
    @Override public ICubeProvider getCubeCache() { return provider; }
    @Override public int getMinHeight() { return world.getMinHeight(); }
    @Override public int getMaxHeight() { return world.getMaxHeight(); }
    @Override public int getActualHeight() { throw forbidden(); }
    @Override public boolean testForCubes(CubePos start, CubePos end, Predicate<? super ICube> predicate) { throw forbidden(); }
    @Override public ICube getCubeFromCubeCoords(int x, int y, int z) { throw forbidden(); }
    @Override public ICube getCubeFromBlockCoords(BlockPos pos) { throw forbidden(); }
    @Override public int getEffectiveHeight(int x, int z) { throw forbidden(); }
    @Override public boolean isBlockColumnLoaded(BlockPos pos) { throw forbidden(); }
    @Override public boolean isBlockColumnLoaded(BlockPos pos, boolean allowEmpty) { throw forbidden(); }
    @Override public int getMinGenerationHeight() { throw forbidden(); }
    @Override public int getMaxGenerationHeight() { throw forbidden(); }
}
