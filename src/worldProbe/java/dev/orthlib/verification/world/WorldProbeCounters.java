package dev.orthlib.verification.world;

import io.github.opencubicchunks.cubicchunks.core.server.chunkio.RegionsCubeStorage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Probe-only counters at the public owner generation boundary. The owner storage is read through its own counters. */
final class WorldProbeCounters {
    static final AtomicLong GENERATE_COLUMN = new AtomicLong();
    static final AtomicLong GENERATE_CUBE = new AtomicLong();
    static final AtomicLong POPULATE = new AtomicLong();
    private WorldProbeCounters() { }

    /** The counters now, with the given world storage's reads (zero for none: a client has no storage). */
    static Map<String, Long> snapshot(RegionsCubeStorage owner) {
        var result = new LinkedHashMap<String, Long>();
        var stored = owner == null ? null : owner.counters();
        result.put("storageReads", stored == null ? 0L : stored.reads());
        result.put("storageReadMisses", stored == null ? 0L : stored.readMisses());
        result.put("generateColumn", GENERATE_COLUMN.get());
        result.put("generateCube", GENERATE_CUBE.get());
        result.put("populate", POPULATE.get());
        return Map.copyOf(result);
    }
}
