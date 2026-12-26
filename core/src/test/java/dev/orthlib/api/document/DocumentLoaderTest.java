package dev.orthlib.api.document;

import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;
import dev.orthlib.api.validation.RejectedData;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class DocumentLoaderTest {
    @TempDir Path directory;

    @Test
    void emptyAndExactByteLimitsDecodeButExcessReadsOnlyOneProbe() throws Exception {
        AtomicInteger decodes = new AtomicInteger();
        var loader = loader(new DocumentLoader.Limits(4, 4, 0), 1, source -> {
            decodes.incrementAndGet();
            return new DocumentLoader.Versioned<>(1, new String(source.readAllBytes(), StandardCharsets.UTF_8));
        }, List.of());
        for (String text : List.of("", "abcd")) {
            ObservedInput source = new ObservedInput(text.getBytes(StandardCharsets.UTF_8));
            var loaded = success(loader.load(source));
            assertEquals(text, loaded.value());
            assertEquals(List.of(1), loaded.migrationPath());
            assertFalse(source.closed);
            assertEquals(text.length(), source.readBytes);
        }
        ObservedInput excess = new ObservedInput("abcdefghi".getBytes(StandardCharsets.UTF_8));
        var rejected = rejected(loader.load(excess));
        assertEquals(DecodeProblem.Code.LIMIT, rejected.problem().code());
        assertEquals(new RejectedData.Omitted(RejectedData.Reason.LIMIT), rejected.retained());
        assertEquals(5, excess.readBytes);
        assertEquals(2, decodes.get());
        assertFalse(excess.closed);
    }

    @Test
    void zeroLimitAdmitsOnlyEmptyInputAndCanDisableRetention() throws Exception {
        var loader = loader(new DocumentLoader.Limits(0, 0, 0), 0,
                source -> new DocumentLoader.Versioned<>(0, "empty"), List.of());
        assertEquals("empty", success(loader.load(new ByteArrayInputStream(new byte[0]))).value());
        var rejected = rejected(loader.load(new ByteArrayInputStream(new byte[] { 1, 2 })));
        assertInstanceOf(RejectedData.None.class, rejected.retained());
    }

    @Test
    void chunkedReadsAreBoundedAndDecoderCannotCloseBorrowedSource() throws Exception {
        ObservedInput source = new ObservedInput("abcdef".getBytes(StandardCharsets.UTF_8));
        source.chunk = 1;
        var loader = loader(new DocumentLoader.Limits(6, 0, 0), 1, bytes -> {
            try (bytes) {
                return new DocumentLoader.Versioned<>(1, new String(bytes.readAllBytes(), StandardCharsets.UTF_8));
            }
        }, List.of());
        assertEquals("abcdef", success(loader.load(source)).value());
        assertFalse(source.closed);
        assertEquals(6, source.readBytes);
    }

    @Test
    void stalledAndInterruptedSourcesRemainOperationalWithoutDecodingPrefixes() {
        AtomicInteger decodes = new AtomicInteger();
        var loader = loader(new DocumentLoader.Limits(16, 16, 0), 1, source -> {
            decodes.incrementAndGet();
            return new DocumentLoader.Versioned<>(1, "unexpected");
        }, List.of());
        InputStream stalled = new InputStream() {
            @Override public int read() { return 0; }
            @Override public int read(byte[] bytes, int offset, int length) { return 0; }
        };
        assertThrows(IOException.class, () -> loader.load(stalled));
        IOException broken = new IOException("device failed");
        InputStream interrupted = new InputStream() {
            private boolean first = true;
            @Override public int read() throws IOException { throw broken; }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                if (!first) throw broken;
                first = false;
                bytes[offset] = 1;
                return 1;
            }
        };
        assertSame(broken, assertThrows(IOException.class, () -> loader.load(interrupted)));
        assertEquals(0, decodes.get());
    }

    @Test
    void utf8ReportsMalformedEncodingAndRetainsExactOriginalBytes() throws Exception {
        byte[] original = { 'a', (byte) 0xc3, 0x28 };
        var loader = textLoader(new DocumentLoader.Limits(16, 16, 0));
        var rejected = rejected(loader.load(new ByteArrayInputStream(original)));
        assertEquals(DecodeProblem.Code.INVALID_VALUE, rejected.problem().code());
        assertEquals("Invalid UTF-8 document encoding", rejected.problem().message());
        RejectedData.Complete retained = assertInstanceOf(RejectedData.Complete.class, rejected.retained());
        assertEquals("test:original-utf8", retained.format());
        assertArrayEquals(original, retained.bytes());
        original[0] = 'z';
        retained.bytes()[1] = 0;
        assertArrayEquals(new byte[] { 'a', (byte) 0xc3, 0x28 }, retained.bytes());
    }

    @Test
    void utf8ByteAdmissionPrecedesCharacterDecodingAndHelperOwnsItsInputWhenClosed() throws Exception {
        byte[] text = "é😀".getBytes(StandardCharsets.UTF_8);
        assertEquals(6, text.length);
        assertEquals("é😀", success(textLoader(new DocumentLoader.Limits(6, 0, 0))
                .load(new ByteArrayInputStream(text))).value());
        assertEquals(DecodeProblem.Code.LIMIT, rejected(textLoader(new DocumentLoader.Limits(5, 0, 0))
                .load(new ByteArrayInputStream(text))).problem().code());
        ObservedInput source = new ObservedInput(new byte[] { 'a' });
        var reader = DocumentLoader.utf8Reader(source);
        assertEquals('a', reader.read());
        reader.close();
        assertTrue(source.closed);
        assertEquals(1, source.closes);
        try (var malformed = DocumentLoader.utf8Reader(new ByteArrayInputStream(new byte[] { (byte) 0xff }))) {
            assertThrows(DecodeException.class, () -> malformed.skip(1));
        }
    }

    @Test
    void schemaRejectionRetentionIsFullOrNoneAndPreservesTheOriginalProblem() throws Exception {
        DecodeException invalid = invalid();
        for (int retainedBytes : new int[] { 0, 2, 3 }) {
            var loader = loader(new DocumentLoader.Limits(3, retainedBytes, 0), 1, source -> {
                throw invalid;
            }, List.of());
            var rejected = rejected(loader.load(new ByteArrayInputStream(new byte[] { 1, 2, 3 })));
            assertSame(invalid.problem(), rejected.problem());
            if (retainedBytes == 0) assertInstanceOf(RejectedData.None.class, rejected.retained());
            else if (retainedBytes < 3) assertEquals(new RejectedData.Omitted(RejectedData.Reason.LIMIT), rejected.retained());
            else assertArrayEquals(new byte[] { 1, 2, 3 },
                    assertInstanceOf(RejectedData.Complete.class, rejected.retained()).bytes());
        }
    }

    @Test
    void noncontiguousForwardMigrationsRunInOrderAndReportTheirImmutablePath() throws Exception {
        List<String> calls = new ArrayList<>();
        List<DocumentLoader.Step<String>> plan = new ArrayList<>(List.of(
                new DocumentLoader.Step<>(1, 4, value -> { calls.add("one"); return value + "-four"; }),
                new DocumentLoader.Step<>(4, 7, value -> { calls.add("four"); return value + "-seven"; })));
        var loader = loader(new DocumentLoader.Limits(10, 0, 2), 7,
                source -> new DocumentLoader.Versioned<>(1, "one"), plan);
        plan.clear();
        var result = success(loader.load(new ByteArrayInputStream(new byte[0])));
        assertEquals("one-four-seven", result.value());
        assertEquals(List.of("one", "four"), calls);
        assertEquals(1, result.sourceVersion());
        assertEquals(7, result.targetVersion());
        assertEquals(List.of(1, 4, 7), result.migrationPath());
        assertThrows(UnsupportedOperationException.class, () -> result.migrationPath().add(8));
    }

    @Test
    void incompleteOverlongAndFutureRoutesRejectBeforeAnyMigrationCallback() throws Exception {
        AtomicInteger migrations = new AtomicInteger();
        List<DocumentLoader.Step<String>> incomplete = List.of(
                new DocumentLoader.Step<>(1, 2, value -> { migrations.incrementAndGet(); return value; }));
        var missing = loader(new DocumentLoader.Limits(1, 0, 4), 3,
                source -> new DocumentLoader.Versioned<>(1, "one"), incomplete);
        assertEquals(DecodeProblem.Code.UNSUPPORTED_VERSION,
                rejected(missing.load(new ByteArrayInputStream(new byte[0]))).problem().code());
        var bounded = loader(new DocumentLoader.Limits(1, 0, 1), 3,
                source -> new DocumentLoader.Versioned<>(1, "one"), List.of(incomplete.getFirst(),
                        new DocumentLoader.Step<>(2, 3, value -> { migrations.incrementAndGet(); return value; })));
        assertEquals(DecodeProblem.Code.LIMIT,
                rejected(bounded.load(new ByteArrayInputStream(new byte[0]))).problem().code());
        var future = loader(new DocumentLoader.Limits(1, 0, 4), 3,
                source -> new DocumentLoader.Versioned<>(4, "four"), incomplete);
        assertEquals(DecodeProblem.Code.UNSUPPORTED_VERSION,
                rejected(future.load(new ByteArrayInputStream(new byte[0]))).problem().code());
        assertEquals(0, migrations.get());
    }

    @Test
    void migrationRejectionRetainsInputAndReturnsNoPartialValue() throws Exception {
        AtomicInteger later = new AtomicInteger();
        var loader = loader(new DocumentLoader.Limits(8, 8, 3), 4,
                source -> new DocumentLoader.Versioned<>(1, "original"), List.of(
                        new DocumentLoader.Step<>(1, 2, value -> value + "-changed"),
                        new DocumentLoader.Step<>(2, 3, value -> { throw invalid(); }),
                        new DocumentLoader.Step<>(3, 4, value -> { later.incrementAndGet(); return value; })));
        var result = rejected(loader.load(new ByteArrayInputStream(new byte[] { 3, 2, 1 })));
        assertArrayEquals(new byte[] { 3, 2, 1 },
                assertInstanceOf(RejectedData.Complete.class, result.retained()).bytes());
        assertEquals(0, later.get());
    }

    @Test
    void callbackBugsIoAndFatalErrorsKeepTheirTypesAndIdentity() {
        IOException io = new IOException("local IO");
        RuntimeException bug = new IllegalStateException("bug");
        Error fatal = new AssertionError("fatal");
        var ioLoader = loader(DocumentLoader.Limits.DEFAULT, 1, source -> { throw io; }, List.of());
        assertSame(io, assertThrows(IOException.class, () -> ioLoader.load(new ByteArrayInputStream(new byte[0]))));
        var bugLoader = loader(DocumentLoader.Limits.DEFAULT, 1, source -> { throw bug; }, List.of());
        assertSame(bug, assertThrows(IllegalStateException.class, () -> bugLoader.load(new ByteArrayInputStream(new byte[0]))));
        var fatalLoader = loader(DocumentLoader.Limits.DEFAULT, 1, source -> { throw fatal; }, List.of());
        assertSame(fatal, assertThrows(AssertionError.class, () -> fatalLoader.load(new ByteArrayInputStream(new byte[0]))));
        var nullLoader = loader(DocumentLoader.Limits.DEFAULT, 1, source -> null, List.of());
        assertThrows(NullPointerException.class, () -> nullLoader.load(new ByteArrayInputStream(new byte[0])));
        var nullMigration = loader(DocumentLoader.Limits.DEFAULT, 2,
                source -> new DocumentLoader.Versioned<>(1, "one"),
                List.of(new DocumentLoader.Step<>(1, 2, value -> null)));
        assertThrows(NullPointerException.class, () -> nullMigration.load(new ByteArrayInputStream(new byte[0])));
        var fatalMigration = loader(DocumentLoader.Limits.DEFAULT, 2,
                source -> new DocumentLoader.Versioned<>(1, "one"),
                List.of(new DocumentLoader.Step<>(1, 2, value -> { throw fatal; })));
        assertSame(fatal, assertThrows(AssertionError.class, () -> fatalMigration.load(new ByteArrayInputStream(new byte[0]))));
    }

    @Test
    void invalidPlansAndLimitsFailBeforeAnyInputOrCallback() {
        var edge = new DocumentLoader.Step<String>(1, 2, value -> value);
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Limits(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Limits(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Limits(0, 0, 257));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Step<String>(1, 1, value -> value));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Step<String>(2, 1, value -> value));
        assertThrows(IllegalArgumentException.class, () -> loader(DocumentLoader.Limits.DEFAULT, 2,
                source -> fail("Decoder must not run"), List.of(edge, edge)));
        assertThrows(IllegalArgumentException.class, () -> loader(DocumentLoader.Limits.DEFAULT, 1,
                source -> fail("Decoder must not run"), List.of(edge)));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader<>(DocumentLoader.Limits.DEFAULT,
                "INVALID FORMAT", 1, source -> fail("Decoder must not run"), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Versioned<>(-1, "bad"));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Loaded<>("bad", 1, 3, List.of(1, 2)));
        assertThrows(IllegalArgumentException.class, () -> new DocumentLoader.Loaded<>("bad", 1, 2, List.of(1, 1, 2)));
    }

    @Test
    void fileLoadingClosesTheFileAndNeverRewritesMigratedOrRejectedBytes() throws Exception {
        Path file = directory.resolve("document.bin");
        byte[] original = { 1, 2, 3 };
        Files.write(file, original);
        var migration = loader(DocumentLoader.Limits.DEFAULT, 2,
                source -> new DocumentLoader.Versioned<>(1, "old"),
                List.of(new DocumentLoader.Step<>(1, 2, value -> "current")));
        assertEquals("current", success(migration.load(file)).value());
        assertArrayEquals(original, Files.readAllBytes(file));
        var reject = loader(DocumentLoader.Limits.DEFAULT, 1, source -> { throw invalid(); }, List.of());
        assertInstanceOf(DecodeResult.Rejected.class, reject.load(file));
        assertArrayEquals(original, Files.readAllBytes(file));
        Files.delete(file);
        assertFalse(Files.exists(file));
    }

    @Test
    void maximumRouteIsBoundedWithoutVersionArithmeticOrOverflow() throws Exception {
        List<DocumentLoader.Step<String>> steps = new ArrayList<>();
        for (int version = 0; version < 256; version++) {
            steps.add(new DocumentLoader.Step<>(version, version + 1, value -> value));
        }
        var loader = loader(new DocumentLoader.Limits(0, 0, 256), 256,
                source -> new DocumentLoader.Versioned<>(0, "value"), steps);
        assertEquals(257, success(loader.load(new ByteArrayInputStream(new byte[0]))).migrationPath().size());
        steps.add(new DocumentLoader.Step<>(256, 257, value -> value));
        assertThrows(IllegalArgumentException.class, () -> loader(DocumentLoader.Limits.DEFAULT, 257,
                source -> fail("Decoder must not run"), steps));
        var high = loader(DocumentLoader.Limits.DEFAULT, Integer.MAX_VALUE,
                source -> new DocumentLoader.Versioned<>(Integer.MAX_VALUE - 1, "value"),
                List.of(new DocumentLoader.Step<>(Integer.MAX_VALUE - 1, Integer.MAX_VALUE, value -> value)));
        assertEquals(Integer.MAX_VALUE,
                success(high.load(new ByteArrayInputStream(new byte[0]))).targetVersion());
    }

    private static DocumentLoader<String> textLoader(DocumentLoader.Limits limits) {
        return loader(limits, 1, source -> {
            try (var reader = DocumentLoader.utf8Reader(source)) {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[16];
                int count;
                while ((count = reader.read(buffer)) != -1) text.append(buffer, 0, count);
                return new DocumentLoader.Versioned<>(1, text.toString());
            }
        }, List.of());
    }

    private static DocumentLoader<String> loader(DocumentLoader.Limits limits, int target,
                                                   DocumentLoader.Decoder<String> decoder,
                                                   List<DocumentLoader.Step<String>> steps) {
        return new DocumentLoader<>(limits, "test:original-utf8", target, decoder, steps);
    }

    private static DecodeException invalid() {
        return new DecodeException(new DecodeProblem(DecodeProblem.Code.INVALID_VALUE,
                DecodePath.ROOT.field("value"), "Value is invalid"));
    }

    private static <T> T success(DecodeResult<T> result) {
        if (result instanceof DecodeResult.Success<T> success) return success.value();
        return fail("Expected complete document, received " + result);
    }

    private static <T> DecodeResult.Rejected<T> rejected(DecodeResult<T> result) {
        if (result instanceof DecodeResult.Rejected<T> rejected) return rejected;
        return fail("Expected document rejection, received " + result);
    }

    private static final class ObservedInput extends ByteArrayInputStream {
        private int readBytes;
        private int chunk = Integer.MAX_VALUE;
        private boolean closed;
        private int closes;

        private ObservedInput(byte[] bytes) { super(bytes); }

        @Override
        public synchronized int read(byte[] bytes, int offset, int length) {
            int count = super.read(bytes, offset, Math.min(length, chunk));
            if (count > 0) readBytes += count;
            return count;
        }

        @Override
        public synchronized int read() {
            int value = super.read();
            if (value >= 0) readBytes++;
            return value;
        }

        @Override
        public void close() { closed = true; closes++; }
    }
}
