package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertAbsent;
import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertValue;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.cubeFile;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.FileChannelIo;
import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The group (docs/region-storage-format.md, sections 6, 7 and 9.4): the process lock, the manifest and its epochs,
 * dictionaries and their repair, the commit permit, and a round whose files fail and commit independently.
 */
class GroupTest {
    static final Key A = Key.of(0, 0, 0);
    static final Key FAR = Key.of(16, 0, 0);
    static final Path DICT_DIR = Fx.WORLD.resolve(StorageGroup.DICTS);

    @Test
    void aSecondWriterIsRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertThrows(GroupLockedException.class, () -> Fx.open(io));
            assertThrows(GroupLockedException.class, () -> Fx.open(io, c -> c.readOnly(true)));
            assertCommitted(commit(g, Map.of(A, value("a", 100))));
        }
        try (StorageGroup r1 = Fx.open(io, c -> c.readOnly(true));
                StorageGroup r2 = Fx.open(io, c -> c.readOnly(true))) {
            assertValue(r1.store("cubes"), A, value("a", 100));
            assertValue(r2.store("cubes"), A, value("a", 100));
            assertThrows(GroupLockedException.class, () -> Fx.open(io));
            assertThrows(IllegalStateException.class, r1::round);
        }
        Fx.open(io).close();
    }

    @Test
    void aSecondWriterOnDiskIsRefused(@TempDir Path dir) throws Exception {
        StorageConfig c = StorageConfig.builder("test:regions").store(Fx.CUBES, null).build();
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            assertThrows(GroupLockedException.class, () -> StorageGroup.open(dir, c));
            assertEquals(FileChannelIo.instance(), c.io);
            assertNotNull(g.uuid());
        }
        StorageGroup.open(dir, c).close();
    }

    @Test
    void aMissingDictionaryIsRefusedBeforeAnyWrite() throws Exception {
        Dictionary d = TestDictionaries.small();
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = RecoveryTest.withDictionary(io, d)) {
            assertCommitted(commit(g, Map.of(A, value("compressible ", 2000))));
        }
        Path file = DICT_DIR.resolve(d.sha256Hex() + ".dict");
        io.corrupt(file, 100, new byte[] {1, 2, 3});
        int before = io.mutations();
        MissingDictionaryException e = assertThrows(MissingDictionaryException.class, () -> StorageGroup.open(
                Fx.WORLD, StorageConfig.builder("test:regions").store(Fx.CUBES, null).io(io).build()));
        assertEquals(d.sha256Hex(), e.sha256());
        assertEquals(before, io.mutations(), "the refused open wrote something");
        // Read-only, without a copy, it is refused too.
        assertThrows(MissingDictionaryException.class, () -> StorageGroup.open(Fx.WORLD,
                StorageConfig.builder("test:regions").store(Fx.CUBES, null).io(io).readOnly(true).build()));
    }

    @Test
    void aDamagedDictionaryIsRepairedFromTheSuppliedCopy() throws Exception {
        Dictionary d = TestDictionaries.small();
        PowerLossIo io = Fx.memory();
        byte[] v = value("compressible ", 2000);
        try (StorageGroup g = RecoveryTest.withDictionary(io, d)) {
            assertCommitted(commit(g, Map.of(A, v)));
        }
        Path file = DICT_DIR.resolve(d.sha256Hex() + ".dict");
        io.corrupt(file, 100, new byte[] {1, 2, 3});
        try (StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions")
                .store(Fx.CUBES, null).dictionary(d).io(io).build())) {
            assertValue(g.store("cubes"), A, v);
        }
        assertArrayEquals(d.bytes(), io.cacheBytes(file));
        try (StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions")
                .store(Fx.CUBES, null).io(io).build())) {
            assertValue(g.store("cubes"), A, v);
        }
    }

    @Test
    void aDictionaryIsDurableBeforeTheManifestNamesIt() throws Exception {
        Dictionary d = TestDictionaries.small();
        PowerLossIo io = Fx.memory();
        java.util.List<String> order = new java.util.ArrayList<>();
        StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions").store(Fx.CUBES, d).io(io)
                .listener(e -> order.add(e.op() + " " + e.path().getFileName())).build()).close();
        int dictForce = order.indexOf("FORCE " + d.sha256Hex() + ".dict");
        int dictSync = order.indexOf("SYNC_DIRECTORY " + StorageGroup.DICTS);
        int manifestWrite = order.lastIndexOf("WRITE " + StorageGroup.MANIFEST);
        assertTrue(dictForce >= 0 && dictSync > dictForce && manifestWrite > dictSync, order.toString());
    }

    @Test
    void aDictionaryWhoseIdIsTakenIsRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        Dictionary d1 = TestDictionaries.of(50_000, "one ", 2048);
        Dictionary d2 = TestDictionaries.of(50_000, "two ", 2048);
        StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions").store(Fx.CUBES, d1).io(io).build()).close();
        assertThrows(IncompatibleFormatException.class, () -> StorageGroup.open(Fx.WORLD,
                StorageConfig.builder("test:regions").store(Fx.CUBES, d1).store(Fx.COLUMNS, d2).io(io).build()));
    }

    @Test
    void aStoreWithAnotherFormatIsRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        Fx.open(io).close();
        assertThrows(IncompatibleFormatException.class, () -> StorageGroup.open(Fx.WORLD,
                StorageConfig.builder("test:regions").store(StoreSpec.threeAxis("cubes", "othr"), null).io(io)
                        .build()));
    }

    @Test
    void aStoreIsAddedToAnExistingGroup() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions").store(Fx.CUBES, null).io(io).build())
                .close();
        try (StorageGroup g = Fx.open(io)) {
            Store cols = g.store("columns");
            assertCommitted(commit(g, cols, Map.of(Key.of(3, 4), value("col", 50))));
            assertValue(cols, Key.of(3, 4), value("col", 50));
        }
        try (StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions")
                .store(Fx.CUBES, null).io(io).build())) {
            assertValue(g.store("columns"), Key.of(3, 4), value("col", 50));
        }
    }

    @Test
    void theOwnerFormatIsStoredAndReported() throws Exception {
        PowerLossIo io = Fx.memory();
        java.util.UUID id;
        try (StorageGroup g = Fx.open(io)) {
            assertEquals("test:regions", g.ownerFormat());
            id = g.uuid();
        }
        try (StorageGroup g = StorageGroup.open(Fx.WORLD, StorageConfig.builder("another:name")
                .store(Fx.CUBES, null).io(io).build())) {
            assertEquals("test:regions", g.ownerFormat());
            assertEquals(id, g.uuid());
            assertEquals(4, g.uuid().version());
        }
    }

    @Test
    void epochsGrowAcrossProcessesAndBlocks() throws Exception {
        PowerLossIo io = Fx.memory();
        long last = 0;
        for (int process = 0; process < 3; process++) {
            io = io.afterKill();
            StorageGroup g = Fx.open(io);
            for (int i = 0; i < 3; i++) {
                assertCommitted(commit(g, Map.of(A, value("e" + process + i, 100))));
                RootBlock r = newest(io, cubeFile(0, 0, 0));
                assertTrue(r.epoch > last, "epoch " + r.epoch + " after " + last);
                last = r.epoch;
            }
        }
        ManifestBlock m = newestManifest(io);
        assertEquals(1 + 3 * StorageGroup.EPOCH_BLOCK, m.epochReservation());
        assertTrue(last >= 1 + 2 * StorageGroup.EPOCH_BLOCK && last < m.epochReservation());
    }

    @Test
    void anAbortedManifestCreationIsSetUpAgain() throws Exception {
        PowerLossIo io = Fx.memory();
        try (IoFile f = io.open(Fx.WORLD.resolve(StorageGroup.MANIFEST), StorageIo.OpenMode.CREATE_NEW)) {
            f.write(ByteBuffer.wrap(new byte[700]), 0);
        }
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(A, value("a", 10))));
        }
    }

    @Test
    void aManifestWithNoValidSlotInAGroupWithDataIsCorrupt() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(A, value("a", 10))));
        }
        Path m = Fx.WORLD.resolve(StorageGroup.MANIFEST);
        io.corrupt(m, 10, new byte[] {1});
        io.corrupt(m, Format.SLOT_BYTES + 10, new byte[] {1});
        assertThrows(CorruptFileException.class, () -> Fx.open(io.afterKill()));
    }

    @Test
    void manifestFlagsAreChecked() throws Exception {
        PowerLossIo io = Fx.memory();
        Fx.open(io).close();
        Path mp = Fx.WORLD.resolve(StorageGroup.MANIFEST);
        ManifestBlock m = newestManifest(io);
        assertEquals(Format.GROUP_ATOMIC, m.incompat(), "a new group is a format 1.1 group");
        // An incompat bit this library does not know refuses every open.
        writeManifest(io, new ManifestBlock(m.sequence() + 1, m.group(), Format.GROUP_ATOMIC | 2, 0, 0,
                m.epochReservation(), m.decidedEpoch(), m.ownerFormat(), m.stores(), m.dictionaries()));
        assertThrows(IncompatibleFormatException.class, () -> Fx.open(io));
        assertThrows(IncompatibleFormatException.class, () -> Fx.open(io, c -> c.readOnly(true)));
        writeManifest(io, new ManifestBlock(m.sequence() + 2, m.group(), Format.GROUP_ATOMIC, 4, 0,
                m.epochReservation(), m.decidedEpoch(), m.ownerFormat(), m.stores(), m.dictionaries()));
        assertThrows(IncompatibleFormatException.class, () -> Fx.open(io));
        Fx.open(io, c -> c.readOnly(true)).close();
        assertNotNull(io.cacheBytes(mp));
    }

    @Test
    void aRoundWithAFailedFileAbortsInEveryFile() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        Store s = g.store("cubes");
        assertCommitted(commit(g, Map.of(A, value("a1", 100), FAR, value("f1", 100))));
        io.failWritesOf(cubeFile(1, 0, 0));
        RoundResult r = commit(g, Map.of(A, value("a2", 100), FAR, value("f2", 100)));
        assertEquals(2, r.files().size());
        RoundResult.FileResult ok = r.files().stream().filter(f -> f.file().equals(cubeFile(0, 0, 0))).findFirst()
                .orElseThrow();
        RoundResult.FileResult bad = r.files().stream().filter(f -> f.file().equals(cubeFile(1, 0, 0)))
                .findFirst().orElseThrow();
        assertFalse(ok.committed(), "a file of an aborted round committed");
        assertInstanceOf(RoundAbortedException.class, ok.failure());
        assertFalse(bad.committed());
        assertFalse(bad.failure() instanceof RoundAbortedException, "the failed file lost its own cause");
        assertEquals(1, g.counters().abortedRounds());
        assertValue(s, A, value("a1", 100));
        assertValue(s, FAR, value("f1", 100));
        assertTrue(g.deadFiles().isEmpty(), "one failure made a file dead");
        io.healWrites(cubeFile(1, 0, 0));
        assertCommitted(commit(g, Map.of(A, value("a3", 100), FAR, value("f3", 100))));
        g.close();
        for (StorageIo after : java.util.List.<StorageIo>of(io.afterKill(),
                io.afterPowerLoss(new java.util.BitSet(), false))) {
            try (StorageGroup h = Fx.open(after)) {
                assertValue(h.store("cubes"), A, value("a3", 100));
                assertValue(h.store("cubes"), FAR, value("f3", 100));
            }
        }
    }

    @Test
    void aRoundThatNamesADeadFileIsRefusedBeforeAnythingIsWritten() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        Store s = g.store("cubes");
        assertCommitted(commit(g, Map.of(A, value("a1", 100), FAR, value("f1", 100))));
        io.failWritesOf(cubeFile(1, 0, 0));
        for (int i = 0; i < 3; i++) {
            assertFalse(commit(g, Map.of(FAR, value("f2", 100))).files().get(0).committed());
        }
        assertEquals(java.util.Set.of(cubeFile(1, 0, 0)), g.deadFiles());
        io.healWrites(cubeFile(1, 0, 0));
        long aborted = g.counters().abortedRounds();
        RoundResult refused = commit(g, Map.of(A, value("a2", 100), FAR, value("f2", 100)));
        assertTrue(refused.files().stream().noneMatch(RoundResult.FileResult::committed));
        assertTrue(refused.files().stream().allMatch(f -> f.failure() instanceof RoundRefusedException
                || f.failure() instanceof FileFailedException), () -> "causes: " + refused.files());
        assertEquals(aborted, g.counters().abortedRounds(), "a refused round counted as aborted");
        assertValue(s, A, value("a1", 100));
        // A round without the dead file commits.
        assertCommitted(commit(g, Map.of(A, value("a3", 100))));
        g.close();
    }

    @Test
    void aRoundForcesItsFilesInParallelOnTheCallersExecutor(@TempDir Path dir) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            java.util.Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
            StorageConfig c = StorageConfig.builder("test:regions").store(Fx.CUBES, null).executor(pool)
                    .listener(e -> {
                        if (e.op() == dev.orthlib.storage.io.IoEvent.Op.FORCE) {
                            threads.add(Thread.currentThread().getName());
                        }
                    }).build();
            try (StorageGroup g = StorageGroup.open(dir, c)) {
                Map<Key, byte[]> puts = new LinkedHashMap<>();
                for (int i = 0; i < 16; i++) {
                    puts.put(Key.of(16 * i, 0, 0), value("v" + i, 1000));
                }
                assertCommitted(commit(g, puts));
                threads.removeIf(t -> !t.startsWith("pool"));
                assertTrue(threads.size() > 1, "forces ran on " + threads);
                for (Map.Entry<Key, byte[]> e : puts.entrySet()) {
                    assertValue(g.store("cubes"), e.getKey(), e.getValue());
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aRoundForcesOnItsForceExecutorAndEncodesOnTheOther() throws Exception {
        java.util.concurrent.atomic.AtomicInteger encodes = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger ios = new java.util.concurrent.atomic.AtomicInteger();
        java.util.Set<Boolean> forcedOnVirtual = java.util.concurrent.ConcurrentHashMap.newKeySet();
        HookIo io = new HookIo(Fx.memory());
        io.hook((path, op, writable) -> {
            if (op == HookIo.Op.FORCE && path.getParent().equals(cubeFile(0, 0, 0).getParent())) {
                forcedOnVirtual.add(Thread.currentThread().isVirtual());
            }
        });
        try (StorageGroup g = Fx.open(io, c -> c.executor(r -> {
            encodes.incrementAndGet();
            r.run();
        }).forceExecutor(r -> {
            ios.incrementAndGet();
            Thread.startVirtualThread(r);
        }))) {
            Map<Key, byte[]> puts = new LinkedHashMap<>();
            for (int i = 0; i < 4; i++) {
                puts.put(Key.of(16 * i, 0, 0), value("v" + i, 1000));
            }
            assertCommitted(commit(g, puts));
            // One encode task per file; ready, create's force and the round's force per file.
            assertEquals(4, encodes.get());
            assertEquals(12, ios.get());
            assertEquals(java.util.Set.of(true), forcedOnVirtual);
            for (Map.Entry<Key, byte[]> e : puts.entrySet()) {
                assertValue(g.store("cubes"), e.getKey(), e.getValue());
            }
        }
    }

    @Test
    void aForceExecutorWithAThreadPerTaskForcesTheWholeRoundAtOnce() throws Exception {
        int files = 16;
        // Every force of a phase waits until all of the phase's forces have started: a bounded pool would time out.
        java.util.concurrent.CyclicBarrier all = new java.util.concurrent.CyclicBarrier(files);
        HookIo io = new HookIo(Fx.memory());
        io.hook((path, op, writable) -> {
            if (op == HookIo.Op.FORCE && path.getParent().equals(cubeFile(0, 0, 0).getParent())) {
                try {
                    all.await(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IOException("the forces did not all run at once", e);
                }
            }
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (StorageGroup g = Fx.open(io, c -> c.executor(pool).forceExecutor(Thread::startVirtualThread))) {
            Map<Key, byte[]> puts = new LinkedHashMap<>();
            for (int i = 0; i < files; i++) {
                puts.put(Key.of(16 * i, 0, 0), value("v" + i, 1000));
            }
            assertCommitted(commit(g, puts));
            puts.replaceAll((k, v) -> value("w" + k.x(), 900));
            assertCommitted(commit(g, puts));
            for (Map.Entry<Key, byte[]> e : puts.entrySet()) {
                assertValue(g.store("cubes"), e.getKey(), e.getValue());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theCommitPermitIsExclusiveAndNotTiedToAThread() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        Round r = g.round();
        assertNull(g.tryRound());
        CountDownLatch started = new CountDownLatch(1);
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Future<Round> waiting = other.submit(() -> {
                started.countDown();
                return g.round();
            });
            started.await();
            assertThrows(java.util.concurrent.TimeoutException.class, () -> waiting.get(200, TimeUnit.MILLISECONDS));
            // Reads never take the permit.
            assertAbsent(g.store("cubes"), A);
            // The round is committed and closed on another thread than the one that began it.
            Future<RoundResult> done = Executors.newSingleThreadExecutor().submit(() -> {
                r.put(g.store("cubes"), A, value("x", 10));
                RoundResult res = r.commit();
                r.close();
                return res;
            });
            assertCommitted(done.get(5, TimeUnit.SECONDS));
            Round second = waiting.get(5, TimeUnit.SECONDS);
            second.close();
        } finally {
            other.shutdownNow();
        }
        g.close();
        assertThrows(IllegalStateException.class, g::round);
        assertThrows(StorageException.class, () -> g.store("cubes").read(A));
    }

    @Test
    void closeWaitsForAnOpenRound() throws Exception {
        StorageGroup g = Fx.open(Fx.memory());
        Round r = g.round();
        Thread closer = new Thread(g::close);
        closer.start();
        closer.join(200);
        assertTrue(closer.isAlive(), "close returned while a round was open");
        r.close();
        closer.join(5000);
        assertFalse(closer.isAlive());
    }

    @Test
    void valuesOverTheLimitsAreRefused() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        Store s = g.store("cubes");
        Round r = g.round();
        assertThrows(RecordTooLargeException.class, () -> r.put(s, A, new byte[Format.MAX_RAW_BYTES + 1]));
        byte[] big = new byte[Format.MAX_RECORD_BYTES - Format.RECORD_HEADER + 1];
        new Random(1).nextBytes(big);
        r.put(s, A, big);
        r.put(s, Key.of(1, 0, 0), value("small", 10));
        RoundResult res = r.commit();
        r.close();
        assertEquals(1, res.rejected().size());
        assertEquals(A, res.rejected().get(0).key());
        // Format 1.1: a refused value refuses the whole round, and nothing is written.
        assertFalse(res.files().get(0).committed());
        assertInstanceOf(RoundRefusedException.class, res.files().get(0).failure());
        assertTrue(g.deadFiles().isEmpty(), "a refused round failed a file");
        assertAbsent(s, A);
        assertAbsent(s, Key.of(1, 0, 0));
        // The largest value that fits is stored.
        byte[] fits = new byte[Format.MAX_RECORD_BYTES - Format.RECORD_HEADER];
        new Random(2).nextBytes(fits);
        assertCommitted(commit(g, Map.of(A, fits)));
        assertValue(s, A, fits);
    }

    @Test
    void keysOfATwoAxisStoreHaveNoY() throws Exception {
        StorageGroup g = Fx.open(Fx.memory());
        Store cols = g.store("columns");
        assertThrows(IllegalArgumentException.class, () -> cols.read(Key.of(1, 1, 1)));
        assertCommitted(commit(g, cols, Map.of(Key.of(-1, -33), value("neg", 20))));
        assertValue(cols, Key.of(-1, -33), value("neg", 20));
        assertEquals(Fx.WORLD.resolve("columns").resolve("-1.-2.region"), cols.fileOf(Key.of(-1, -33)));
        assertEquals(cubeFile(-1, 0, 2), g.store("cubes").fileOf(Key.of(-16, 15, 32)));
    }

    @Test
    void aFreeTailIsTruncatedAfterADurableCommit() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        Store s = g.store("cubes");
        Map<Key, byte[]> puts = new LinkedHashMap<>();
        Random rnd = new Random(3);
        for (int i = 0; i < 8; i++) {
            byte[] v = new byte[300_000];
            rnd.nextBytes(v);
            puts.put(Key.of(i, 0, 0), v);
        }
        assertCommitted(commit(g, puts));
        long full = io.cacheBytes(cubeFile(0, 0, 0)).length;
        Map<Key, byte[]> del = new LinkedHashMap<>();
        for (int i = 1; i < 8; i++) {
            del.put(Key.of(i, 0, 0), null);
        }
        assertCommitted(commit(g, del));
        // The delete's new page version went to the tail; rewriting the page again moves it into the freed space
        // at the front, and the tail is cut once that commit is durable.
        assertCommitted(commit(g, Map.of(Key.of(1, 0, 0), value("small", 10))));
        long after = io.cacheBytes(cubeFile(0, 0, 0)).length;
        assertTrue(after < full / 2, full + " -> " + after);
        assertValue(s, Key.of(0, 0, 0), puts.get(Key.of(0, 0, 0)));
        Store again = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false)).store("cubes");
        assertValue(again, Key.of(1, 0, 0), value("small", 10));
        assertValue(again, Key.of(0, 0, 0), puts.get(Key.of(0, 0, 0)));
    }

    @Test
    void onDiskGroupRoundTrip(@TempDir Path dir) throws Exception {
        Dictionary d = TestDictionaries.small();
        StorageConfig c = StorageConfig.builder("test:regions").store(Fx.CUBES, d).store(Fx.COLUMNS, null).build();
        byte[] v = value("on disk ", 3000);
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            assertCommitted(commit(g, Map.of(A, v)));
        }
        assertTrue(Files.isRegularFile(dir.resolve("regions.manifest")));
        assertTrue(Files.isRegularFile(dir.resolve("cubes").resolve("0.0.0.region")));
        assertTrue(Files.isRegularFile(dir.resolve("region-dicts").resolve(d.sha256Hex() + ".dict")));
        try (StorageGroup g = StorageGroup.open(dir, c)) {
            assertValue(g.store("cubes"), A, v);
            ReadResult r = g.store("cubes").read(A);
            assertInstanceOf(ReadResult.Present.class, r);
        }
    }

    static RootBlock newest(PowerLossIo io, Path file) throws FormatException {
        RootBlock a = null;
        RootBlock b = null;
        try {
            a = Fx.root(io, file, 0);
        } catch (FormatException e) {
            // empty slot
        }
        try {
            b = Fx.root(io, file, 1);
        } catch (FormatException e) {
            // empty slot
        }
        if (a == null || b != null && b.sequence > a.sequence) {
            return b;
        }
        return a;
    }

    static ManifestBlock newestManifest(PowerLossIo io) throws FormatException {
        byte[] b = io.cacheBytes(Fx.WORLD.resolve(StorageGroup.MANIFEST));
        ManifestBlock best = null;
        for (int s = 0; s < 2; s++) {
            try {
                ManifestBlock m = ManifestBlock.decode(java.util.Arrays.copyOfRange(b, s * Format.SLOT_BYTES,
                        (s + 1) * Format.SLOT_BYTES), Format.SLOT_BYTES);
                if (best == null || m.sequence() > best.sequence()) {
                    best = m;
                }
            } catch (FormatException e) {
                // invalid slot
            }
        }
        return best;
    }

    static void writeManifest(PowerLossIo io, ManifestBlock m) throws IOException {
        try (IoFile f = io.open(Fx.WORLD.resolve(StorageGroup.MANIFEST), StorageIo.OpenMode.READ_WRITE)) {
            f.write(ByteBuffer.wrap(m.encode()), (long) m.slot() * Format.SLOT_BYTES);
            f.force();
        }
    }
}
