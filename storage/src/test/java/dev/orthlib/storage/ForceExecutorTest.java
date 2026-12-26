package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertValue;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.cubeFile;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.FileChannelIo;
import dev.orthlib.storage.io.IoEvent;
import java.io.IOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A separate force executor (docs/region-storage-format.md, sections 6.3, 9.2 and 9.3): a round publishes only after
 * every force has returned, a refusal fails a round's files without counting, an interrupt of a force thread fails
 * only its file, an executor that cannot start a thread is joined before the error leaves the round, and the open-file
 * budget sorts safely while other threads use the files.
 */
class ForceExecutorTest {
    static final Key A = Key.of(0, 0, 0);
    static final Key B = Key.of(16, 0, 0);
    static final Key C = Key.of(32, 0, 0);
    static final Path FILE_A = cubeFile(0, 0, 0);
    static final Path FILE_B = cubeFile(1, 0, 0);

    /** No file publishes while another file of its round is still forcing on another thread. */
    @Test
    void aRoundPublishesOnlyAfterEveryForceHasReturned() throws Exception {
        AtomicBoolean armed = new AtomicBoolean();
        CountDownLatch bForcing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch aForced = new CountDownLatch(1);
        HookIo io = new HookIo(Fx.memory());
        io.hook((path, op, writable) -> {
            if (op == HookIo.Op.FORCE && path.equals(FILE_B) && armed.get()) {
                bForcing.countDown();
                try {
                    release.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
        });
        try (StorageGroup g = Fx.open(io, c -> c.forceExecutor(Thread::startVirtualThread).listener(e -> {
            if (e.op() == IoEvent.Op.FORCE && e.path().equals(FILE_A) && e.failure() == null && armed.get()) {
                aForced.countDown();
            }
        }))) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, Map.of(A, value("a1", 100), B, value("b1", 100))));
            armed.set(true);
            CompletableFuture<RoundResult> round = CompletableFuture.supplyAsync(() -> {
                try {
                    return commit(g, Map.of(A, value("a2", 100), B, value("b2", 100)));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
            try {
                assertTrue(bForcing.await(10, TimeUnit.SECONDS), "B's force did not start");
                assertTrue(aForced.await(10, TimeUnit.SECONDS), "A's force did not return");
                // A is durable, but its round is not done: neither the round nor a reader may see it yet.
                Thread.sleep(200);
                assertFalse(round.isDone(), "the round returned while B was still forcing");
                CompletableFuture<byte[]> read = CompletableFuture.supplyAsync(() -> {
                    try {
                        return ((ReadResult.Present) s.read(A)).value();
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                });
                org.junit.jupiter.api.Assertions.assertArrayEquals(value("a1", 100), read.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertCommitted(round.get(10, TimeUnit.SECONDS));
            assertValue(s, A, value("a2", 100));
            assertValue(s, B, value("b2", 100));
        }
    }

    /** A refusal fails the round's files for that round only: three refused rounds do not fail a file for good. */
    @Test
    void aRefusingForceExecutorFailsTheRoundAndDoesNotCount() throws Exception {
        AtomicBoolean refuse = new AtomicBoolean();
        Executor forces = r -> {
            if (refuse.get()) {
                throw new RejectedExecutionException("saturated");
            }
            Thread.startVirtualThread(r);
        };
        try (StorageGroup g = Fx.open(Fx.memory(), c -> c.forceExecutor(forces))) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, Map.of(A, value("a1", 100), B, value("b1", 100))));
            refuse.set(true);
            for (int i = 0; i < 4; i++) {
                RoundResult r = commit(g, Map.of(A, value("lost" + i, 100), B, value("lost" + i, 100)));
                assertEquals(2, r.files().size());
                for (RoundResult.FileResult f : r.files()) {
                    ExecutorRefusedException e = assertInstanceOf(ExecutorRefusedException.class, f.failure());
                    assertInstanceOf(RejectedExecutionException.class, e.getCause());
                }
                assertValue(s, A, value("a1", 100));
                assertValue(s, B, value("b1", 100));
            }
            refuse.set(false);
            assertCommitted(commit(g, Map.of(A, value("a2", 100), B, value("b2", 100))));
            assertValue(s, A, value("a2", 100));
            assertValue(s, B, value("b2", 100));
        }
    }

    /** A force executor that is shut down is refused when the group is built, and when a round starts. */
    @Test
    void aShutDownExecutorIsRefusedAtBuildAndAtRoundStart() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        pool.shutdown();
        assertThrows(IllegalArgumentException.class, () -> Fx.config(Fx.memory()).forceExecutor(pool).build());
        assertThrows(IllegalArgumentException.class, () -> Fx.config(Fx.memory()).executor(pool).build());

        ExecutorService live = Executors.newFixedThreadPool(2);
        PowerLossIo mem = Fx.memory();
        AtomicInteger writes = new AtomicInteger();
        try (StorageGroup g = Fx.open(mem, c -> c.forceExecutor(live).listener(e -> {
            if (e.op() == IoEvent.Op.WRITE && e.path().toString().endsWith(".region")) {
                writes.incrementAndGet();
            }
        }))) {
            assertCommitted(commit(g, Map.of(A, value("a1", 100))));
            live.shutdown();
            int before = writes.get();
            RoundResult r = commit(g, Map.of(A, value("a2", 100), B, value("b2", 100)));
            assertEquals(2, r.files().size());
            for (RoundResult.FileResult f : r.files()) {
                assertInstanceOf(ExecutorRefusedException.class, f.failure());
            }
            assertEquals(before, writes.get(), "a refused round wrote to a region file");
            assertValue(g.store("cubes"), A, value("a1", 100));
        } finally {
            live.shutdownNow();
        }
    }

    /**
     * {@code shutdownNow()} interrupts a force that is running: that file fails, the interrupt does not count, and in
     * format 1.1 the round aborts in every file (sections 9.3, 6.4.4). With the force executor shut down, the abort's
     * note stays pending, and the next open decides the round from the roots.
     */
    @Test
    void anInterruptedForceThreadFailsOnlyItsFileAndAbortsTheRound(@TempDir Path dir) throws Exception {
        AtomicBoolean armed = new AtomicBoolean();
        CountDownLatch bForcing = new CountDownLatch(1);
        CountDownLatch othersForced = new CountDownLatch(2);
        HookIo io = new HookIo(FileChannelIo.instance());
        Path fileB = dir.resolve("cubes").resolve("1.0.0.region");
        io.hook((path, op, writable) -> {
            if (op == HookIo.Op.FORCE && path.equals(fileB) && armed.get()) {
                bForcing.countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    // Keep the status, so the force itself sees the interrupt and its channel closes.
                    Thread.currentThread().interrupt();
                }
            }
        });
        ExecutorService pool = Executors.newFixedThreadPool(4);
        StorageConfig config = StorageConfig.builder("test:regions").store(Fx.CUBES, null).io(io)
                .forceExecutor(pool).listener(e -> {
                    if (e.op() == IoEvent.Op.FORCE && armed.get() && e.failure() == null
                            && e.path().toString().endsWith(".region") && !e.path().equals(fileB)) {
                        othersForced.countDown();
                    }
                }).build();
        try (StorageGroup g = StorageGroup.open(dir, config)) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, Map.of(A, value("a1", 100), B, value("b1", 100), C, value("c1", 100))));
            armed.set(true);
            CompletableFuture<RoundResult> round = CompletableFuture.supplyAsync(() -> {
                try {
                    return commit(g, Map.of(A, value("a2", 100), B, value("b2", 100), C, value("c2", 100)));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
            assertTrue(bForcing.await(10, TimeUnit.SECONDS));
            assertTrue(othersForced.await(10, TimeUnit.SECONDS));
            pool.shutdownNow();
            RoundResult r = round.get(10, TimeUnit.SECONDS);
            Map<Path, Throwable> failures = new LinkedHashMap<>();
            for (RoundResult.FileResult f : r.files()) {
                if (!f.committed()) {
                    failures.put(f.file(), f.failure());
                }
            }
            // Format 1.1: the interrupt fails file B only, and B's failure aborts the whole round.
            assertEquals(3, failures.size());
            assertTrue(Interrupts.caused(failures.get(fileB)), () -> "not an interrupt: " + failures.get(fileB));
            assertInstanceOf(ClosedByInterruptException.class, rootCause(failures.get(fileB)));
            for (Map.Entry<Path, Throwable> e : failures.entrySet()) {
                if (!e.getKey().equals(fileB)) {
                    assertInstanceOf(RoundAbortedException.class, e.getValue(), e.getKey().toString());
                }
            }
            assertValue(s, A, value("a1", 100));
            assertValue(s, B, value("b1", 100));
            assertValue(s, C, value("c1", 100));
            assertEquals(0, s.file(B).failures, "the interrupt counted as a failure");
            assertEquals(1, g.counters().abortedRounds());
        } finally {
            pool.shutdownNow();
        }
        try (StorageGroup g = StorageGroup.open(dir, StorageConfig.builder("test:regions").store(Fx.CUBES, null)
                .build())) {
            // The note never became durable, so this open decides the round (section 6.4.4, step 6): all of it
            // or none of it, whichever its roots on disk show.
            Store s = g.store("cubes");
            String v = java.util.Arrays.equals(read(s, A), value("a1", 100)) ? "1" : "2";
            assertValue(s, A, value("a" + v, 100));
            assertValue(s, B, value("b" + v, 100));
            assertValue(s, C, value("c" + v, 100));
            assertCommitted(commit(g, Map.of(A, value("a3", 100), B, value("b3", 100), C, value("c3", 100))));
        }
    }

    /** With a separate force executor, an interrupt of the committing thread mid-round reaches no force. */
    @Test
    void anInterruptOfTheCommittingThreadDoesNotReachTheForces() throws Exception {
        AtomicBoolean armed = new AtomicBoolean();
        HookIo io = new HookIo(Fx.memory());
        Thread[] committer = new Thread[1];
        CountDownLatch interrupted = new CountDownLatch(1);
        io.hook((path, op, writable) -> {
            if (op == HookIo.Op.FORCE && path.equals(FILE_A) && armed.compareAndSet(true, false)) {
                committer[0].interrupt();
                interrupted.countDown();
            }
        });
        try (StorageGroup g = Fx.open(io, c -> c.forceExecutor(Thread::startVirtualThread))) {
            assertCommitted(commit(g, Map.of(A, value("a1", 100))));
            committer[0] = Thread.currentThread();
            armed.set(true);
            RoundResult r = commit(g, Map.of(A, value("a2", 100), B, value("b2", 100)));
            assertEquals(0, interrupted.getCount(), "the hook did not interrupt the committing thread");
            assertTrue(Thread.interrupted(), "the round did not restore the interrupt status");
            assertCommitted(r);
            assertValue(g.store("cubes"), A, value("a2", 100));
        }
    }

    /**
     * An {@link Error} from {@code execute} (a thread that could not be made) leaves the round only after the tasks
     * already submitted have finished, so none of them runs on after the permit is released.
     */
    @Test
    void anErrorFromExecuteWaitsForTheTasksAlreadyStarted() throws Exception {
        AtomicInteger submitted = new AtomicInteger();
        AtomicInteger started = new AtomicInteger();
        AtomicInteger finished = new AtomicInteger();
        AtomicBoolean fail = new AtomicBoolean();
        Executor forces = r -> {
            if (fail.get() && submitted.incrementAndGet() == 3) {
                throw new OutOfMemoryError("unable to create native thread (test)");
            }
            started.incrementAndGet();
            Thread.startVirtualThread(() -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                r.run();
                finished.incrementAndGet();
            });
        };
        try (StorageGroup g = Fx.open(Fx.memory(), c -> c.forceExecutor(forces))) {
            Map<Key, byte[]> puts = new LinkedHashMap<>();
            for (int i = 0; i < 5; i++) {
                puts.put(Key.of(16 * i, 0, 0), value("v" + i, 100));
            }
            assertCommitted(commit(g, puts));
            // A task counts as finished just after the round's join lets go of it: wait for the last ones.
            while (finished.get() < started.get()) {
                Thread.sleep(10);
            }
            finished.set(0);
            fail.set(true);
            assertThrows(OutOfMemoryError.class, () -> commit(g, puts));
            assertEquals(2, finished.get(), "the round's error left before the started tasks finished");
            fail.set(false);
            assertCommitted(commit(g, puts));
        }
    }

    /**
     * The open-file budget sorts files by their last use while readers and the round's tasks update it. Sorting the
     * live values broke TimSort's contract, and its {@code IllegalArgumentException} left {@code commit()}.
     */
    @Test
    void theOpenFileBudgetSortsWhileOtherThreadsUseTheFiles() throws Exception {
        int files = 400;
        List<Key> keys = new ArrayList<>();
        Map<Key, byte[]> puts = new LinkedHashMap<>();
        for (int i = 0; i < files; i++) {
            Key k = Key.of(16 * (i % 20), 16 * (i / 20), 0);
            keys.add(k);
            puts.put(k, value("v" + i, 64));
        }
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        try (StorageGroup g = Fx.open(Fx.memory(),
                c -> c.maxOpenFiles(32).forceExecutor(Thread::startVirtualThread))) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, puts));
            AtomicBoolean stop = new AtomicBoolean();
            List<Thread> readers = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                readers.add(Thread.startVirtualThread(() -> {
                    while (!stop.get()) {
                        try {
                            s.read(keys.get(ThreadLocalRandom.current().nextInt(files)));
                        } catch (Throwable e) {
                            errors.add(e);
                        }
                    }
                }));
            }
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            try {
                while (System.nanoTime() < end && errors.isEmpty()) {
                    try {
                        for (RoundResult.FileResult f : commit(g, puts).files()) {
                            if (!f.committed()) {
                                errors.add(f.failure());
                            }
                        }
                    } catch (RuntimeException e) {
                        errors.add(e);
                    }
                }
            } finally {
                stop.set(true);
                for (Thread t : readers) {
                    t.join();
                }
            }
        }
        assertTrue(errors.isEmpty(), () -> errors.size() + " failures, first: " + errors.peek());
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }

    private static byte[] read(Store s, Key k) throws IOException {
        ReadResult r = s.read(k);
        return assertInstanceOf(ReadResult.Present.class, r, () -> k + " reads " + r).value();
    }
}
