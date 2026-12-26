package dev.orthlib.storage;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The round commit with its forces on the compression pool (today) against a separate force executor: virtual
 * threads, an unbounded cached pool of platform threads, and a fixed pool of 16. Not a test: run its {@code main} with
 * the classpath {@code :storage:powerLossSimClasspath} writes, on a folder of the file system under test.
 *
 * <p>Arguments: {@code DIR [files=1,8,33] [bytes=32768,262144] [rounds=40] [warmup=3] [pool=3]
 * [arms=pool,virtual,cached,fixed16]}. Each setting (files a
 * round, bytes a file) opens one group per arm under {@code DIR}, rewrites every file of the round in every round, and
 * runs the arms in a rotating order so that each arm runs first as often as the others. It times {@code commit()} of
 * a round whose puts are already made, and prints one line per arm and setting: median, 10th and 90th percentile, min
 * and max in milliseconds, and the bytes allocated per round by platform threads.
 *
 * <p>It measures wall time only. It records no thread or process CPU, so it does not show what the faster arms cost
 * in CPU: a thread started per task, and the carriers the JDK adds while forces pin theirs. The allocation column
 * leaves out virtual threads, so it does not compare the arms either. Virtual threads force a round at once only up
 * to the scheduler's carrier cap ({@code jdk.virtualThreadScheduler.maxPoolSize}, 256 by default); the bench's rounds
 * stay below it.
 */
public final class ForceExecutorBench {
    private static final int RECORDS_PER_FILE = 8;

    private ForceExecutorBench() {
    }

    private record Arm(String name, Executor compression, Executor forces) {
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        Map<String, String> o = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i++) {
            String[] kv = args[i].split("=", 2);
            o.put(kv[0], kv[1]);
        }
        int[] fileCounts = ints(o.getOrDefault("files", "1,8,33"));
        int[] sizes = ints(o.getOrDefault("bytes", "32768,262144"));
        int rounds = Integer.parseInt(o.getOrDefault("rounds", "40"));
        int warmup = Integer.parseInt(o.getOrDefault("warmup", "3"));
        int poolSize = Integer.parseInt(o.getOrDefault("pool", "3"));
        String only = o.getOrDefault("arms", "pool,virtual,cached,fixed16");

        ExecutorService pool = Executors.newFixedThreadPool(poolSize);
        ExecutorService cached = Executors.newCachedThreadPool();
        ExecutorService fixed16 = Executors.newFixedThreadPool(16);
        List<Arm> arms = new ArrayList<>();
        for (String a : only.split(",")) {
            arms.add(switch (a) {
                case "pool" -> new Arm("pool" + poolSize, pool, pool);
                case "virtual" -> new Arm("virtual", pool, Thread::startVirtualThread);
                case "cached" -> new Arm("cached", pool, cached);
                case "fixed16" -> new Arm("fixed16", pool, fixed16);
                default -> throw new IllegalArgumentException("arm " + a);
            });
        }
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        System.out.printf("# java %s, %d rounds after %d warm-up, %d records a file, compression pool %d%n",
                Runtime.version(), rounds, warmup, RECORDS_PER_FILE, poolSize);
        System.out.printf("%-8s %5s %7s %8s %8s %8s %8s %8s %10s%n", "arm", "files", "KiB", "p50", "p10", "p90",
                "min", "max", "alloc B");
        try {
            for (int files : fileCounts) {
                for (int bytes : sizes) {
                    run(dir, files, bytes, rounds, warmup, arms, mx);
                }
            }
        } finally {
            pool.shutdownNow();
            cached.shutdownNow();
            fixed16.shutdownNow();
        }
    }

    private static void run(Path dir, int files, int bytes, int rounds, int warmup, List<Arm> arms,
            com.sun.management.ThreadMXBean mx) throws Exception {
        int n = arms.size();
        StorageGroup[] groups = new StorageGroup[n];
        long[][] times = new long[n][rounds];
        long[] alloc = new long[n];
        Random random = new Random(files * 31L + bytes);
        int recordBytes = bytes / RECORDS_PER_FILE;
        try {
            for (int a = 0; a < n; a++) {
                Path g = dir.resolve(arms.get(a).name() + "-" + files + "-" + bytes);
                Files.createDirectories(g);
                groups[a] = StorageGroup.open(g, StorageConfig.builder("bench:regions")
                        .store(StoreSpec.threeAxis("cubes", "cube"), null).executor(arms.get(a).compression())
                        .forceExecutor(arms.get(a).forces()).build());
            }
            for (int r = -warmup; r < rounds; r++) {
                for (int k = 0; k < n; k++) {
                    int a = Math.floorMod(r + k, n);
                    Store s = groups[a].store("cubes");
                    RoundResult result;
                    long t;
                    long allocated;
                    try (Round round = groups[a].round()) {
                        for (int f = 0; f < files; f++) {
                            for (int i = 0; i < RECORDS_PER_FILE; i++) {
                                round.put(s, Key.of(16 * f, 0, i), value(random, recordBytes));
                            }
                        }
                        long before = mx.getTotalThreadAllocatedBytes();
                        long t0 = System.nanoTime();
                        result = round.commit();
                        t = System.nanoTime() - t0;
                        allocated = mx.getTotalThreadAllocatedBytes() - before;
                    }
                    for (RoundResult.FileResult fr : result.files()) {
                        if (!fr.committed()) {
                            throw new IllegalStateException(fr.file() + " failed", fr.failure());
                        }
                    }
                    if (r >= 0) {
                        times[a][r] = t;
                        alloc[a] += allocated;
                    }
                }
            }
        } finally {
            for (StorageGroup g : groups) {
                if (g != null) {
                    g.close();
                }
            }
        }
        for (int a = 0; a < n; a++) {
            long[] t = times[a].clone();
            Arrays.sort(t);
            System.out.printf("%-8s %5d %7d %8.2f %8.2f %8.2f %8.2f %8.2f %10d%n", arms.get(a).name(), files,
                    bytes / 1024, ms(pct(t, 50)), ms(pct(t, 10)), ms(pct(t, 90)), ms(t[0]), ms(t[t.length - 1]),
                    alloc[a] / rounds);
        }
        System.out.flush();
    }

    /** Half random bytes, half a repeated run, so deflate has something to do and the record stays near its size. */
    private static byte[] value(Random random, int length) {
        byte[] b = new byte[length];
        random.nextBytes(b);
        for (int i = length / 2; i < length; i++) {
            b[i] = (byte) (i & 7);
        }
        return b;
    }

    private static long pct(long[] sorted, int p) {
        return sorted[Math.min(sorted.length - 1, (int) Math.round(p / 100.0 * (sorted.length - 1)))];
    }

    private static double ms(long ns) {
        return ns / 1e6;
    }

    private static int[] ints(String s) {
        return Arrays.stream(s.split(",")).mapToInt(Integer::parseInt).toArray();
    }
}
