package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.Dictionary;
import dev.orthlib.storage.Key;
import dev.orthlib.storage.StorageConfig;
import dev.orthlib.storage.StoreSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import org.jspecify.annotations.Nullable;

/** What the workload and the verifier share: the stores, their dictionaries, and how a group is configured. */
final class SimGroup {
    static final String OWNER_FORMAT = "cubature:regions";
    static final StoreSpec CUBES = StoreSpec.threeAxis("cubes", "cube");
    static final StoreSpec COLUMNS = StoreSpec.twoAxis("columns", "colm");

    /** A store's key in a region file: the store and the region's coordinates. */
    record FileId(String store, int rx, int ry, int rz) {
        static FileId of(String store, Key key) {
            int s = store.equals("cubes") ? CUBES.regionShift() : COLUMNS.regionShift();
            return new FileId(store, key.x() >> s, store.equals("cubes") ? key.y() >> s : 0, key.z() >> s);
        }
    }

    /** A key of a store. */
    record Ref(String store, Key key) {
        FileId file() {
            return FileId.of(store, key);
        }

        @Override
        public String toString() {
            return store + "(" + key.x() + "," + key.y() + "," + key.z() + ")";
        }
    }

    final @Nullable Dictionary cubeDict;
    final @Nullable Dictionary columnDict;
    static final java.util.List<String> DECIDING = java.util.List.of("decide-per-file", "decide-from-cache",
            "skip-range", "drop-range-from-cache");
    /** The control run's engine bug, planted in every group this configures (none: {@code "none"}). */
    final String fault;
    /** The aborted side ({@code --aborts}): every group this configures compacts as early as it can. */
    final boolean compactEarly;

    SimGroup(@Nullable Dictionary cubeDict, @Nullable Dictionary columnDict) {
        this(cubeDict, columnDict, "none", false);
    }

    private SimGroup(@Nullable Dictionary cubeDict, @Nullable Dictionary columnDict, String fault,
            boolean compactEarly) {
        this.cubeDict = cubeDict;
        this.columnDict = columnDict;
        this.fault = fault;
        this.compactEarly = compactEarly;
    }

    SimGroup withFault(String f) {
        if (!PowerLossWorkload.FAULTS.contains(f)) {
            throw new IllegalArgumentException("--fault is one of " + String.join(", ", PowerLossWorkload.FAULTS));
        }
        return new SimGroup(cubeDict, columnDict, f, compactEarly);
    }

    SimGroup compactingEarly(boolean early) {
        return new SimGroup(cubeDict, columnDict, fault, early);
    }

    /** The dictionaries {@code cubes.dict} and {@code columns.dict} of a folder, or none when the folder is null. */
    static SimGroup withDictionaries(@Nullable Path dicts) throws IOException {
        if (dicts == null) {
            return new SimGroup(null, null);
        }
        return new SimGroup(Dictionary.of(Files.readAllBytes(dicts.resolve("cubes.dict"))),
                Dictionary.of(Files.readAllBytes(dicts.resolve("columns.dict"))));
    }

    StorageConfig.Builder config(Executor executor) {
        StorageConfig.Builder b = StorageConfig.builder(OWNER_FORMAT).store(CUBES, cubeDict).store(COLUMNS, columnDict)
                .executor(executor);
        if (compactEarly) {
            dev.orthlib.storage.SimFaults.compactEarly(b);
        }
        // The bugs in how an open decides run in the verifier's opens too; the others only in the workload.
        return DECIDING.contains(fault) ? dev.orthlib.storage.SimFaults.plant(b, fault) : b;
    }

    String dictionaryTag() {
        return sha(cubeDict) + "\t" + sha(columnDict);
    }

    private static String sha(@Nullable Dictionary d) {
        return d == null ? "-" : d.sha256Hex();
    }

    /** A write codec by its command-line name: {@code deflate} (codec 1) or {@code zstd} (codec 2, level 5). */
    static StorageConfig.WriteCodec codec(String name) {
        return switch (name) {
            case "deflate" -> StorageConfig.WriteCodec.DEFLATE;
            case "zstd" -> StorageConfig.WriteCodec.ZSTD;
            default -> throw new IllegalArgumentException("codec is deflate or zstd: " + name);
        };
    }
}
