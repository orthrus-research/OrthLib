package dev.orthlib.api.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class AtomicFilesTest {
    @TempDir Path directory;

    @Test
    void realAtomicReplacementWritesExactBytesAndLeavesNoTemporarySibling() throws Exception {
        Path target = directory.resolve("settings.bin");
        Files.write(target, new byte[] { 9, 9 });
        byte[] bytes = { 1, 2, 3, 4 };
        var result = AtomicFiles.replace(target, bytes, 4);
        assertEquals(4, result.byteCount());
        assertArrayEquals(bytes, Files.readAllBytes(target));
        try (var entries = Files.list(directory)) {
            assertEquals(List.of(target), entries.toList());
        }
        AtomicFiles.replace(target, new byte[0], 0);
        assertEquals(0, Files.size(target));
    }

    @Test
    void realFirstWriteAndMissingParentHaveExplicitOutcomes() throws Exception {
        Path target = directory.resolve("new.bin");
        AtomicFiles.replace(target, new byte[] { 1 }, 1);
        assertArrayEquals(new byte[] { 1 }, Files.readAllBytes(target));
        Path missing = directory.resolve("absent").resolve("file.bin");
        var failure = assertThrows(AtomicFiles.ReplacementException.class,
                () -> AtomicFiles.replace(missing, new byte[] { 1 }, 1));
        assertEquals(AtomicFiles.Phase.CREATE_TEMP, failure.phase());
        assertEquals(AtomicFiles.Effect.UNCHANGED, failure.effect());
        assertFalse(Files.exists(missing.getParent()));
    }

    @Test
    void invalidBoundsRejectBeforeAnyFileOperation() {
        FakeOperations operations = new FakeOperations();
        Path target = directory.resolve("settings.bin");
        assertThrows(IllegalArgumentException.class,
                () -> AtomicFiles.replace(target, new byte[] { 1, 2 }, 1, operations));
        assertThrows(IllegalArgumentException.class,
                () -> AtomicFiles.replace(target, new byte[0], -1, operations));
        assertThrows(IllegalArgumentException.class,
                () -> AtomicFiles.replace(target.toAbsolutePath().getRoot(), new byte[0], 0, operations));
        assertTrue(operations.calls.isEmpty());
    }

    @Test
    void encodingIsCopiedBeforeEffectsAndFileIsForcedAndClosedBeforeMove() throws Exception {
        byte[] source = { 1, 2, 3 };
        FakeOperations operations = new FakeOperations();
        operations.afterCreate = () -> source[0] = 99;
        AtomicFiles.replace(directory.resolve("settings.bin"), source, 3, operations);
        assertArrayEquals(new byte[] { 1, 2, 3 }, operations.target);
        assertEquals(List.of(AtomicFiles.Phase.CREATE_TEMP, AtomicFiles.Phase.OPEN_TEMP,
                AtomicFiles.Phase.WRITE, AtomicFiles.Phase.FORCE, AtomicFiles.Phase.CLOSE,
                AtomicFiles.Phase.MOVE), operations.calls);
        assertEquals(1, operations.closes);
        assertEquals(1, operations.moves);
        assertEquals(0, operations.deletes);
    }

    @Test
    void relativeSegmentsArePreservedForTheTemporaryParentAndDestination() throws Exception {
        FakeOperations operations = new FakeOperations();
        Path target = directory.resolve("possible-link").resolve("..").resolve("settings.bin");
        AtomicFiles.replace(target, new byte[] { 1 }, 1, operations);
        assertEquals(target.toAbsolutePath().getParent(), operations.createdParent);
        assertEquals(target.toAbsolutePath(), operations.movedDestination);
        assertNotEquals(target.toAbsolutePath().normalize(), operations.movedDestination,
                "Lexical normalization could change the target after a symlink segment");
    }

    @Test
    void everyPreMoveIoFailurePreservesTargetAndReportsItsPhase() {
        for (AtomicFiles.Phase phase : List.of(AtomicFiles.Phase.CREATE_TEMP, AtomicFiles.Phase.OPEN_TEMP,
                AtomicFiles.Phase.WRITE, AtomicFiles.Phase.FORCE, AtomicFiles.Phase.CLOSE)) {
            FakeOperations operations = new FakeOperations();
            IOException cause = new IOException("failure at " + phase);
            operations.failures.put(phase, cause);
            var failure = assertThrows(AtomicFiles.ReplacementException.class,
                    () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1, 2, 3 }, 3, operations));
            assertEquals(phase, failure.phase());
            assertEquals(AtomicFiles.Effect.UNCHANGED, failure.effect());
            assertSame(cause, failure.getCause());
            assertArrayEquals(new byte[] { 9 }, operations.target);
            assertEquals(0, operations.moves);
            assertEquals(phase == AtomicFiles.Phase.CREATE_TEMP ? 0 : 1, operations.deletes);
            assertEquals(phase == AtomicFiles.Phase.CREATE_TEMP || phase == AtomicFiles.Phase.OPEN_TEMP ? 0 : 1,
                    operations.closes);
            assertFalse(operations.temporaryExists);
        }
    }

    @Test
    void failedAtomicMoveIsNotRetriedAndIsConservativelyUncertain() {
        for (boolean movedBeforeThrow : new boolean[] { false, true }) {
            FakeOperations operations = new FakeOperations();
            operations.moveBeforeFailure = movedBeforeThrow;
            operations.failures.put(AtomicFiles.Phase.MOVE, new IOException("move failed"));
            var failure = assertThrows(AtomicFiles.ReplacementException.class,
                    () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations));
            assertEquals(AtomicFiles.Phase.MOVE, failure.phase());
            assertEquals(AtomicFiles.Effect.UNCERTAIN, failure.effect());
            assertArrayEquals(new byte[] { movedBeforeThrow ? (byte) 1 : (byte) 9 }, operations.target);
            assertEquals(1, operations.moves);
            assertEquals(1, operations.closes);
            assertEquals(1, operations.deletes);
        }
    }

    @Test
    void unsupportedAtomicMoveLeavesTargetUnchangedAndHasNoNonAtomicFallback() {
        FakeOperations operations = new FakeOperations();
        operations.failures.put(AtomicFiles.Phase.MOVE,
                new AtomicMoveNotSupportedException("temporary", "target", "unsupported"));
        var failure = assertThrows(AtomicFiles.ReplacementException.class,
                () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations));
        assertEquals(AtomicFiles.Effect.UNCHANGED, failure.effect());
        assertArrayEquals(new byte[] { 9 }, operations.target);
        assertEquals(1, operations.moves);
        assertEquals(1, operations.deletes);
    }

    @Test
    void writeFailureRetainsCloseAndTemporaryCleanupEvidenceInOrder() {
        FakeOperations operations = new FakeOperations();
        IOException write = new IOException("write");
        IOException close = new IOException("close");
        IOException delete = new IOException("delete");
        operations.failures.put(AtomicFiles.Phase.WRITE, write);
        operations.failures.put(AtomicFiles.Phase.CLOSE, close);
        operations.failures.put(AtomicFiles.Phase.CLEANUP, delete);
        var failure = assertThrows(AtomicFiles.ReplacementException.class,
                () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations));
        assertEquals(AtomicFiles.Phase.WRITE, failure.phase());
        assertSame(write, failure.getCause());
        assertEquals(2, failure.getSuppressed().length);
        var closeEvidence = assertInstanceOf(AtomicFiles.ReplacementException.class, failure.getSuppressed()[0]);
        var cleanupEvidence = assertInstanceOf(AtomicFiles.ReplacementException.class, failure.getSuppressed()[1]);
        assertEquals(AtomicFiles.Phase.CLOSE, closeEvidence.phase());
        assertSame(close, closeEvidence.getCause());
        assertEquals(AtomicFiles.Phase.CLEANUP, cleanupEvidence.phase());
        assertSame(delete, cleanupEvidence.getCause());
        assertTrue(operations.temporaryExists);
        assertEquals(1, operations.closes);
        assertEquals(1, operations.deletes);
    }

    @Test
    void closeFailureIsNotRetriedButTemporaryCleanupIsStillAttempted() {
        FakeOperations operations = new FakeOperations();
        operations.failures.put(AtomicFiles.Phase.CLOSE, new IOException("close"));
        operations.failures.put(AtomicFiles.Phase.CLEANUP, new IOException("cleanup"));
        var failure = assertThrows(AtomicFiles.ReplacementException.class,
                () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[0], 0, operations));
        assertEquals(AtomicFiles.Phase.CLOSE, failure.phase());
        assertEquals(1, operations.closes);
        assertEquals(1, operations.deletes);
        assertEquals(1, failure.getSuppressed().length);
        assertEquals(AtomicFiles.Phase.CLEANUP,
                assertInstanceOf(AtomicFiles.ReplacementException.class, failure.getSuppressed()[0]).phase());
    }

    @Test
    void runtimeAndFatalFailuresKeepTheirIdentityWhileOwnedCleanupIsAttempted() {
        for (Throwable unexpected : List.of(new IllegalStateException("bug"), new AssertionError("fatal"))) {
            FakeOperations operations = new FakeOperations();
            operations.unexpectedWrite = unexpected;
            Throwable received = assertThrows(unexpected.getClass(),
                    () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations));
            assertSame(unexpected, received);
            assertEquals(1, operations.closes);
            assertEquals(1, operations.deletes);
            assertEquals(0, operations.moves);
        }
    }

    @Test
    void fatalCleanupTakesPrecedenceOverAnOrdinaryFailureAndStillAttemptsRemainingCleanup() {
        FakeOperations operations = new FakeOperations();
        IOException original = new IOException("write failed");
        Error fatal = new AssertionError("fatal close");
        operations.failures.put(AtomicFiles.Phase.WRITE, original);
        operations.unexpectedClose = fatal;
        operations.failures.put(AtomicFiles.Phase.CLEANUP, new IOException("delete failed"));
        assertSame(fatal, assertThrows(AssertionError.class,
                () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations)));
        assertEquals(2, fatal.getSuppressed().length);
        assertSame(original, fatal.getSuppressed()[0].getCause());
        assertEquals(AtomicFiles.Phase.CLEANUP,
                assertInstanceOf(AtomicFiles.ReplacementException.class, fatal.getSuppressed()[1]).phase());
        assertEquals(1, operations.deletes);
    }

    @Test
    void primaryFatalFailureSurvivesFatalCleanupWithoutSelfSuppression() {
        FakeOperations operations = new FakeOperations();
        Error fatal = new AssertionError("same fatal");
        operations.unexpectedWrite = fatal;
        operations.unexpectedClose = fatal;
        assertSame(fatal, assertThrows(AssertionError.class,
                () -> AtomicFiles.replace(directory.resolve("settings.bin"), new byte[] { 1 }, 1, operations)));
        assertEquals(0, fatal.getSuppressed().length);
        assertEquals(1, operations.closes);
        assertEquals(1, operations.deletes);
    }

    private static final class FakeOperations implements AtomicFiles.Operations {
        private final List<AtomicFiles.Phase> calls = new ArrayList<>();
        private final EnumMap<AtomicFiles.Phase, IOException> failures = new EnumMap<>(AtomicFiles.Phase.class);
        private byte[] target = { 9 };
        private byte[] temporaryBytes = new byte[0];
        private boolean temporaryExists;
        private boolean moveBeforeFailure;
        private int closes;
        private int moves;
        private int deletes;
        private Runnable afterCreate = () -> { };
        private Path createdParent;
        private Path movedDestination;
        private Throwable unexpectedWrite;
        private Throwable unexpectedClose;

        @Override
        public Path createTemp(Path parent) throws IOException {
            createdParent = parent;
            event(AtomicFiles.Phase.CREATE_TEMP);
            temporaryExists = true;
            afterCreate.run();
            return parent.resolve("owned-temporary.tmp");
        }

        @Override
        public AtomicFiles.Output open(Path path) throws IOException {
            event(AtomicFiles.Phase.OPEN_TEMP);
            return new AtomicFiles.Output() {
                @Override
                public void write(byte[] data) throws IOException {
                    temporaryBytes = data.clone();
                    event(AtomicFiles.Phase.WRITE);
                    rethrowUnexpected(unexpectedWrite);
                }

                @Override public void force() throws IOException { event(AtomicFiles.Phase.FORCE); }

                @Override
                public void close() throws IOException {
                    closes++;
                    event(AtomicFiles.Phase.CLOSE);
                    rethrowUnexpected(unexpectedClose);
                }
            };
        }

        @Override
        public void move(Path source, Path destination) throws IOException {
            movedDestination = destination;
            moves++;
            if (moveBeforeFailure) applyMove();
            event(AtomicFiles.Phase.MOVE);
            if (!moveBeforeFailure) applyMove();
        }

        private void applyMove() {
            target = Arrays.copyOf(temporaryBytes, temporaryBytes.length);
            temporaryExists = false;
        }

        @Override
        public void delete(Path path) throws IOException {
            deletes++;
            event(AtomicFiles.Phase.CLEANUP);
            temporaryExists = false;
        }

        private void event(AtomicFiles.Phase phase) throws IOException {
            calls.add(phase);
            IOException failure = failures.get(phase);
            if (failure != null) throw failure;
        }

        private static void rethrowUnexpected(Throwable failure) {
            if (failure instanceof RuntimeException runtime) throw runtime;
            if (failure instanceof Error fatal) throw fatal;
        }
    }
}
