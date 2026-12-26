package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertValue;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.cubeFile;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.FileChannelIo;
import dev.orthlib.storage.io.IoEvent;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Interrupts, the open-file budget, what readers may see, and the edges of open: each test reproduces a fault that an
 * earlier version of the engine had.
 */
class HardeningTest {
    private static final Key K = Key.of(0, 0, 0);
    private static final Key K2 = Key.of(1, 0, 0);

    private static StorageConfig.Builder disk(StorageIo io) {
        return StorageConfig.builder("test:regions").store(Fx.CUBES, null).io(io)
                .writeCodec(StorageConfig.WriteCodec.STORED);
    }

    private static Round round(StorageGroup g) {
        try {
            return g.round();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    // ---------------------------------------------------------------- interrupts

    /**
     * An interrupt that lands while the commit thread writes a new epoch reservation used to close the manifest
     * channel, which held the process lock: a second writer could then open the group, and every later round failed.
     */
    @Test
    void anInterruptDuringAnEpochReservationKeepsTheLockAndLaterRoundsCommit(@TempDir Path dir) throws Exception {
        HookIo io = new HookIo(FileChannelIo.instance());
        AtomicBoolean armed = new AtomicBoolean();
        AtomicBoolean fired = new AtomicBoolean();
        io.hook((p, op, w) -> {
            if (op == HookIo.Op.WRITE && p.getFileName().toString().equals(StorageGroup.MANIFEST)
                    && armed.compareAndSet(true, false)) {
                fired.set(true);
                Thread.currentThread().interrupt();
            }
        });
        // A small epoch block: an empty round takes no epoch in format 1.1, so each round below writes and forces.
        try (StorageGroup g = StorageGroup.open(dir, disk(io).epochBlock(64).build())) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            armed.set(true);
            int rounds = 0;
            while (!fired.get()) {
                commit(g, Map.of(K, value("x" + rounds, 300)));
                assertTrue(++rounds <= 64 + 1, "the epoch block never ran out");
            }
            Thread.interrupted();
            assertTrue(LockProbe.lockedElsewhere(dir.resolve(StorageGroup.LOCK)),
                    "another process could take the group's lock while the writer held it");
            assertCommitted(commit(g, Map.of(K, value("a2", 300))));
            assertValue(g.store("cubes"), K, value("a2", 300));
        }
        try (StorageGroup g = StorageGroup.open(dir, disk(FileChannelIo.instance()).build())) {
            assertValue(g.store("cubes"), K, value("a2", 300));
        }
    }

    /**
     * A second open in the same process used to open the lock file, fail to lock it and close it again, and closing
     * any channel on a file drops the process's POSIX locks on it: another process could then open the group too.
     */
    @Test
    void aRefusedSecondOpenKeepsTheProcessLock(@TempDir Path dir) throws Exception {
        StorageConfig c = disk(FileChannelIo.instance()).build();
        StorageConfig ro = disk(FileChannelIo.instance()).readOnly(true).build();
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            assertThrows(GroupLockedException.class, () -> StorageGroup.open(dir, c));
            assertThrows(GroupLockedException.class, () -> StorageGroup.open(dir, ro));
            assertTrue(LockProbe.lockedElsewhere(dir.resolve(StorageGroup.LOCK)),
                    "a refused second open released the writer's lock");
        }
        assertFalse(LockProbe.lockedElsewhere(dir.resolve(StorageGroup.LOCK)), "close kept the lock");
        try (StorageGroup r1 = StorageGroup.open(dir, ro); StorageGroup r2 = StorageGroup.open(dir, ro)) {
            r1.close();
            assertValue(r2.store("cubes"), K, value("a1", 300));
            assertTrue(LockProbe.lockedElsewhere(dir.resolve(StorageGroup.LOCK)),
                    "closing one reader released the other's shared lock");
        }
        StorageGroup.open(dir, c).close();
    }

    /**
     * A second open of the group in the same process through another spelling of its folder (a symlink) or another
     * seam used to miss the process's table, open the lock file, fail to lock it and close it, which dropped the
     * writer's lock. A lock file reached through a hard link from another folder must not drop it either.
     */
    @Test
    void secondOpensThroughOtherPathsAndSeamsKeepTheProcessLock(@TempDir Path dir) throws Exception {
        Path world = dir.resolve("world");
        java.nio.file.Files.createDirectories(world);
        Path link = java.nio.file.Files.createSymbolicLink(dir.resolve("link"), world);
        Path lock = world.resolve(StorageGroup.LOCK);
        try (StorageGroup g = StorageGroup.open(world, disk(FileChannelIo.instance()).build())) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            assertTrue(LockProbe.lockedElsewhere(lock), "the writer does not hold its lock");
            List<StorageConfig> others = List.of(
                    disk(FileChannelIo.instance()).readOnly(true).build(),
                    disk(FileChannelIo.instance()).build(),
                    disk(new HookIo(FileChannelIo.instance())).build(),
                    disk(new HookIo(FileChannelIo.instance())).readOnly(true).build());
            for (Path where : List.of(link, world)) {
                for (StorageConfig c : others) {
                    if (where.equals(world) && c.io == FileChannelIo.instance()) {
                        continue; // the plain second open, covered by aRefusedSecondOpenKeepsTheProcessLock
                    }
                    assertThrows(GroupLockedException.class, () -> StorageGroup.open(where, c));
                    assertTrue(LockProbe.lockedElsewhere(lock), "a refused open through " + where + " with "
                            + c.io + (c.readOnly ? " read-only" : "") + " released the writer's lock");
                }
            }
            // The same lock file under another folder's name: only the channel's lock table can tell.
            Path other = dir.resolve("other");
            java.nio.file.Files.createDirectories(other);
            java.nio.file.Files.createLink(other.resolve(StorageGroup.LOCK), lock);
            assertThrows(GroupLockedException.class, () -> StorageGroup.open(other,
                    disk(FileChannelIo.instance()).build()));
            assertTrue(LockProbe.lockedElsewhere(lock), "a refused open of a hard-linked lock file released the lock");
            assertValue(g.store("cubes"), K, value("a1", 300));
        }
        assertFalse(LockProbe.lockedElsewhere(lock), "the lock outlived the last group");
    }

    /**
     * Reads on many threads used to lose track of reader channels: a close and a reopen raced on the tracked set, and
     * a channel the set no longer listed stayed open for good, so the open-file budget no longer held.
     */
    @Test
    void concurrentReadersStayWithinTheOpenFileBudget(@TempDir Path dir) throws Exception {
        int files = 32;
        int budget = 4;
        int threads = 8;
        List<Key> keys = new ArrayList<>();
        for (int i = 0; i < files; i++) {
            keys.add(Key.of(16 * i, 0, 0));
        }
        try (StorageGroup g = StorageGroup.open(dir, disk(FileChannelIo.instance()).build())) {
            for (Key k : keys) {
                assertCommitted(commit(g, Map.of(k, value("v" + k.x(), 200))));
            }
        }
        HookIo io = new HookIo(FileChannelIo.instance());
        try (StorageGroup g = StorageGroup.open(dir, disk(io).maxOpenFiles(budget).build())) {
            Store s = g.store("cubes");
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            List<Throwable> failures = java.util.Collections.synchronizedList(new ArrayList<>());
            List<Thread> ts = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                long seed = t;
                Thread th = new Thread(() -> {
                    java.util.Random rnd = new java.util.Random(seed);
                    try {
                        start.await();
                        for (int i = 0; i < 20_000; i++) {
                            Key k = keys.get(rnd.nextInt(files));
                            ReadResult r = s.read(k);
                            if (!(r instanceof ReadResult.Present p)
                                    || !java.util.Arrays.equals(p.value(), value("v" + k.x(), 200))) {
                                throw new AssertionError(k + " read " + r);
                            }
                        }
                    } catch (Throwable e) {
                        failures.add(e);
                    }
                });
                th.start();
                ts.add(th);
            }
            start.countDown();
            for (Thread th : ts) {
                th.join();
            }
            assertTrue(failures.isEmpty(), () -> "reads failed: " + failures);
            assertEquals(List.of(), g.untrackedChannels(), "files that hold a channel the budget does not track");
            assertTrue(regionFiles(io) <= budget + threads, () -> "region files with an open channel: "
                    + io.openChannels());
            for (Key k : keys) {
                assertValue(s, k, value("v" + k.x(), 200));
            }
            assertTrue(regionFiles(io) <= budget, () -> "after a pass on one thread: " + io.openChannels());
        }
        assertTrue(io.openChannels().isEmpty(), () -> "left open: " + io.openChannels());
    }

    /**
     * Closing a group used to drop its entry in the process's table before it closed the lock channel, so a reopen in
     * that window opened the lock file while the old channel still held the lock, and was refused.
     */
    @Test
    void aReopenWhileTheGroupClosesWaitsForTheClose(@TempDir Path dir) throws Exception {
        HookIo io = new HookIo(FileChannelIo.instance());
        StorageGroup g = StorageGroup.open(dir, disk(io).build());
        assertCommitted(commit(g, Map.of(K, value("a1", 300))));
        java.util.concurrent.atomic.AtomicReference<Object> second = new java.util.concurrent.atomic.AtomicReference<>();
        List<Thread> reopen = new ArrayList<>();
        io.hook((p, op, w) -> {
            if (op == HookIo.Op.CLOSE && p.getFileName().toString().equals(StorageGroup.LOCK) && reopen.isEmpty()) {
                Thread t = new Thread(() -> {
                    try {
                        second.set(StorageGroup.open(dir, disk(FileChannelIo.instance()).build()));
                    } catch (Throwable e) {
                        second.set(e);
                    }
                });
                reopen.add(t);
                t.start();
                try {
                    t.join(500); // the reopen runs now, or waits for the close to finish
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
        });
        g.close();
        assertEquals(1, reopen.size());
        reopen.get(0).join();
        Object r = second.get();
        StorageGroup again = assertInstanceOf(StorageGroup.class, r, () -> "the reopen during the close: " + r);
        try (again) {
            assertValue(again.store("cubes"), K, value("a1", 300));
        }
    }

    /**
     * A dictionary repaired from the supplied copy used to be written before the writer made the manifest it read
     * durable, so a power loss could keep the repaired file (or its folder) next to a manifest that was never on disk.
     */
    @Test
    void aDictionaryRepairWaitsForTheManifestReadBack() throws Exception {
        Dictionary d = TestDictionaries.small();
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = RecoveryTest.withDictionary(io, d)) {
            assertCommitted(commit(g, Map.of(K, value("compressible ", 2000))));
        }
        io.delete(Fx.WORLD.resolve(StorageGroup.DICTS).resolve(d.sha256Hex() + ".dict"));
        int before = io.ops().size();
        try (StorageGroup g = RecoveryTest.withDictionary(io, d)) {
            assertValue(g.store("cubes"), K, value("compressible ", 2000));
        }
        List<String> ops = io.ops().subList(before, io.ops().size());
        int readBack = ops.indexOf("sync " + Fx.WORLD);
        int repair = -1;
        for (int i = 0; i < ops.size() && repair < 0; i++) {
            if (ops.get(i).contains(StorageGroup.DICTS)) {
                repair = i;
            }
        }
        assertTrue(readBack >= 0 && repair > readBack, () -> "operations of the reopen: " + ops);
    }

    /** Interrupted commits used to count as I/O failures, so three of them marked the file failed for good. */
    @Test
    void interruptedRoundsDoNotMarkAFileFailed(@TempDir Path dir) throws Exception {
        HookIo io = new HookIo(FileChannelIo.instance());
        AtomicBoolean armed = new AtomicBoolean();
        io.hook((p, op, w) -> {
            if (op == HookIo.Op.WRITE && p.toString().endsWith(".region") && armed.compareAndSet(true, false)) {
                Thread.currentThread().interrupt();
            }
        });
        try (StorageGroup g = StorageGroup.open(dir, disk(io).build())) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            for (int i = 0; i < 3; i++) {
                armed.set(true);
                RoundResult r = commit(g, Map.of(K, value("lost" + i, 300)));
                assertTrue(Thread.interrupted(), "the interrupt status was cleared");
                assertFalse(r.allCommitted());
            }
            for (int i = 0; i < 3; i++) {
                RoundResult r;
                try (Round round = round(g)) {
                    round.put(g.store("cubes"), K, value("early" + i, 300));
                    Thread.currentThread().interrupt();
                    r = round.commit();
                }
                assertTrue(Thread.interrupted(), "the interrupt status was cleared");
                assertInstanceOf(StorageInterruptedException.class, r.files().get(0).failure());
            }
            assertCommitted(commit(g, Map.of(K, value("a2", 300))));
            assertValue(g.store("cubes"), K, value("a2", 300));
        }
    }

    // ---------------------------------------------------------------- the open-file budget

    /** Files that were only read kept their reader channels open until the group closed. */
    @Test
    void readerChannelsStayWithinTheOpenFileBudget() throws Exception {
        PowerLossIo mem = Fx.memory();
        List<Key> keys = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            keys.add(Key.of(16 * i, 0, 0));
        }
        try (StorageGroup g = Fx.open(mem, b -> b.maxOpenFiles(2))) {
            for (Key k : keys) {
                assertCommitted(commit(g, Map.of(k, value("v" + k.x(), 200))));
            }
        }
        HookIo io = new HookIo(mem);
        try (StorageGroup g = Fx.open(io, b -> b.maxOpenFiles(2))) {
            Store s = g.store("cubes");
            for (Key k : keys) {
                assertValue(s, k, value("v" + k.x(), 200));
                assertTrue(regionFiles(io) <= 2, () -> "region files with an open channel: " + io.openChannels());
            }
            assertCommitted(commit(g, Map.of(keys.get(0), value("again", 200))));
            assertTrue(regionFiles(io) <= 2, () -> "region files with an open channel: " + io.openChannels());
            for (Key k : keys) {
                assertValue(s, k, k.equals(keys.get(0)) ? value("again", 200) : value("v" + k.x(), 200));
            }
            assertTrue(regionFiles(io) <= 2, () -> "region files with an open channel: " + io.openChannels());
        }
        assertTrue(io.openChannels().isEmpty(), () -> "left open: " + io.openChannels());
    }

    private static long regionFiles(HookIo io) {
        return io.openChannels().keySet().stream().filter(p -> p.toString().endsWith(".region")).count();
    }

    // ---------------------------------------------------------------- what readers see

    /**
     * A retry's recovery adopted the failed commit's root from the page cache and published it before making it
     * durable: readers saw a value that was never committed, and saw it go back after a power loss.
     */
    @Test
    void readersNeverSeeAnAdoptedRootBeforeItIsDurable() throws Exception {
        PowerLossIo io = Fx.memory();
        Path f = cubeFile(0, 0, 0);
        try (StorageGroup g = Fx.open(io)) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            assertCommitted(commit(g, Map.of(K, value("a2", 300))));
            io.failForcesOf(f);
            assertFalse(commit(g, Map.of(K, value("a3", 300))).allCommitted());
            assertValue(s, K, value("a2", 300));
            assertFalse(commit(g, Map.of(K, value("a4", 300))).allCommitted());
            assertValue(s, K, value("a2", 300));
            PowerLossIo lost = io.afterPowerLoss(new BitSet(), true);
            try (StorageGroup g2 = Fx.open(lost)) {
                assertValue(g2.store("cubes"), K, value("a2", 300));
            }
            io.healForces(f);
            assertCommitted(commit(g, Map.of(K, value("a5", 300))));
            assertValue(s, K, value("a5", 300));
        }
    }

    /**
     * A reader that kept losing the race to commits that released and reused its record's space gave up after four
     * tries and reported a valid key as corrupt.
     */
    @Test
    void aReaderRacingManyCommitsStillReadsTheKey() throws Exception {
        PowerLossIo mem = Fx.memory();
        HookIo io = new HookIo(mem);
        try (StorageGroup g = Fx.open(io)) {
            Store s = g.store("cubes");
            assertCommitted(commit(g, Map.of(K, value("k0", 480), K2, value("j0", 480))));
            assertValue(s, K, value("k0", 480));
            AtomicInteger races = new AtomicInteger();
            AtomicBoolean inside = new AtomicBoolean();
            io.hook((p, op, w) -> {
                // Before each record read by a reader: one commit moves K and frees its old space, the next one
                // puts K2's new record there.
                if (op != HookIo.Op.READ || w || races.get() >= 10 || !inside.compareAndSet(false, true)) {
                    return;
                }
                try {
                    int n = races.incrementAndGet();
                    assertCommitted(commit(g, Map.of(K, value("k" + n, 480))));
                    assertCommitted(commit(g, Map.of(K2, value("j" + n, 480))));
                } finally {
                    inside.set(false);
                }
            });
            ReadResult r = s.read(K);
            io.clearHook();
            assertEquals(10, races.get(), "the race did not run");
            ReadResult.Present p = assertInstanceOf(ReadResult.Present.class, r, () -> "K reads " + r);
            assertEquals("k10", new String(p.value(), 0, 3, java.nio.charset.StandardCharsets.US_ASCII));
            assertEquals(0, g.counters().corruptReads());
        }
    }

    // ---------------------------------------------------------------- open

    /** A manifest cut to nothing next to a group's data used to be replaced by a new group, orphaning the data. */
    @Test
    void anEmptyManifestNextToDataIsRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        UUID uuid;
        try (StorageGroup g = Fx.open(io)) {
            uuid = g.uuid();
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
        }
        Path m = Fx.WORLD.resolve(StorageGroup.MANIFEST);
        io.setLength(m, 0);
        assertThrows(CorruptFileException.class, () -> Fx.open(io));
        assertEquals(0, io.cacheBytes(m).length, "the refused open wrote a manifest");
        assertNotNull(uuid);
    }

    /** A missing manifest next to a group's data was created afresh, with a new group UUID. */
    @Test
    void aMissingManifestNextToDataIsRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
        }
        Path m = Fx.WORLD.resolve(StorageGroup.MANIFEST);
        io.delete(m);
        assertThrows(CorruptFileException.class, () -> Fx.open(io));
        assertFalse(io.filePaths().contains(m), "the refused open created a manifest");
    }

    /** A dictionary file was read into memory before its size was checked against the 16 MiB limit. */
    @Test
    void anOversizedDictionaryIsRefusedBeforeItIsRead() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
        }
        Path m = Fx.WORLD.resolve(StorageGroup.MANIFEST);
        byte[] all = io.cacheBytes(m);
        ManifestBlock best = null;
        for (int s = 0; s < 2; s++) {
            try {
                ManifestBlock b = ManifestBlock.decode(java.util.Arrays.copyOfRange(all, s * Format.SLOT_BYTES,
                        (s + 1) * Format.SLOT_BYTES), Format.SLOT_BYTES);
                if (best == null || b.sequence() > best.sequence()) {
                    best = b;
                }
            } catch (FormatException e) {
                // the other slot
            }
        }
        assertNotNull(best);
        int huge = (16 << 20) + 4096;
        byte[] sha = new byte[32];
        sha[0] = 7;
        DictEntry big = new DictEntry(0, Dictionary.KIND_ZSTD, huge, 40_001, sha);
        ManifestBlock next = new ManifestBlock(best.sequence() + 1, best.group(), best.incompat(), best.roCompat(),
                best.compat(), best.epochReservation(), best.decidedEpoch(), best.ownerFormat(), best.stores(),
                List.of(big));
        io.corrupt(m, (long) next.slot() * Format.SLOT_BYTES, next.encode());
        Path dicts = Fx.WORLD.resolve(StorageGroup.DICTS);
        io.createDirectory(dicts);
        Path d = dicts.resolve(big.sha256Hex() + ".dict");
        io.open(d, StorageIo.OpenMode.CREATE).close();
        io.setLength(d, huge);
        List<IoEvent> reads = new ArrayList<>();
        assertThrows(MissingDictionaryException.class, () -> Fx.open(io, b -> b.listener(e -> {
            if (e.op() == IoEvent.Op.READ && e.path().equals(d)) {
                reads.add(e);
            }
        })));
        assertTrue(reads.isEmpty(), () -> "read the oversized dictionary: " + reads);
    }

    // ---------------------------------------------------------------- the round

    /**
     * An {@link Error} out of the force phase left the files that had forced unpublished but ready, so the next
     * commit reused the sequence and slot of a root that was already durable. In format 1.1 the Error aborts the
     * round: its roots are void once the abort's note is durable, so each file goes back to its last committed root and
     * the next commit takes that root's next sequence, overwriting the void root and keeping the committed one.
     */
    @Test
    void anErrorDuringTheForcesFailsTheRoundsFiles() throws Exception {
        PowerLossIo mem = Fx.memory();
        HookIo io = new HookIo(mem);
        Key far = Key.of(16, 0, 0);
        Path f1 = cubeFile(0, 0, 0);
        Path f2 = cubeFile(1, 0, 0);
        StorageIo killed;
        StorageIo lost;
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300), far, value("b1", 300))));
            AtomicBoolean armed = new AtomicBoolean(true);
            io.hook((p, op, w) -> {
                if (op == HookIo.Op.FORCE && p.equals(f2) && armed.compareAndSet(true, false)) {
                    throw new Boom();
                }
            });
            Map<Key, byte[]> both = new LinkedHashMap<>();
            both.put(K, value("a2", 300));
            both.put(far, value("b2", 300));
            assertThrows(Boom.class, () -> commit(g, both));
            assertCommitted(commit(g, Map.of(K, value("a3", 300))));
            assertEquals(1, g.counters().abortedRounds());
            RootBlock r0 = Fx.root(mem, f1, 0);
            RootBlock r1 = Fx.root(mem, f1, 1);
            // Created (1), a1 (2), a2 forced but aborted (3): a3 takes 3 in the aborted root's slot, keeping a1's root.
            assertEquals(3, Math.max(r0.sequence, r1.sequence), "a3 did not overwrite the aborted root");
            assertEquals(2, Math.min(r0.sequence, r1.sequence), "the committed root a1 was overwritten");
            assertValue(g.store("cubes"), K, value("a3", 300));
            assertValue(g.store("cubes"), far, value("b1", 300));
            killed = mem.afterKill();
            lost = mem.afterPowerLoss(new BitSet(), false);
        }
        for (StorageIo after : List.<StorageIo>of(killed, lost, mem)) {
            try (StorageGroup g = Fx.open(after)) {
                assertValue(g.store("cubes"), K, value("a3", 300));
                assertValue(g.store("cubes"), far, value("b1", 300));
            }
        }
    }

    private static final class Boom extends Error {
        private static final long serialVersionUID = 1L;

        Boom() {
            super("boom", null, false, false);
        }
    }

    /** A plugged-in decoder that threw an unchecked exception on a hostile frame made the read throw. */
    @Test
    void aDecoderThatThrowsReadsAsDecodeFailed() throws Exception {
        PowerLossIo io = Fx.memory();
        Path f = cubeFile(0, 0, 0);
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(K, value("a1", 300))));
            Snapshot s = g.store("cubes").file(K).snapshot();
            assertNotNull(s);
            IndexLayout l = Fx.CUBES.layout();
            int slot = l.slot(0, 0, 0);
            IndexPage p = s.page(l.page(slot));
            long at = Integer.toUnsignedLong(p.offset(l.entry(slot))) * Format.UNIT;
            int len = p.length(l.entry(slot));
            byte[] rec = java.util.Arrays.copyOfRange(io.cacheBytes(f), (int) at, (int) at + len);
            Le.u8(rec, RecordFormat.CODEC, Codecs.ZSTD);
            Le.i32(rec, RecordFormat.CRC, RecordFormat.crc(rec, 0, len - Format.RECORD_HEADER));
            io.corrupt(f, at, rec);
        }
        ZstdFrameDecoder hostile = (src, off, len, d, limits) -> {
            throw new ArrayIndexOutOfBoundsException("hostile frame");
        };
        try (StorageGroup g = Fx.open(io, b -> b.zstdDecoder(hostile))) {
            ReadResult r = g.store("cubes").read(K);
            ReadResult.Corrupt c = assertInstanceOf(ReadResult.Corrupt.class, r, () -> "K reads " + r);
            assertEquals(ReadResult.Reason.DECODE_FAILED, c.reason());
        }
    }
}
