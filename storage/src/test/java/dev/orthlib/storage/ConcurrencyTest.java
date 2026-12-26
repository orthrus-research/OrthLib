package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32C;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The lock-free read path under concurrent commits (docs/region-storage-format.md, section 9.5): readers never see a
 * torn or foreign value, never see a corrupt result, and never see a key go back to an older round, while rounds
 * rewrite, delete and grow values, reuse freed space, truncate files and evict handles.
 */
class ConcurrencyTest {
    static final int KEYS = 96;
    static final int ROUNDS = 300;

    /** A value that names its key and round and carries its own checksum. */
    static byte[] value(int key, int round, int length) {
        byte[] b = new byte[Math.max(24, length)];
        byte[] head = ("k" + key + " r" + round + " ").getBytes(StandardCharsets.US_ASCII);
        Random r = new Random(key * 1_000_003L + round);
        r.nextBytes(b);
        System.arraycopy(head, 0, b, 0, Math.min(head.length, 16));
        java.util.Arrays.fill(b, head.length, 16, (byte) ' ');
        if (round % 3 == 0) {
            java.util.Arrays.fill(b, 16, b.length - 4, (byte) 'c'); // compressible, so codec 1 is used too
        }
        CRC32C c = new CRC32C();
        c.update(b, 0, b.length - 4);
        Le.i32(b, b.length - 4, (int) c.getValue());
        return b;
    }

    /** The round a value was written in, or throws when it is not a whole value of this key. */
    static int roundOf(int key, byte[] b) {
        CRC32C c = new CRC32C();
        c.update(b, 0, b.length - 4);
        if (Le.i32(b, b.length - 4) != (int) c.getValue()) {
            throw new AssertionError("torn value for key " + key);
        }
        String head = new String(b, 0, 16, StandardCharsets.US_ASCII).trim();
        String[] p = head.split(" ");
        if (!p[0].equals("k" + key)) {
            throw new AssertionError("key " + key + " holds the value of " + p[0]);
        }
        return Integer.parseInt(p[1].substring(1));
    }

    static Key key(int i) {
        return Key.of(i % 24, i / 24 * 5, i % 7);
    }

    @Test
    void readersSeeWholeValuesThatNeverGoBack(@TempDir Path dir) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Dictionary d = TestDictionaries.small();
        StorageConfig c = StorageConfig.builder("test:regions").store(Fx.CUBES, d).executor(pool).maxOpenFiles(1)
                .build();
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            Store s = g.store("cubes");
            AtomicBoolean stop = new AtomicBoolean();
            ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>() {
                private static final long serialVersionUID = 1L;

                @Override
                public boolean add(Throwable t) {
                    return size() < 10 && super.add(t);
                }
            };
            AtomicLong reads = new AtomicLong();
            List<Thread> readers = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                int seed = t;
                Thread th = new Thread(() -> {
                    int[] seen = new int[KEYS];
                    Random r = new Random(seed);
                    while (!stop.get()) {
                        int k = r.nextInt(KEYS);
                        try {
                            ReadResult res = s.read(key(k));
                            switch (res) {
                                case ReadResult.Present p -> {
                                    int round = roundOf(k, p.value());
                                    if (round < seen[k]) {
                                        errors.add(new AssertionError("key " + k + " went back from round "
                                                + seen[k] + " to " + round));
                                    }
                                    seen[k] = round;
                                }
                                case ReadResult.Absent a -> {
                                }
                                case ReadResult.Corrupt x -> errors.add(new AssertionError(x.toString()));
                            }
                            reads.incrementAndGet();
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    }
                });
                th.start();
                readers.add(th);
            }
            Random w = new Random(42);
            for (int round = 1; round <= ROUNDS; round++) {
                try (Round r = g.round()) {
                    for (int n = 0; n < 30; n++) {
                        int k = w.nextInt(KEYS);
                        if (w.nextInt(10) == 0) {
                            r.delete(s, key(k));
                        } else {
                            r.put(s, key(k), value(k, round, 24 + w.nextInt(w.nextInt(10) == 0 ? 20_000 : 1_500)));
                        }
                    }
                    RoundResult res = r.commit();
                    assertTrue(res.allCommitted(), res::toString);
                }
            }
            stop.set(true);
            for (Thread t : readers) {
                t.join(10_000);
            }
            if (!errors.isEmpty()) {
                errors.peek().printStackTrace();
            }
            assertTrue(errors.isEmpty(), () -> errors.size() + " errors, first: " + errors.peek());
            assertTrue(reads.get() > 10_000, "only " + reads.get() + " reads");
            System.out.println("concurrency: " + reads.get() + " reads during " + ROUNDS + " rounds");
        } finally {
            pool.shutdownNow();
        }
        reopenAndCheck(dir, c);
    }

    /**
     * The same workload on the power-loss double, on one thread, checking every value after every round. It once
     * caught the allocator splitting the wrong free extent.
     */
    @Test
    void aLongMixedWorkloadReadsBackAfterEveryRound() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions")
                .store(Fx.CUBES, TestDictionaries.small()).io(io).maxOpenFiles(1).build());
        Store s = g.store("cubes");
        byte[][] expected = new byte[KEYS][];
        Random w = new Random(42);
        for (int round = 1; round <= ROUNDS; round++) {
            try (Round r = g.round()) {
                for (int n = 0; n < 30; n++) {
                    int k = w.nextInt(KEYS);
                    if (w.nextInt(10) == 0) {
                        r.delete(s, key(k));
                        expected[k] = null;
                    } else {
                        expected[k] = value(k, round, 24 + w.nextInt(w.nextInt(10) == 0 ? 20_000 : 1_500));
                        r.put(s, key(k), expected[k]);
                    }
                }
                assertTrue(r.commit().allCommitted());
            }
            for (int k = 0; k < KEYS; k++) {
                if (expected[k] == null) {
                    Fx.assertAbsent(s, key(k));
                } else {
                    Fx.assertValue(s, key(k), expected[k]);
                }
            }
        }
        Store again = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false), c -> StorageConfig.builder(
                "test:regions").store(Fx.CUBES, TestDictionaries.small()).io(c.build().io)).store("cubes");
        for (int k = 0; k < KEYS; k++) {
            if (expected[k] == null) {
                Fx.assertAbsent(again, key(k));
            } else {
                Fx.assertValue(again, key(k), expected[k]);
            }
        }
    }

    private static void reopenAndCheck(Path dir, StorageConfig c) throws IOException {
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            Store s = g.store("cubes");
            for (int k = 0; k < KEYS; k++) {
                ReadResult r = s.read(key(k));
                if (r instanceof ReadResult.Present p) {
                    roundOf(k, p.value());
                } else {
                    assertTrue(r instanceof ReadResult.Absent, r::toString);
                }
            }
        }
    }
}
