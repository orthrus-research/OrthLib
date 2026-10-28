package dev.orthlib.api.validation;

import java.io.IOException;
import java.io.Reader;
import java.util.Objects;

/**
 * A hard UTF-16 source bound, without mark/reset or an unbounded read-ahead buffer. At the exact limit,
 * one source character may be probed to distinguish EOF; an excess character is never returned.
 * Closing this wrapper closes its source. Parsers that borrow a Reader must not close the wrapper.
 */
public final class BoundedReader extends Reader {

    private final Reader source;
    private final DecodeBudget budget;
    private boolean closed;
    private boolean exhausted;

    public BoundedReader(Reader source, DecodeBudget budget) {
        this.source = Objects.requireNonNull(source);
        this.budget = Objects.requireNonNull(budget);
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, buffer.length);
        if (closed) throw new IOException("Reader is closed");
        if (length == 0) return 0;
        if (exhausted) throw DecodeBudget.limit(DecodePath.ROOT, "Text input limit exceeded");
        if (budget.remainingCharacters() == 0) {
            if (source.read() == -1) return -1;
            exhausted = true;
            throw DecodeBudget.limit(DecodePath.ROOT, "Text input limit exceeded");
        }
        int count = source.read(buffer, offset, (int) Math.min(length, budget.remainingCharacters()));
        if (count == 0) throw new IOException("Reader made no progress");
        if (count > 0) budget.characters(count, DecodePath.ROOT);
        return count;
    }

    @Override
    public int read() throws IOException {
        char[] one = new char[1];
        int count = read(one, 0, 1);
        return count < 0 ? -1 : one[0];
    }

    @Override
    public long skip(long count) throws IOException {
        if (count < 0) throw new IllegalArgumentException("Negative skip");
        char[] buffer = new char[(int) Math.min(count, 1024)];
        long skipped = 0;
        while (skipped < count) {
            int read = read(buffer, 0, (int) Math.min(buffer.length, count - skipped));
            if (read < 0) break;
            if (read == 0) throw new IOException("Reader made no progress");
            skipped += read;
        }
        return skipped;
    }

    @Override
    public void close() throws IOException {
        if (!closed) {
            closed = true;
            source.close();
        }
    }
}
