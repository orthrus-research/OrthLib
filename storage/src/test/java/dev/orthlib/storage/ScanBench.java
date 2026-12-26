package dev.orthlib.storage;

import java.nio.file.Path;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The scan after an unclean stop (format section 6.4.6), on a real folder: {@code build} writes a group of 10,000 cube
 * files and 1,000 column files and stops without closing it; {@code scan} opens it read-only (which scans and decides
 * in memory, writing nothing, so the group stays unclean) and prints the scan's time from the counters and the
 * open's wall time. Evicting the files' pages between runs (for a cold scan) is the caller's: {@code posix_fadvise}
 * needs no root, but is not in Java.
 *
 * <pre>
 * ScanBench build FOLDER
 * ScanBench scan FOLDER LABEL parallel|serial [REPS [EVICT_COMMAND...]]
 * </pre>
 *
 * <p>With {@code REPS}, the same JVM opens the group that many times, running the evict command (given the folder as
 * its last argument) before each open when one is given: the first open includes class loading and a cold JIT.
 */
public final class ScanBench {
    static final StoreSpec CUBES = StoreSpec.threeAxis("cubes", "cube");
    static final StoreSpec COLUMNS = StoreSpec.twoAxis("columns", "colm");

    private ScanBench() {
    }

    public static void main(String[] a) throws Exception {
        Path folder = Path.of(a[1]);
        switch (a[0]) {
            case "build" -> build(folder);
            case "scan" -> {
                int reps = a.length > 4 ? Integer.parseInt(a[4]) : 1;
                java.util.List<String> evict = new java.util.ArrayList<>(java.util.Arrays.asList(a).subList(
                        Math.min(5, a.length), a.length));
                for (int i = 1; i <= reps; i++) {
                    if (!evict.isEmpty()) {
                        java.util.List<String> cmd = new java.util.ArrayList<>(evict);
                        cmd.add(folder.toString());
                        Process p = new ProcessBuilder(cmd).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
                        if (p.waitFor() != 0) {
                            throw new IllegalStateException("the evict command failed");
                        }
                    }
                    scan(folder, a[2] + " open " + i, a[3].equals("parallel"));
                }
            }
            default -> throw new IllegalArgumentException("build or scan");
        }
    }

    private static StorageConfig.Builder config(ExecutorService force) {
        return StorageConfig.builder("bench:regions").store(CUBES, null).store(COLUMNS, null).forceExecutor(force);
    }

    static void build(Path folder) throws Exception {
        try (ExecutorService force = Executors.newVirtualThreadPerTaskExecutor()) {
            StorageGroup g = StorageGroup.open(folder, config(force).build());
            Random rnd = new Random(11_000);
            int file = 0;
            while (file < 11_000) {
                try (Round r = g.round()) {
                    for (int n = 0; n < 500 && file < 11_000; n++, file++) {
                        byte[] v = new byte[1500 + rnd.nextInt(3000)];
                        rnd.nextBytes(v);
                        if (file < 10_000) {
                            int i = file;
                            for (int k = 0; k < 4; k++) {
                                r.put(g.store("cubes"), Key.of(16 * (i % 100) + k, 16 * ((i / 100) % 10),
                                        16 * (i / 1000)), v);
                            }
                        } else {
                            int i = file - 10_000;
                            r.put(g.store("columns"), Key.of(32 * (i % 100), 32 * (i / 100)), v);
                        }
                    }
                    RoundResult res = r.commit();
                    if (!res.allCommitted()) {
                        throw new IllegalStateException("a round failed: " + res);
                    }
                }
            }
            System.out.println("built " + file + " files; stopping without a close, so the group is unclean");
            Runtime.getRuntime().halt(0);
        }
    }

    static void scan(Path folder, String label, boolean parallel) throws Exception {
        try (ExecutorService force = parallel ? Executors.newVirtualThreadPerTaskExecutor()
                : Executors.newSingleThreadExecutor()) {
            long t0 = System.nanoTime();
            try (StorageGroup g = StorageGroup.open(folder, config(force).readOnly(true).build())) {
                long open = System.nanoTime() - t0;
                StorageGroup.Counters c = g.counters();
                if (c.scans() != 1) {
                    throw new IllegalStateException("the open did not scan: the group is not unclean");
                }
                System.out.printf("%s %s scanMs=%d openMs=%.1f refusedRollbacks=%d%n", label,
                        parallel ? "parallel" : "serial", c.scanMillis(), open / 1e6, c.refusedRollbacks());
            }
        }
    }
}
