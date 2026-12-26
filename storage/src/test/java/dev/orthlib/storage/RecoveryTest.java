package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertAbsent;
import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertCorrupt;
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

import dev.orthlib.storage.io.IoEvent;
import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Every branch of root recovery (docs/region-storage-format.md, section 5.2) and of the failed-commit policy (section
 * 9.2), on the power-loss double.
 */
class RecoveryTest {
    static final Key A = Key.of(0, 0, 0);
    static final Key B = Key.of(1, 2, 3);
    static final Key C = Key.of(9, 9, 9);
    static final Path FILE = cubeFile(0, 0, 0);

    static final byte[] A1 = value("a1", 300);
    static final byte[] B1 = value("b1", 300);
    static final byte[] A2 = value("a2", 300);
    static final byte[] B2 = value("b2", 300);

    /** Two commits to one file: roots 2 (slot 0) and 3 (slot 1) after the empty root 1. */
    static PowerLossIo twoCommits() throws IOException {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(A, A1, B, B1)));
            assertCommitted(commit(g, Map.of(A, A2, B, B2)));
        }
        return io;
    }

    static Store reopen(PowerLossIo io) throws IOException {
        return Fx.open(io).store("cubes");
    }

    @Test
    void theNewerRootWins() throws Exception {
        PowerLossIo io = twoCommits().afterKill();
        Store s = reopen(io);
        assertValue(s, A, A2);
        assertValue(s, B, B2);
        assertEquals(3, Fx.root(io, FILE, 1).sequence);
        assertEquals(2, Fx.root(io, FILE, 0).sequence);
    }

    @Test
    void aBadPageOfTheNewerRootFallsBackToTheOlder() throws Exception {
        PowerLossIo io = twoCommits();
        RootBlock r = Fx.root(io, FILE, 1);
        int page = IndexLayout.BRICKS.page(0);
        io.corrupt(FILE, (long) r.pageOffset(page) * Format.UNIT + 40, new byte[] {1, 2, 3});
        Store s = reopen(io.afterKill());
        assertValue(s, A, A1);
        assertValue(s, B, B1);
    }

    @Test
    void aMissingRecordOfTheLastCommitFallsBackToTheOlderRoot() throws Exception {
        PowerLossIo io = twoCommits();
        RootBlock r = Fx.root(io, FILE, 1);
        IndexPage p = page(io, r, B);
        int e = IndexLayout.BRICKS.entry(slot(B));
        io.corrupt(FILE, (long) p.offset(e) * Format.UNIT, new byte[64]);
        Store s = reopen(io.afterKill());
        assertValue(s, A, A1);
        assertValue(s, B, B1);
    }

    @Test
    void aRecordWithTheEpochOfAnotherAttemptFallsBackToTheOlderRoot() throws Exception {
        PowerLossIo io = twoCommits();
        RootBlock r = Fx.root(io, FILE, 1);
        IndexPage p = page(io, r, A);
        int e = IndexLayout.BRICKS.entry(slot(A));
        long at = (long) p.offset(e) * Format.UNIT;
        byte[] rec = Arrays.copyOfRange(io.cacheBytes(FILE), (int) at, (int) at + p.length(e));
        Le.i32(rec, RecordFormat.EPOCH, (int) r.epoch - 1);
        Le.i32(rec, RecordFormat.CRC, RecordFormat.crc(rec, 0, rec.length - Format.RECORD_HEADER));
        io.corrupt(FILE, at, rec);
        Store s = reopen(io.afterKill());
        assertValue(s, A, A1);
        assertValue(s, B, B1);
    }

    @Test
    void aTornNewerRootFallsBackToTheOlder() throws Exception {
        PowerLossIo io = twoCommits();
        io.corrupt(FILE, Format.SLOT_BYTES + 20, new byte[] {9});
        Store s = reopen(io.afterKill());
        assertValue(s, A, A1);
    }

    @Test
    void anOlderRecordThatIsDamagedIsReportedForItsKeyOnly() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            assertCommitted(commit(g, Map.of(A, A1, B, B1)));
            assertCommitted(commit(g, Map.of(B, B2)));
        }
        RootBlock r = Fx.root(io, FILE, 1);
        IndexPage p = page(io, r, A);
        int e = IndexLayout.BRICKS.entry(slot(A));
        io.corrupt(FILE, (long) p.offset(e) * Format.UNIT + 40, new byte[] {7});
        StorageGroup g = Fx.open(io.afterKill());
        Store s = g.store("cubes");
        ReadResult.Corrupt c = assertCorrupt(s, A);
        assertEquals(ReadResult.Reason.BAD_CHECKSUM, c.reason());
        assertEquals(FILE, c.file());
        assertEquals(slot(A), c.slot());
        assertValue(s, B, B2);
        assertEquals(1, g.counters().corruptReads());
    }

    @Test
    void aFileWithNoRootThatVerifiesIsRefusedWhole() throws Exception {
        PowerLossIo io = twoCommits();
        io.corrupt(FILE, 20, new byte[] {9});
        io.corrupt(FILE, Format.SLOT_BYTES + 20, new byte[] {9});
        PowerLossIo after = io.afterKill();
        StorageGroup g = Fx.open(after);
        Store s = g.store("cubes");
        ReadResult.Corrupt c = assertCorrupt(s, A);
        assertEquals(ReadResult.Reason.FILE_CORRUPT, c.reason());
        assertEquals(-1, c.slot());
        assertTrue(c.detail().contains(FILE.toString()), c.detail());
        RoundResult r = commit(g, Map.of(A, A1));
        assertFalse(r.allCommitted());
        assertInstanceOf(CorruptFileException.class, r.files().get(0).failure());
        assertEquals(1, g.counters().refusedFiles());
    }

    @Test
    void aFileCopiedToAnotherRegionIsRefused() throws Exception {
        PowerLossIo io = twoCommits();
        byte[] bytes = io.cacheBytes(FILE);
        Path other = cubeFile(1, 0, 0);
        try (IoFile f = io.open(other, StorageIo.OpenMode.CREATE_NEW)) {
            f.write(ByteBuffer.wrap(bytes), 0);
            f.force();
        }
        Store s = reopen(io.afterKill());
        ReadResult.Corrupt c = assertCorrupt(s, Key.of(16, 0, 0));
        assertEquals(ReadResult.Reason.FILE_CORRUPT, c.reason());
        assertTrue(c.detail().contains("another group, store or region"), c.detail());
    }

    @Test
    void aFileOfAnotherGroupIsRefused() throws Exception {
        PowerLossIo io = twoCommits();
        byte[] bytes = io.cacheBytes(FILE);
        PowerLossIo other = Fx.memory();
        try (StorageGroup g = Fx.open(other)) {
            assertCommitted(commit(g, Map.of(C, A1)));
        }
        try (IoFile f = other.open(FILE, StorageIo.OpenMode.CREATE)) {
            f.truncate(0);
            f.write(ByteBuffer.wrap(bytes), 0);
            f.force();
        }
        ReadResult.Corrupt c = assertCorrupt(reopen(other.afterKill()), A);
        assertEquals(ReadResult.Reason.FILE_CORRUPT, c.reason());
    }

    @Test
    void anAbortedCreationIsSetUpAgain() throws Exception {
        for (int size : new int[] {0, 100, 4096, 8192}) {
            PowerLossIo io = Fx.memory();
            try (StorageGroup g = Fx.open(io)) {
                g.store("cubes");
            }
            try (IoFile f = io.open(FILE, StorageIo.OpenMode.CREATE_NEW)) {
                byte[] junk = new byte[size];
                Arrays.fill(junk, (byte) 0x5A);
                f.write(ByteBuffer.wrap(junk), 0);
                f.force();
            }
            PowerLossIo after = io.afterKill();
            StorageGroup g = Fx.open(after);
            Store s = g.store("cubes");
            assertAbsent(s, A);
            assertCommitted(commit(g, Map.of(A, A1)));
            assertValue(s, A, A1);
            assertValue(reopen(after.afterPowerLoss(new java.util.BitSet(), false)), A, A1);
        }
    }

    @Test
    void aFileLongerThanItsRootSlotsWithNoValidRootIsCorrupt() throws Exception {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            g.store("cubes");
        }
        try (IoFile f = io.open(FILE, StorageIo.OpenMode.CREATE_NEW)) {
            f.write(ByteBuffer.wrap(new byte[8193]), 0);
            f.force();
        }
        ReadResult.Corrupt c = assertCorrupt(reopen(io.afterKill()), A);
        assertEquals(ReadResult.Reason.FILE_CORRUPT, c.reason());
    }

    @Test
    void unknownIncompatFlagsRefuseTheFileWithoutFallingBack() throws Exception {
        PowerLossIo io = twoCommits();
        Fx.patchRoot(io, FILE, 1, b -> Le.i64(b, 32, 1L << 5));
        Store s = reopen(io.afterKill());
        assertThrows(IncompatibleFormatException.class, () -> s.read(A));
    }

    @Test
    void unknownReadOnlyCompatFlagsAllowOnlyAReader() throws Exception {
        PowerLossIo io = twoCommits();
        Fx.patchRoot(io, FILE, 1, b -> Le.i64(b, 40, 1L << 3));
        PowerLossIo after = io.afterKill();
        Store w = reopen(after);
        assertThrows(IncompatibleFormatException.class, () -> w.read(A));
        PowerLossIo again = io.afterKill();
        try (StorageGroup r = Fx.open(again, c -> c.readOnly(true))) {
            assertValue(r.store("cubes"), A, A2);
        }
    }

    @Test
    void unknownCompatFlagsAreIgnored() throws Exception {
        PowerLossIo io = twoCommits();
        Fx.patchRoot(io, FILE, 1, b -> Le.i64(b, 48, 1L << 7));
        StorageGroup g = Fx.open(io.afterKill());
        assertValue(g.store("cubes"), A, A2);
        assertCommitted(commit(g, Map.of(A, A1)));
    }

    @Test
    void aRootThatNamesADictionaryTheManifestLacksIsInvalid() throws Exception {
        Dictionary d = TestDictionaries.small();
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = withDictionary(io, d)) {
            assertCommitted(commit(g, Map.of(A, A1, B, B1)));
            assertCommitted(commit(g, Map.of(A, A2, B, B2)));
        }
        assertEquals(1, Fx.root(io, FILE, 1).dictionaries.size());
        Fx.patchRoot(io, FILE, 1, b -> b[RootBlock.FIXED + 12 * 64 + 12] ^= 1);
        Store s = withDictionary(io.afterKill(), d).store("cubes");
        assertValue(s, A, A1);
        assertValue(s, B, B1);
    }

    static StorageGroup withDictionary(PowerLossIo io, Dictionary d) throws IOException {
        return StorageGroup.open(Fx.WORLD, StorageConfig.builder("test:regions").store(Fx.CUBES, d)
                .store(Fx.COLUMNS, null).io(io).build());
    }

    @Test
    void theNextCommitAfterAFallbackReusesTheRejectedSequenceAndKeepsTheOlderRoot() throws Exception {
        PowerLossIo io = twoCommits();
        RootBlock rejected = Fx.root(io, FILE, 1);
        io.corrupt(FILE, (long) rejected.pageOffset(IndexLayout.BRICKS.page(0)) * Format.UNIT + 40,
                new byte[] {1});
        PowerLossIo after = io.afterKill();
        byte[] olderSlot = Arrays.copyOfRange(after.cacheBytes(FILE), 0, Format.SLOT_BYTES);
        StorageGroup g = Fx.open(after);
        byte[] a3 = value("a3", 300);
        assertCommitted(commit(g, Map.of(A, a3)));
        RootBlock retry = Fx.root(after, FILE, 1);
        assertEquals(3, retry.sequence);
        assertTrue(retry.epoch > rejected.epoch, "a retry runs in a later round");
        assertArrayEquals(olderSlot, Arrays.copyOfRange(after.cacheBytes(FILE), 0, Format.SLOT_BYTES));
        assertValue(g.store("cubes"), A, a3);
        assertValue(g.store("cubes"), B, B1);
    }

    @Test
    void aFileIsVerifiedOncePerProcess() throws Exception {
        PowerLossIo io = twoCommits();
        List<IoEvent> rootReads = new ArrayList<>();
        StorageGroup g = Fx.open(io.afterKill(), c -> c.maxOpenFiles(1).listener(e -> {
            if (e.op() == IoEvent.Op.READ && e.position() == 0 && e.path().getFileName().toString()
                    .endsWith(".region")) {
                rootReads.add(e);
            }
        }));
        Key other = Key.of(16, 0, 0);
        for (int i = 0; i < 4; i++) {
            assertCommitted(commit(g, Map.of(A, value("x" + i, 200))));
            assertCommitted(commit(g, Map.of(other, value("y" + i, 200))));
        }
        long ofFile = rootReads.stream().filter(e -> e.path().equals(FILE)).count();
        assertEquals(1, ofFile, "recovery ran again for a file whose handle was evicted");
    }

    @Test
    void recoveryForcesTheChosenRootBeforeTheFirstCommit() throws Exception {
        PowerLossIo io = twoCommits();
        List<IoEvent> events = new ArrayList<>();
        StorageGroup g = Fx.open(io.afterKill(), c -> c.listener(events::add));
        events.clear();
        assertCommitted(commit(g, Map.of(A, A1)));
        List<IoEvent.Op> onFile = events.stream().filter(e -> e.path().equals(FILE)).map(IoEvent::op)
                .filter(o -> o == IoEvent.Op.WRITE || o == IoEvent.Op.FORCE).toList();
        // The rewrite of the recovered root's own commit (two records, one page, the root), its force, then the
        // commit: its records and pages in one write, its root, and one force.
        int firstForce = onFile.indexOf(IoEvent.Op.FORCE);
        assertTrue(firstForce > 0, onFile.toString());
        assertEquals(List.of(IoEvent.Op.WRITE, IoEvent.Op.WRITE, IoEvent.Op.FORCE),
                onFile.subList(firstForce + 1, onFile.size()));
    }

    // ---------------------------------------------------------------- section 9.2

    @Test
    void aFailedForceFailsTheFileAndTheRetryCommitsInALaterRound() throws Exception {
        PowerLossIo io = twoCommits().afterKill();
        StorageGroup g = Fx.open(io);
        Store s = g.store("cubes");
        assertValue(s, A, A2);
        io.failForcesOf(FILE);
        byte[] a3 = value("a3", 300);
        RoundResult r = commit(g, Map.of(A, a3));
        assertFalse(r.allCommitted());
        assertEquals(FILE, r.files().get(0).file());
        assertNotNull(r.files().get(0).failure());
        assertValue(s, A, A2); // reads keep the durable root
        io.healForces(FILE);
        assertCommitted(commit(g, Map.of(A, a3)));
        assertValue(s, A, a3);
        assertValue(reopen(io.afterPowerLoss(new java.util.BitSet(), true)), A, a3);
    }

    @Test
    void threeFailuresInARowFailTheFileForTheProcess() throws Exception {
        PowerLossIo io = twoCommits().afterKill();
        StorageGroup g = Fx.open(io);
        io.failWritesOf(FILE);
        for (int i = 0; i < 3; i++) {
            RoundResult r = commit(g, Map.of(A, value("f" + i, 300)));
            assertNotNull(r.files().get(0).failure());
            assertFalse(r.files().get(0).failure() instanceof FileFailedException, "failure " + i);
        }
        io.healWrites(FILE);
        RoundResult r = commit(g, Map.of(A, A1));
        assertInstanceOf(FileFailedException.class, r.files().get(0).failure());
        assertValue(g.store("cubes"), A, A2);
        // Other files still commit.
        assertCommitted(commit(g, Map.of(Key.of(16, 0, 0), A1)));
    }

    @Test
    void aFailureBetweenSuccessesDoesNotCountTowardsThree() throws Exception {
        PowerLossIo io = twoCommits().afterKill();
        StorageGroup g = Fx.open(io);
        for (int i = 0; i < 4; i++) {
            io.failWritesOf(FILE);
            assertFalse(commit(g, Map.of(A, A1)).allCommitted());
            io.healWrites(FILE);
            assertCommitted(commit(g, Map.of(A, value("ok" + i, 300))));
        }
    }

    @Test
    void aFailedCreationIsSetUpAgainOnTheRetry() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        io.failForcesOf(FILE);
        assertFalse(commit(g, Map.of(A, A1)).allCommitted());
        io.healForces(FILE);
        assertCommitted(commit(g, Map.of(A, A1)));
        assertValue(g.store("cubes"), A, A1);
        assertValue(reopen(io.afterPowerLoss(new java.util.BitSet(), false)), A, A1);
    }

    @Test
    void deletingEveryEntryOfAPageDropsThePage() throws Exception {
        PowerLossIo io = twoCommits();
        StorageGroup g = Fx.open(io.afterKill());
        Map<Key, byte[]> del = new LinkedHashMap<>();
        del.put(A, null);
        del.put(B, null);
        assertCommitted(commit(g, del));
        Store s = g.store("cubes");
        assertAbsent(s, A);
        assertAbsent(s, B);
        RegionFile f = s.file(A);
        Snapshot snap = f.snapshot();
        assertNotNull(snap);
        assertEquals(0, snap.live());
        for (int p = 0; p < 64; p++) {
            assertNull(snap.page(p));
        }
    }

    static int slot(Key k) {
        return IndexLayout.BRICKS.slot(k.x() & 15, k.y() & 15, k.z() & 15);
    }

    static IndexPage page(PowerLossIo io, RootBlock r, Key k) throws FormatException {
        int number = IndexLayout.BRICKS.page(slot(k));
        long at = (long) r.pageOffset(number) * Format.UNIT;
        return IndexPage.decode(Arrays.copyOfRange(io.cacheBytes(FILE), (int) at, (int) at + Format.PAGE_BYTES), 0);
    }
}
