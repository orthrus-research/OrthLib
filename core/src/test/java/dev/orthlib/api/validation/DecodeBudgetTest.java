package dev.orthlib.api.validation;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.*;

final class DecodeBudgetTest {

    @Test
    void inclusiveCountersRejectBeforeOverflowAndKeepUnspentBudget() throws Exception {
        DecodeBudget budget = new DecodeBudget(new DecodeLimits(2, 2, Long.MAX_VALUE, 3, 2));
        budget.node(0, DecodePath.ROOT);
        budget.node(2, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> budget.node(1, DecodePath.ROOT));
        budget.characters(Long.MAX_VALUE - 1, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> budget.characters(2, DecodePath.ROOT));
        assertEquals(1, budget.remainingCharacters());
        budget.characters(1, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> budget.characters(1, DecodePath.ROOT));
        for (int n : new int[] { 2, 3 }) budget.stringLength(n, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> budget.stringLength(4, DecodePath.ROOT));
        budget.numberLength(2, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> budget.numberLength(3, DecodePath.ROOT));
        assertThrows(IllegalArgumentException.class, () -> budget.characters(-1, DecodePath.ROOT));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(257, 1, 1, 1, 1));
    }

    @Test
    void rootDepthZeroAndZeroBudgetsAreExplicit() throws Exception {
        DecodeBudget budget = new DecodeBudget(new DecodeLimits(0, 1, 0, 0, 0));
        assertThrows(DecodeException.class, () -> budget.node(1, DecodePath.ROOT));
        budget.node(0, DecodePath.ROOT);
        budget.stringLength(0, DecodePath.ROOT);
        budget.numberLength(0, DecodePath.ROOT);
        assertThrows(DecodeException.class, () -> new DecodeBudget(new DecodeLimits(0, 0, 0, 0, 0)).node(0, DecodePath.ROOT));
    }

    @Test
    void readerBoundsSingleBulkSkipAndExactEndWithoutMarkReset() throws Exception {
        for (int length : new int[] { 3, 4, 5 }) {
            ObservedReader source = new ObservedReader("x".repeat(length));
            BoundedReader reader = bounded(source, 4);
            assertFalse(reader.markSupported());
            assertThrows(IOException.class, reader::reset);
            assertEquals('x', reader.read());
            assertEquals(2, reader.skip(2));
            if (length == 3) assertEquals(-1, reader.read());
            else {
                char[] buffer = new char[8];
                assertEquals(1, reader.read(buffer, 2, 6));
                if (length == 4) assertEquals(-1, reader.read());
                else {
                    assertThrows(DecodeException.class, reader::read);
                    int after = source.readCount;
                    assertThrows(DecodeException.class, reader::read);
                    assertEquals(after, source.readCount, "Sticky excess must not drain the source");
                }
            }
            assertFalse(source.closed);
            reader.close();
            reader.close();
            assertEquals(1, source.closes);
        }
    }

    @Test
    void emptyReadDoesNotProbeAndUtf16CountsSurrogatesSeparately() throws Exception {
        ObservedReader source = new ObservedReader("\uD83D\uDE00");
        BoundedReader reader = bounded(source, 1);
        assertEquals(0, reader.read(new char[0], 0, 0));
        assertEquals(0, source.readCount);
        assertEquals('\uD83D', reader.read());
        assertThrows(DecodeException.class, reader::read);
        assertEquals(-1, bounded(new StringReader(""), 0).read());
        assertThrows(DecodeException.class, () -> bounded(new StringReader("x"), 0).read());
        assertThrows(IllegalArgumentException.class, () -> reader.skip(-1));
    }

    @Test
    void pathsAndMessagesAreBoundedAndRetainedBytesAreOwned() {
        DecodePath path = DecodePath.ROOT.field("'\n\\" + "x".repeat(100_000));
        for (int i = 0; i < 1000; i++) path = path.field("child").index(i);
        assertTrue(path.toString().length() <= DecodePath.MAX_CHARACTERS);
        assertFalse(path.toString().contains("\n"));
        DecodeProblem problem = new DecodeProblem(DecodeProblem.Code.INVALID_VALUE, path, "\n".repeat(100_000));
        assertTrue(problem.message().length() <= 256);
        assertFalse(problem.message().contains("\n"));
        byte[] bytes = { 1, 2, 3 };
        RejectedData.Complete retained = new RejectedData.Complete("test:bytes", bytes);
        bytes[0] = 9;
        retained.bytes()[1] = 9;
        assertArrayEquals(new byte[] { 1, 2, 3 }, retained.bytes());
        assertThrows(NullPointerException.class, () -> new DecodeResult.Success<>(null));
    }

    private static BoundedReader bounded(Reader source, long characters) {
        return new BoundedReader(source, new DecodeBudget(new DecodeLimits(1, 1, characters, 1, 1)));
    }

    private static final class ObservedReader extends Reader {
        private final String text;
        private int readCount;
        private boolean closed;
        private int closes;

        private ObservedReader(String text) { this.text = text; }

        @Override
        public int read(char[] target, int offset, int length) {
            if (length == 0) return 0;
            if (readCount == text.length()) return -1;
            int count = Math.min(length, text.length() - readCount);
            text.getChars(readCount, readCount + count, target, offset);
            readCount += count;
            return count;
        }

        @Override
        public void close() { closed = true; closes++; }
    }
}
