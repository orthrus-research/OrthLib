package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.io.Reader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class VisualJsonBudgetTest {

    private static final String START = "{\"format\":1,\"modules\":[],\"extra\":\"";

    @Test
    void stringsAndKeysRespectInclusiveRawLengthAtEveryChunkBoundary() throws Exception {
        int limit = VisualJson.LIMITS.maxStringCharacters();
        for (int chunk : new int[] { 1, 7, 1024 }) {
            for (int size : new int[] { limit - 1, limit, limit + 1 }) {
                GeneratedReader reader = new GeneratedReader(START, size, 'x', "\"}", chunk);
                if (size <= limit) assertEquals(List.of(), VisualJson.modules(reader));
                else assertThrows(ManifestException.class, () -> VisualJson.modules(reader));
                assertFalse(reader.closed);
            }
        }
        String key = "k".repeat(limit);
        assertEquals(List.of(), VisualJson.modules(new StringReader("{\"format\":1,\"modules\":[],\"" + key + "\":0}")));
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader(
            "{\"format\":1,\"modules\":[],\"" + key + "k\":0}")));
    }

    @Test
    void hugeStringAndExponentStopReadingBeforeWholeTokenCanReachGson() {
        for (boolean number : new boolean[] { false, true }) {
            String prefix = number ? "{\"format\":1e+" : START;
            GeneratedReader reader = new GeneratedReader(prefix, 10_000_000, number ? '9' : 'x', number ? "}" : "\"}", 17);
            ManifestException failure = assertThrows(ManifestException.class, () -> VisualJson.modules(reader));
            int tokenLimit = number ? VisualJson.LIMITS.maxNumberCharacters() : VisualJson.LIMITS.maxStringCharacters();
            assertTrue(reader.position <= prefix.length() + tokenLimit + 1024, "Only a bounded read-ahead chunk may be consumed");
            assertTrue(failure.getMessage().length() <= 770);
            assertFalse(reader.closed);
        }
    }

    @Test
    void numericLengthIsBoundedBeforeBigDecimalAndExponentFailuresAreDataErrors() throws Exception {
        int limit = VisualJson.LIMITS.maxNumberCharacters();
        for (int size : new int[] { limit - 1, limit, limit + 1 }) {
            String text = "{\"format\":1,\"modules\":[],\"extra\":" + "9".repeat(size) + "}";
            if (size <= limit) assertEquals(List.of(), VisualJson.modules(new StringReader(text)));
            else assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader(text)));
        }
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader("{\"format\":1e9999999999999999999,\"modules\":[]}")));
        assertEquals(List.of(), VisualJson.modules(new StringReader("\uFEFF{\"format\":1e+0,\"modules\":[]}")));
    }

    @Test
    void escapesAndSurrogatesCountTheirWholeSourceSpellingWithoutChangingGrammar() throws Exception {
        for (int chunk : new int[] { 1, 2, 3, 7 }) {
            String text = START + "\\\"\\\\\\u0041\uD83D\uDE00" + "\"}";
            GeneratedReader reader = new GeneratedReader(text, 0, 'x', "", chunk);
            assertEquals(List.of(), VisualJson.modules(reader));
        }
        String escaped = "\\u0041".repeat(VisualJson.LIMITS.maxStringCharacters() / 6);
        assertEquals(List.of(), VisualJson.modules(new StringReader(START + escaped + "\"}")));
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader(START + escaped + "\\u0041\"}")));
    }

    @Test
    void totalInputBoundaryIncludesWhitespaceAndNeverNeedsMarkOrReset() throws Exception {
        String document = "{\"format\":1,\"modules\":[]}";
        int limit = (int) VisualJson.LIMITS.maxTextCharacters();
        for (int size : new int[] { limit - 1, limit, limit + 1 }) {
            GeneratedReader reader = new GeneratedReader(document, size - document.length(), ' ', "", 113);
            if (size <= limit) assertEquals(List.of(), VisualJson.modules(reader));
            else assertThrows(ManifestException.class, () -> VisualJson.modules(reader));
            assertFalse(reader.markSupported());
            assertFalse(reader.closed);
        }
    }

    @Test
    void duplicateTrailingVersionAndDiagnosticPathRulesSurviveBudgeting() {
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader("{\"format\":1,\"format\":1,\"modules\":[]}")));
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader("{\"format\":1,\"modules\":[]}{}")));
        assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader("{\"format\":2,\"modules\":[]}")));
        ManifestException missing = assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader("{\"format\":1}")));
        assertTrue(missing.getMessage().contains("$.modules"));
        String key = "k".repeat(16000);
        ManifestException duplicate = assertThrows(ManifestException.class, () -> VisualJson.modules(new StringReader(
            "{\"" + key + "\":0,\"" + key + "\":0}")));
        assertTrue(duplicate.getMessage().length() <= 770);
    }

    @Test
    void fallbackDiagnosticsNeverRetainRawExceptionMessagesOrPayloadCauses() {
        String huge = "untrusted".repeat(20000);
        ManifestException failure = new ManifestException(huge, huge, new IllegalArgumentException(huge));
        assertTrue(failure.getMessage().length() <= 770);
        StringWriter rendered = new StringWriter();
        failure.printStackTrace(new PrintWriter(rendered));
        assertFalse(rendered.toString().contains(huge));
        assertTrue(failure.getCause().getMessage().length() <= 128);
        Reader source = new Reader() {
            @Override public int read(char[] buffer, int offset, int length) { throw new IllegalStateException(huge); }
            @Override public void close() { fail("Borrowed Reader must stay open"); }
        };
        ManifestException parse = assertThrows(ManifestException.class, () -> VisualJson.modules(source));
        assertNotNull(parse.getCause());
        assertTrue(parse.getCause().getMessage().length() <= 128);
        assertFalse(parse.getCause().getMessage().contains(huge));
        assertTrue(parse.getMessage().length() <= 770);
    }

    /** Emits a huge virtual token without allocating it; deliberately has no mark/reset implementation. */
    private static final class GeneratedReader extends Reader {
        private final String prefix;
        private final int repeated;
        private final char value;
        private final String suffix;
        private final int chunk;
        private int position;
        private boolean closed;

        private GeneratedReader(String prefix, int repeated, char value, String suffix, int chunk) {
            this.prefix = prefix;
            this.repeated = repeated;
            this.value = value;
            this.suffix = suffix;
            this.chunk = chunk;
        }

        @Override
        public int read(char[] buffer, int offset, int length) {
            if (length == 0) return 0;
            int end = prefix.length() + repeated + suffix.length();
            if (position == end) return -1;
            int count = Math.min(Math.min(length, chunk), end - position);
            for (int i = 0; i < count; i++, position++) {
                buffer[offset + i] = position < prefix.length() ? prefix.charAt(position) :
                    position < prefix.length() + repeated ? value : suffix.charAt(position - prefix.length() - repeated);
            }
            return count;
        }

        @Override
        public void close() { closed = true; }
    }
}
