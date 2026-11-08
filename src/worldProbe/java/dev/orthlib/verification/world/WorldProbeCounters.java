package dev.orthlib.verification.world;

import net.minecraft.world.World;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Probe-only counters at the public owner storage and generation boundaries. */
final class WorldProbeCounters {
    static final AtomicLong STORAGE_INSTANCES = new AtomicLong();
    static final AtomicLong READ_COLUMN = new AtomicLong();
    static final AtomicLong READ_CUBE = new AtomicLong();
    static final AtomicLong EXISTS_COLUMN = new AtomicLong();
    static final AtomicLong EXISTS_CUBE = new AtomicLong();
    static final AtomicLong GENERATE_COLUMN = new AtomicLong();
    static final AtomicLong GENERATE_CUBE = new AtomicLong();
    static final AtomicLong POPULATE = new AtomicLong();
    private static final Set<World> STORAGE_WORLDS = Collections.newSetFromMap(new IdentityHashMap<>());

    private WorldProbeCounters() { }

    static synchronized void storageCreated(World world) {
        if (STORAGE_WORLDS.size() >= 8) throw new IllegalStateException("Excessive fixture world storage instances");
        STORAGE_WORLDS.add(world);
    }

    static synchronized boolean hasStorage(World world) { return STORAGE_WORLDS.contains(world); }

    static Map<String, Long> snapshot() {
        var result = new LinkedHashMap<String, Long>();
        result.put("readColumn", READ_COLUMN.get());
        result.put("readCube", READ_CUBE.get());
        result.put("existsColumn", EXISTS_COLUMN.get());
        result.put("existsCube", EXISTS_CUBE.get());
        result.put("generateColumn", GENERATE_COLUMN.get());
        result.put("generateCube", GENERATE_CUBE.get());
        result.put("populate", POPULATE.get());
        return Map.copyOf(result);
    }
}
