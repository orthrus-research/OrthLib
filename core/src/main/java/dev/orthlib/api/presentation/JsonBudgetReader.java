package dev.orthlib.api.presentation;

import dev.orthlib.api.validation.BoundedReader;
import dev.orthlib.api.validation.DecodeBudget;
import dev.orthlib.api.validation.DecodePath;

import java.io.IOException;
import java.io.Reader;

/** Length guard only. Gson remains the JSON grammar authority. No token strings are allocated here. */
final class JsonBudgetReader extends Reader {

    private final BoundedReader source;
    private final DecodeBudget budget;
    private boolean quoted;
    private boolean escaped;
    private boolean literal;
    private boolean number;
    private long tokenLength;
    private boolean failed;

    JsonBudgetReader(Reader source, DecodeBudget budget) {
        this.source = new BoundedReader(source, budget);
        this.budget = budget;
    }

    @Override
    public int read(char[] buffer, int offset, int length) throws IOException {
        if (failed) throw DecodeBudget.limit(DecodePath.ROOT, "JSON token limit exceeded");
        int count = source.read(buffer, offset, length);
        try {
            for (int i = offset; i < offset + Math.max(0, count); i++) inspect(buffer[i]);
        } catch (IOException failure) {
            failed = true;
            throw failure;
        }
        return count;
    }

    private void inspect(char c) throws IOException {
        if (quoted) {
            if (!escaped && c == '"') {
                quoted = false;
                tokenLength = 0;
                return;
            }
            budget.stringLength(++tokenLength, DecodePath.ROOT);
            if (escaped) escaped = false;
            else if (c == '\\') escaped = true;
            return;
        }
        if (c == '"') {
            quoted = true;
            escaped = false;
            literal = false;
            tokenLength = 0;
        } else if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\uFEFF' || "{}[],:".indexOf(c) >= 0) {
            literal = false;
            tokenLength = 0;
        } else {
            if (!literal) {
                literal = true;
                number = c == '-' || c >= '0' && c <= '9';
                tokenLength = 0;
            }
            tokenLength++;
            if (number) budget.numberLength(tokenLength, DecodePath.ROOT);
            else budget.stringLength(tokenLength, DecodePath.ROOT);
        }
    }

    @Override
    public void close() throws IOException { source.close(); }
}
