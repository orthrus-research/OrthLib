package dev.orthlib.verification.world;

import io.github.opencubicchunks.cubicchunks.api.util.CubePos;
import io.github.opencubicchunks.cubicchunks.api.world.storage.ICubicStorage;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** A bounded, disposable native fixture store; never used with an existing save. */
final class WorldProbeStorage implements ICubicStorage {
    private final Map<ChunkPos, NBTTagCompound> columns = new HashMap<>();
    private final Map<CubePos, NBTTagCompound> cubes = new HashMap<>();
    private boolean closed;

    WorldProbeStorage() { WorldProbeCounters.STORAGE_INSTANCES.incrementAndGet(); }

    @Override public synchronized boolean columnExists(ChunkPos pos) {
        requireOpen();
        WorldProbeCounters.EXISTS_COLUMN.incrementAndGet();
        return columns.containsKey(pos);
    }

    @Override public synchronized boolean cubeExists(CubePos pos) {
        requireOpen();
        WorldProbeCounters.EXISTS_CUBE.incrementAndGet();
        return cubes.containsKey(pos);
    }

    @Override public synchronized NBTTagCompound readColumn(ChunkPos pos) {
        requireOpen();
        WorldProbeCounters.READ_COLUMN.incrementAndGet();
        return copy(columns.get(pos));
    }

    @Override public synchronized NBTTagCompound readCube(CubePos pos) {
        requireOpen();
        WorldProbeCounters.READ_CUBE.incrementAndGet();
        return copy(cubes.get(pos));
    }

    @Override public synchronized void writeColumn(ChunkPos pos, NBTTagCompound nbt) {
        requireOpen();
        bounded(columns, pos);
        columns.put(pos, nbt.copy());
    }

    @Override public synchronized void writeCube(CubePos pos, NBTTagCompound nbt) {
        requireOpen();
        bounded(cubes, pos);
        cubes.put(pos, nbt.copy());
    }

    @Override public synchronized void forEachColumn(Consumer<ChunkPos> action) {
        requireOpen();
        columns.keySet().forEach(action);
    }

    @Override public synchronized void forEachCube(Consumer<CubePos> action) {
        requireOpen();
        cubes.keySet().forEach(action);
    }

    @Override public synchronized void flush() { requireOpen(); }

    @Override public synchronized void close() {
        requireOpen();
        closed = true;
        columns.clear();
        cubes.clear();
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Fixture storage is closed");
    }

    private static NBTTagCompound copy(NBTTagCompound value) { return value == null ? null : value.copy(); }

    private static <K> void bounded(Map<K, ?> entries, K key) {
        if (entries.size() >= 8192 && !entries.containsKey(key))
            throw new IllegalStateException("Native world fixture exceeded its storage bound");
    }
}
