package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertValue;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Interrupts (docs/region-storage-format.md, section 9.3), on real {@code FileChannel}s: an interrupted reader gets
 * the typed error with its interrupt status kept, the other readers reopen the shared channel and carry on, and an
 * interrupted commit fails only its own files.
 */
class InterruptTest {
    static StorageConfig config() {
        return StorageConfig.builder("test:regions").store(Fx.CUBES, null).build();
    }

    static Map<Key, byte[]> values(int n) {
        Map<Key, byte[]> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            m.put(Key.of(i % 16, i / 16 % 16, i / 256), value("value " + i + " ", 200 + i));
        }
        return m;
    }

    @Test
    void anInterruptedReaderGetsTheTypedErrorAndKeepsItsStatus(@TempDir Path dir) throws Exception {
        Map<Key, byte[]> v = values(64);
        try (StorageGroup g = StorageGroup.open(dir, config())) {
            assertCommitted(commit(g, v));
            Store s = g.store("cubes");
            Thread.currentThread().interrupt();
            StorageInterruptedException e = assertThrows(StorageInterruptedException.class,
                    () -> s.read(Key.of(0, 0, 0)));
            assertTrue(Thread.interrupted(), "the interrupt status was cleared");
            assertInstanceOf(ClosedByInterruptException.class, e.getCause());
            // The next read reopens the channel.
            assertValue(s, Key.of(0, 0, 0), v.get(Key.of(0, 0, 0)));
        }
    }

    @Test
    void otherReadersCarryOnWhileReadersAreInterrupted(@TempDir Path dir) throws Exception {
        Map<Key, byte[]> v = values(256);
        List<Key> keys = List.copyOf(v.keySet());
        try (StorageGroup g = StorageGroup.open(dir, config())) {
            assertCommitted(commit(g, v));
            Store s = g.store("cubes");
            AtomicBoolean stop = new AtomicBoolean();
            ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
            AtomicLong reads = new AtomicLong();
            Thread[] readers = new Thread[6];
            for (int t = 0; t < readers.length; t++) {
                int seed = t;
                readers[t] = new Thread(() -> {
                    int i = seed;
                    while (!stop.get()) {
                        Key k = keys.get(i++ % keys.size());
                        try {
                            ReadResult r = s.read(k);
                            if (!(r instanceof ReadResult.Present p) || !java.util.Arrays.equals(p.value(), v.get(k))) {
                                errors.add(new AssertionError(k + " read " + r));
                            }
                            reads.incrementAndGet();
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    }
                });
                readers[t].start();
            }
            int interrupted = 0;
            for (int n = 0; n < 300; n++) {
                Thread.currentThread().interrupt();
                try {
                    s.read(keys.get(n % keys.size()));
                } catch (StorageInterruptedException e) {
                    interrupted++;
                }
                assertTrue(Thread.interrupted());
            }
            Thread.sleep(50);
            stop.set(true);
            for (Thread t : readers) {
                t.join(10_000);
            }
            assertTrue(errors.isEmpty(), () -> errors.size() + " reader errors, first: " + errors.peek());
            assertEquals(300, interrupted);
            assertTrue(reads.get() > 300, "the other readers made " + reads.get() + " reads");
            long generations = s.file(Key.of(0, 0, 0)).reader.generation();
            assertTrue(generations <= 301 + 1, "reopened " + generations + " times for 300 interrupts");
        }
    }

    @Test
    void anInterruptedCommitFailsItsFilesAndALaterRoundCommits(@TempDir Path dir) throws Exception {
        Map<Key, byte[]> v = values(32);
        try (StorageGroup g = StorageGroup.open(dir, config())) {
            assertCommitted(commit(g, v));
            Store s = g.store("cubes");
            Round r = g.round();
            r.put(s, Key.of(0, 0, 0), value("new", 300));
            Thread.currentThread().interrupt();
            RoundResult res = r.commit();
            assertTrue(Thread.interrupted(), "the interrupt status was cleared");
            r.close();
            assertFalse(res.allCommitted());
            assertNotNull(res.files().get(0).failure());
            assertValue(s, Key.of(0, 0, 0), v.get(Key.of(0, 0, 0)));
            assertCommitted(commit(g, Map.of(Key.of(0, 0, 0), value("new", 300))));
            assertValue(s, Key.of(0, 0, 0), value("new", 300));
        }
        try (StorageGroup g = StorageGroup.open(dir, config())) {
            assertValue(g.store("cubes"), Key.of(0, 0, 0), value("new", 300));
            assertValue(g.store("cubes"), Key.of(1, 0, 0), v.get(Key.of(1, 0, 0)));
        }
    }
}
