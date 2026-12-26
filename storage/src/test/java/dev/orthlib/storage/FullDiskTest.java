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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.FileChannelIo;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * A full disk and dead files (docs/region-storage-format.md, section 9.2): a failure the library recognises as lack
 * of space fails its round without counting towards the three that make a file dead, and {@link
 * StorageGroup#reviveFiles} takes a dead file back on probation.
 */
class FullDiskTest {
    static final Key A = Key.of(0, 0, 0);
    static final Key B = Key.of(16, 0, 0);
    static final Path FILE_A = cubeFile(0, 0, 0);
    static final Path FILE_B = cubeFile(1, 0, 0);

    /** A group whose two files each hold a committed value. */
    private static StorageGroup twoFiles(PowerLossIo io) throws IOException {
        StorageGroup g = Fx.open(io);
        assertCommitted(commit(g, Map.of(A, value("a0", 300), B, value("b0", 300))));
        return g;
    }

    // ---------------------------------------------------------------- telling lack of space apart

    @Test
    void theSystemsTextsForLackOfSpaceAreRecognised() {
        for (String t : OutOfSpace.TEXTS) {
            assertEquals(t, OutOfSpace.matching(new IOException(t)), t);
        }
        assertNotNull(OutOfSpace.matching(new IOException("wrapped", new IOException("No space left on device"))));
        assertNull(OutOfSpace.matching(new IOException("Input/output error")));
        assertNull(OutOfSpace.matching(new IOException(PowerLossIo.UNKNOWN_TEXT)));
        assertNull(OutOfSpace.matching(new IOException((String) null)));
    }

    @Test
    void aFileNamedLikeTheTextIsNotLackOfSpace() {
        // A FileSystemException's message starts with its file: only its reason may say why.
        assertNull(OutOfSpace.matching(new FileSystemException("/w/No space left on device", null, "I/O error")));
        assertNotNull(OutOfSpace.matching(new FileSystemException("/w/x", null, "Disk quota exceeded")));
    }

    /** What a write to {@code /dev/full} fails with in this JVM, or a skip where there is none. */
    private static String devFullText() {
        Path full = Path.of("/dev/full");
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(full), "no /dev/full here");
        IOException e = assertThrows(IOException.class, () -> {
            try (java.nio.channels.FileChannel c = java.nio.channels.FileChannel.open(full,
                    java.nio.file.StandardOpenOption.WRITE)) {
                c.write(java.nio.ByteBuffer.wrap(new byte[1]));
            }
        });
        return e.getMessage();
    }

    @Test
    void theJvmsOwnTextForEnospcIsLearnedFromDevFull() {
        String text = devFullText();
        OutOfSpace.forgetLesson();
        // The lesson itself, not the built-in English texts: this fails in an English JVM too when learning breaks.
        assertEquals(text, OutOfSpace.learnedText());
        assertNotNull(OutOfSpace.matching(new IOException("write: " + text)), text);
    }

    @Test
    void anInterruptedThreadStillLearnsTheLessonAndKeepsItsInterrupt() {
        String text = devFullText();
        OutOfSpace.forgetLesson();
        Thread.currentThread().interrupt();
        try {
            assertEquals(text, OutOfSpace.learnedText());
            assertTrue(Thread.currentThread().isInterrupted(), "the interrupt status was lost");
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void onlyALessonThatLooksLikeEnospcIsKept() {
        List<String> en = OutOfSpace.CONTROLS_EN;
        // English messages: only English ENOSPC.
        assertEquals("No space left on device", OutOfSpace.accept("No space left on device", en));
        assertNull(OutOfSpace.accept("Input/output error", en));
        assertNull(OutOfSpace.accept("Operation not permitted", en));
        // Translated messages: a text of its own.
        List<String> de = List.of("Ist kein Verzeichnis", "Ist ein Verzeichnis", "Der Dateiname ist zu lang");
        String enospc = "Auf dem Gerät ist kein Speicherplatz mehr verfügbar";
        assertEquals(enospc, OutOfSpace.accept(enospc, de));
        // Nothing to check it against, or nothing at all: the built-in texts and the free space remain.
        assertNull(OutOfSpace.accept(enospc, List.of()));
        assertNull(OutOfSpace.accept(null, en));
        assertNull(OutOfSpace.accept("Write failed", de));
        assertNull(OutOfSpace.accept(" ", de));
    }

    @Test
    void aTranslatedLessonIsCheckedAgainstEveryControl() {
        List<String> de = List.of("Ist kein Verzeichnis", "Ist ein Verzeichnis", "Der Dateiname ist zu lang");
        String enospc = "Auf dem Gerät ist kein Speicherplatz mehr verfügbar";
        // A /dev/full that fails with a control's errno teaches nothing, whichever control it is.
        for (String control : de) {
            assertNull(OutOfSpace.accept(control, de), control);
        }
        // Nor does one that fails with an English text the library already knows.
        for (String t : OutOfSpace.TEXTS) {
            assertNull(OutOfSpace.accept(t, de), t);
        }
        // Each control must be there, with a text of its own, and in one language.
        for (int i = 0; i < de.size(); i++) {
            List<@org.jspecify.annotations.Nullable String> missing = new java.util.ArrayList<>(de);
            missing.set(i, null);
            assertNull(OutOfSpace.accept(enospc, missing), "control " + i + " missing");
            List<String> mixed = new java.util.ArrayList<>(de);
            mixed.set(i, OutOfSpace.CONTROLS_EN.get(i));
            assertNull(OutOfSpace.accept(enospc, mixed), "control " + i + " in English");
        }
        assertNull(OutOfSpace.accept(enospc, List.of("Fehler", "Fehler", "Der Dateiname ist zu lang")));
    }

    @Test
    void theControlsAreTheJvmsOwnTexts() throws IOException {
        devFullText(); // skips where there is no /dev/full
        // In an English JVM the controls are English glibc's; in any JVM each control is a text of its own.
        List<String> made = new java.util.ArrayList<>();
        for (Object[] c : new Object[][] {{"/dev/full/x", java.nio.file.StandardOpenOption.READ},
                {"/dev", java.nio.file.StandardOpenOption.WRITE},
                {"/dev/" + "x".repeat(300), java.nio.file.StandardOpenOption.READ}}) {
            FileSystemException e = assertThrows(FileSystemException.class,
                    () -> java.nio.channels.FileChannel.open(Path.of((String) c[0]),
                            (java.nio.file.OpenOption) c[1]).close(), (String) c[0]);
            made.add(e.getReason());
        }
        assertEquals(3, Set.copyOf(made).size(), made.toString());
        if (made.get(0).equals("Not a directory")) {
            assertEquals(OutOfSpace.CONTROLS_EN, made);
        }
        assertEquals(devFullText(), OutOfSpace.accept(devFullText(), made));
    }

    @Test
    void aLessonCutShortIsTriedOnlyAFewTimes() {
        int[] calls = {0};
        OutOfSpace.lessonFrom(() -> {
            calls[0]++;
            throw new ClosedByInterruptException();
        });
        try {
            for (int i = 0; i < 10; i++) {
                assertNull(OutOfSpace.learnedText());
            }
            assertEquals(OutOfSpace.ATTEMPTS, calls[0]);
            // A lesson that settles is asked once.
            calls[0] = 0;
            OutOfSpace.lessonFrom(() -> {
                calls[0]++;
                return "taught";
            });
            for (int i = 0; i < 10; i++) {
                assertEquals("taught", OutOfSpace.learnedText());
            }
            assertEquals(1, calls[0]);
            // So is one that fails for good.
            calls[0] = 0;
            OutOfSpace.lessonFrom(() -> {
                calls[0]++;
                throw new IOException("no device");
            });
            for (int i = 0; i < 10; i++) {
                assertNull(OutOfSpace.learnedText());
            }
            assertEquals(1, calls[0]);
        } finally {
            OutOfSpace.lessonFrom(null);
        }
    }

    @Test
    void aReusedExceptionIsJudgedByTheLastOperationThatThrewIt() throws IOException {
        // A seam that throws one cached instance for every failure (StorageIo asks for fresh ones).
        IOException cached = new IOException("Input/output error");
        HookIo hook = new HookIo(Fx.memory());
        Io io = new Io(hook, List.of());
        for (int i = 1; i < FILE_A.getNameCount(); i++) {
            io.createDirectory(0, FILE_A.getRoot().resolve(FILE_A.subpath(0, i)));
        }
        try (Io.File f = io.open(0, FILE_A, dev.orthlib.storage.io.StorageIo.OpenMode.CREATE)) {
            hook.hook((p, op, w) -> {
                throw cached;
            });
            assertSame(cached, assertThrows(IOException.class, () -> f.writeFully(1, new byte[8], 0, 8, 0)));
            assertTrue(io.neededSpace(cached), "a write needs space");
            assertSame(cached, assertThrows(IOException.class,
                    () -> f.readFully(1, java.nio.ByteBuffer.allocate(8), 0)));
            assertFalse(io.neededSpace(cached), "the read threw it last");
            assertFalse(io.neededSpace(new IOException("wrapped", cached)));
            assertSame(cached, assertThrows(IOException.class, () -> f.force(1)));
            assertTrue(io.neededSpace(cached), "the force threw it last");
            hook.clearHook();
        }
    }

    @Test
    void lowFreeSpaceIsLackOfSpaceWhateverTheText() throws IOException {
        PowerLossIo io = Fx.memory();
        IOException unknown = new IOException(PowerLossIo.UNKNOWN_TEXT);
        assertNull(OutOfSpace.classify(FILE_A, unknown, io), "1 TiB free and an unknown text");
        io.fill(PowerLossIo.Full.FREE_SPACE, false);
        OutOfSpaceException o = OutOfSpace.classify(FILE_A, unknown, io);
        assertNotNull(o);
        assertSame(unknown, o.getCause());
        assertEquals(FILE_A, o.file());
        assertEquals(0, o.usableBytes());
    }

    @Test
    void interruptsTypedErrorsAndBugsAreNeverLackOfSpace() {
        PowerLossIo io = Fx.memory();
        io.fill(PowerLossIo.Full.FREE_SPACE, false);
        assertNull(OutOfSpace.classify(FILE_A, new ClosedByInterruptException(), io));
        assertNull(OutOfSpace.classify(FILE_A, new InterruptedIOException("No space left on device"), io));
        assertNull(OutOfSpace.classify(FILE_A, new CorruptFileException(FILE_A, "no root verifies"), io));
        assertNull(OutOfSpace.classify(FILE_A, new IllegalStateException("No space left on device"), io));
    }

    @Test
    void theDefaultSeamReportsTheUsableSpaceOfTheNearestFolder() throws IOException {
        Path missing = Path.of("build", "no-such-folder", "x.region").toAbsolutePath();
        long usable = FileChannelIo.instance().usableSpace(missing);
        assertTrue(usable > 0, "usable " + usable);
    }

    // ---------------------------------------------------------------- the rule

    @Test
    void aFullDiskFailsRoundsButKillsNoFile() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.TEXT, false);
        for (int i = 0; i < 6; i++) {
            RoundResult r = commit(g, Map.of(A, value("a" + i, 300), B, value("b" + i, 300)));
            assertFalse(r.allCommitted(), "round " + i);
            boolean own = false;
            for (RoundResult.FileResult f : r.files()) {
                Throwable t = f.failure();
                assertNotNull(t);
                if (t instanceof OutOfSpaceException) {
                    own = true;
                } else {
                    // The other file failed with the round, and says why.
                    assertInstanceOf(RoundAbortedException.class, t, t::toString);
                    assertInstanceOf(OutOfSpaceException.class, t.getCause(), t::toString);
                }
            }
            assertTrue(own, "no file failed for lack of space: " + r);
            assertTrue(g.deadFiles().isEmpty(), "round " + i + ": " + g.deadFiles());
        }
        assertEquals(6, g.counters().outOfSpaceFailures());
        assertEquals(0, g.counters().revivedFiles());
        assertValue(g.store("cubes"), A, value("a0", 300)); // reads keep the durable root
        io.fill(PowerLossIo.Full.NO, false);
        assertCommitted(commit(g, Map.of(A, value("a9", 300), B, value("b9", 300))));
        assertValue(g.store("cubes"), A, value("a9", 300));
        g.close();
    }

    @Test
    void aFullDiskShownOnlyByItsFreeSpaceKillsNoFile() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.FREE_SPACE, false);
        for (int i = 0; i < 4; i++) {
            assertFalse(commit(g, Map.of(A, value("a" + i, 300))).allCommitted());
        }
        assertTrue(g.deadFiles().isEmpty(), g.deadFiles().toString());
        assertEquals(4, g.counters().outOfSpaceFailures());
        io.fill(PowerLossIo.Full.NO, false);
        assertCommitted(commit(g, Map.of(A, value("a9", 300))));
        g.close();
    }

    @Test
    void aFullManifestHoldsTheAbortNoteAndSaysWhy() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.TEXT, true);
        // The first round fails in prepare: its note cannot be written, so the group is abort pending.
        assertFalse(commit(g, Map.of(A, value("a1", 300), B, value("b1", 300))).allCommitted());
        assertTrue(g.abortPending());
        RoundResult r = commit(g, Map.of(A, value("a2", 300)));
        Throwable t = r.files().get(0).failure();
        assertInstanceOf(RoundRefusedException.class, t);
        assertInstanceOf(OutOfSpaceException.class, t.getCause(), t::toString);
        assertTrue(g.deadFiles().isEmpty());
        io.fill(PowerLossIo.Full.NO, false);
        assertCommitted(commit(g, Map.of(A, value("a3", 300), B, value("b3", 300))));
        assertFalse(g.abortPending());
        g.close();
    }

    @Test
    void aFullDiskItCannotRecogniseStillKillsAFileAfterThree() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.UNRECOGNISED, false);
        for (int i = 0; i < 3; i++) {
            assertFalse(commit(g, Map.of(A, value("a" + i, 300))).allCommitted());
        }
        assertEquals(Set.of(FILE_A), g.deadFiles());
        assertEquals(0, g.counters().outOfSpaceFailures());
        assertInstanceOf(FileFailedException.class, commit(g, Map.of(A, value("a3", 300))).files().get(0).failure());
        g.close();
    }

    // ---------------------------------------------------------------- reviving

    @Test
    void aRevivedFileRecoversAndCommitsAgain() throws IOException, InterruptedException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.UNRECOGNISED, false);
        for (int i = 0; i < 3; i++) {
            commit(g, Map.of(A, value("a" + i, 300)));
        }
        io.fill(PowerLossIo.Full.NO, false);
        assertEquals(Set.of(FILE_A), g.reviveFiles(g.deadFiles()));
        assertTrue(g.deadFiles().isEmpty());
        assertEquals(1, g.counters().revivedFiles());
        int before = io.ops().size();
        assertCommitted(commit(g, Map.of(A, value("a9", 300), B, value("b9", 300))));
        // The revived file recovers in full first: its chosen root is written again and forced before the commit.
        List<String> round = io.ops().subList(before, io.ops().size());
        assertEquals(2, round.stream().filter(o -> o.equals("force " + FILE_A)).count(), round.toString());
        assertEquals(1, round.stream().filter(o -> o.equals("force " + FILE_B)).count(), round.toString());
        assertValue(g.store("cubes"), A, value("a9", 300));
        g.close();
        // And a crash after it changes nothing: the next open reads the revived file's commit.
        StorageGroup again = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false));
        assertValue(again.store("cubes"), A, value("a9", 300));
        again.close();
    }

    @Test
    void aRevivedFileIsOnProbation() throws IOException, InterruptedException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.UNRECOGNISED, false);
        for (int i = 0; i < 3; i++) {
            commit(g, Map.of(A, value("a" + i, 300)));
        }
        assertEquals(Set.of(FILE_A), g.reviveFiles(Set.of(FILE_A)));
        // Still full: one more failure that counts, and it is dead again.
        assertFalse(commit(g, Map.of(A, value("a3", 300))).allCommitted());
        assertEquals(Set.of(FILE_A), g.deadFiles());
        io.fill(PowerLossIo.Full.NO, false);
        assertInstanceOf(FileFailedException.class, commit(g, Map.of(A, value("a4", 300))).files().get(0).failure());
        assertEquals(Set.of(FILE_A), g.reviveFiles(Set.of(FILE_A)));
        assertCommitted(commit(g, Map.of(A, value("a5", 300))));
        // A commit ends the probation: two failures no longer kill it.
        io.fill(PowerLossIo.Full.UNRECOGNISED, false);
        for (int i = 0; i < 2; i++) {
            assertFalse(commit(g, Map.of(A, value("a6", 300))).allCommitted());
        }
        assertTrue(g.deadFiles().isEmpty(), g.deadFiles().toString());
        assertEquals(2, g.counters().revivedFiles());
        g.close();
    }

    @Test
    void reviveLeavesLiveUnknownAndCorruptFilesAlone() throws IOException, InterruptedException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        g.close();
        // Both root slots of B unreadable: recovery refuses the file.
        PowerLossIo crashed = io.afterKill();
        crashed.corrupt(FILE_B, 0, new byte[2 * Format.SLOT_BYTES]);
        g = Fx.open(crashed);
        assertFalse(commit(g, Map.of(B, value("b1", 300))).allCommitted());
        assertEquals(Set.of(FILE_B), g.deadFiles());
        assertEquals(Set.of(), g.reviveFiles(List.of(FILE_A, FILE_B, cubeFile(9, 9, 9))));
        assertEquals(Set.of(FILE_B), g.deadFiles());
        assertEquals(0, g.counters().revivedFiles());
        assertCommitted(commit(g, Map.of(A, value("a1", 300))));
        g.close();
    }

    @Test
    void reviveWaitsForTheRoundInFlight() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.UNRECOGNISED, false);
        for (int i = 0; i < 3; i++) {
            commit(g, Map.of(A, value("a" + i, 300)));
        }
        io.fill(PowerLossIo.Full.NO, false);
        Round open = g.round();
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<Set<Path>> revived = new AtomicReference<>();
        Thread t = Thread.ofVirtual().start(() -> {
            started.countDown();
            try {
                revived.set(g.reviveFiles(Set.of(FILE_A)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        t.join(200);
        assertTrue(t.isAlive(), "revive did not wait for the open round");
        assertEquals(Set.of(FILE_A), g.deadFiles());
        open.close();
        t.join(5000);
        assertEquals(Set.of(FILE_A), revived.get());
        assertCommitted(commit(g, Map.of(A, value("a9", 300))));
        g.close();
    }

    @Test
    void reviveNeedsAWriter() throws IOException {
        PowerLossIo io = Fx.memory();
        twoFiles(io).close();
        StorageGroup r = Fx.open(io, c -> c.readOnly(true));
        assertThrows(IllegalStateException.class, () -> r.reviveFiles(Set.of(FILE_A)));
        r.close();
        StorageGroup w = Fx.open(io);
        w.close();
        assertThrows(IllegalStateException.class, () -> w.reviveFiles(Set.of(FILE_A)));
    }

    // ---------------------------------------------------------------- what may lack space

    @Test
    void aDamagedFileOnANearlyFullDiskStillDies() throws IOException {
        PowerLossIo io = Fx.memory();
        twoFiles(io).close();
        PowerLossIo crashed = io.afterKill();
        // Far under 64 MiB free, but the failure is a read: recovery cannot read the file's roots.
        crashed.usable(1 << 20);
        crashed.failReadsOf(FILE_A);
        StorageGroup g = Fx.open(crashed);
        for (int i = 0; i < 3; i++) {
            Throwable t = commit(g, Map.of(A, value("a" + i, 300))).files().get(0).failure();
            assertNotNull(t);
            assertFalse(t instanceof OutOfSpaceException, () -> "a failed read counted as lack of space: " + t);
        }
        assertEquals(Set.of(FILE_A), g.deadFiles());
        assertEquals(0, g.counters().outOfSpaceFailures());
        // The other file is not held back.
        assertCommitted(commit(g, Map.of(B, value("b1", 300))));
        g.close();
    }

    @Test
    void aWriteOnANearlyFullDiskIsLackOfSpaceWhateverItSays() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.usable(1 << 20);
        io.failWritesOf(FILE_A);
        for (int i = 0; i < 4; i++) {
            assertInstanceOf(OutOfSpaceException.class, commit(g, Map.of(A, value("a" + i, 300))).files().get(0)
                    .failure());
        }
        assertTrue(g.deadFiles().isEmpty(), g.deadFiles().toString());
        g.close();
    }

    @Test
    void forcesCreationsAndFolderSyncsCanLackSpace() throws IOException {
        Key c = Key.of(32, 0, 0); // region (2, 0, 0), which does not exist yet
        for (String op : List.of("force", "create", "sync")) {
            PowerLossIo io = Fx.memory();
            StorageGroup g = twoFiles(io);
            io.fill(PowerLossIo.Full.UNRECOGNISED, false, Set.of(op));
            io.usable(1 << 20);
            for (int i = 0; i < 4; i++) {
                RoundResult r = commit(g, Map.of(A, value("a" + i, 300), c, value("c" + i, 300)));
                assertFalse(r.allCommitted(), op + " round " + i);
                assertTrue(r.files().stream().anyMatch(f -> f.failure() instanceof OutOfSpaceException),
                        () -> op + ": " + r);
            }
            assertTrue(g.deadFiles().isEmpty(), op + ": " + g.deadFiles());
            io.fill(PowerLossIo.Full.NO, false);
            assertCommitted(commit(g, Map.of(A, value("a9", 300), c, value("c9", 300))));
            assertValue(g.store("cubes"), c, value("c9", 300));
            g.close();
        }
    }

    @Test
    void aCreationThatSaysSoInItsReasonIsLackOfSpace() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        io.fill(PowerLossIo.Full.TEXT, false, Set.of("create"));
        RoundResult r = commit(g, Map.of(Key.of(32, 0, 0), value("c0", 300)));
        OutOfSpaceException o = assertInstanceOf(OutOfSpaceException.class, r.files().get(0).failure());
        assertInstanceOf(FileSystemException.class, o.getCause());
        assertEquals(-1, o.usableBytes(), "the reason decided, not the free space");
        g.close();
    }

    @Test
    void theOthersOfAMixedRoundNameTheLackOfSpace() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = twoFiles(io);
        g.close();
        PowerLossIo crashed = io.afterKill();
        crashed.failReadsOf(FILE_A); // A fails first, for a reason that counts
        crashed.fill(PowerLossIo.Full.TEXT, false, Set.of("write"));
        g = Fx.open(crashed);
        Key c = Key.of(32, 0, 0);
        // In this order, so that the failure that counts comes first in the round.
        Map<Key, byte[]> puts = new java.util.LinkedHashMap<>();
        puts.put(A, value("a1", 300));
        puts.put(B, value("b1", 300));
        puts.put(c, value("c1", 300));
        RoundResult r = commit(g, puts);
        assertFalse(r.allCommitted());
        assertFalse(r.files().get(0).failure() instanceof OutOfSpaceException, r::toString);
        boolean sawNoSpace = false;
        for (RoundResult.FileResult f : r.files()) {
            Throwable t = f.failure();
            if (t instanceof RoundAbortedException) {
                assertInstanceOf(OutOfSpaceException.class, t.getCause(), t::toString);
            }
            sawNoSpace |= t instanceof OutOfSpaceException;
        }
        assertTrue(sawNoSpace, r.toString());
        g.close();
    }

    @Test
    void aDeadFileThatRecoveryRefusesIsNotRevived() throws IOException, InterruptedException {
        PowerLossIo io = Fx.memory();
        twoFiles(io).close();
        PowerLossIo crashed = io.afterKill();
        StorageGroup g = Fx.open(crashed);
        // Two failures that count: recovery reads the file, and its rewrite of the chosen root fails.
        crashed.failWritesOf(FILE_A);
        for (int i = 0; i < 2; i++) {
            assertFalse(commit(g, Map.of(A, value("a" + i, 300))).allCommitted());
        }
        crashed.healWrites(FILE_A);
        // The third: neither root slot verifies any more, so recovery refuses the file, and it is dead as well.
        crashed.corrupt(FILE_A, 0, new byte[2 * Format.SLOT_BYTES]);
        assertInstanceOf(CorruptFileException.class, commit(g, Map.of(A, value("a2", 300))).files().get(0)
                .failure());
        assertEquals(Set.of(FILE_A), g.deadFiles());
        assertEquals(Set.of(), g.reviveFiles(Set.of(FILE_A)));
        assertEquals(0, g.counters().revivedFiles());
        assertEquals(Set.of(FILE_A), g.deadFiles());
        assertFalse(commit(g, Map.of(A, value("a3", 300))).allCommitted());
        assertCommitted(commit(g, Map.of(B, value("b3", 300))));
        g.close();
    }
}
