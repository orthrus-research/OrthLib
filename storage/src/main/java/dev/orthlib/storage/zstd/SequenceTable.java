package dev.orthlib.storage.zstd;

/**
 * A decoding table for one sequence field: literals lengths, offsets or match lengths (RFC 8878, section 3.1.1.3.2).
 * Each state's cell joins its FSE transition with its code's value: {@link #cells} holds the next state's baseline in
 * bits 0-15, the bits to read for the next state in bits 16-23 and the code's extra bits in bits 24-31; {@link #base}
 * holds the code's baseline value. For offsets the extra bits are the offset code itself and the baseline is unused.
 */
final class SequenceTable {
    enum Kind {
        LITERALS(35, 9), OFFSETS(31, 8), MATCHES(52, 9);

        final int maxSymbol;
        final int maxLog;
        /** Each code's extra bits (for offsets, the code itself) and baseline value (for offsets, unused). */
        final int[] extraBits;
        final int[] values;

        Kind(int maxSymbol, int maxLog) {
            this.maxSymbol = maxSymbol;
            this.maxLog = maxLog;
            extraBits = new int[maxSymbol + 1];
            values = new int[maxSymbol + 1];
            for (int s = 0; s <= maxSymbol; s++) {
                switch (ordinal()) {
                    case 0 -> {
                        extraBits[s] = Codes.LITERALS_BITS[s];
                        values[s] = Codes.LITERALS_BASE[s];
                    }
                    case 2 -> {
                        extraBits[s] = Codes.MATCHES_BITS[s];
                        values[s] = Codes.MATCHES_BASE[s];
                    }
                    default -> extraBits[s] = s;
                }
            }
        }
    }

    /** The code tables of RFC 8878, section 3.1.1.3.2.1.1, in a class of their own so that Kind can use them. */
    private static final class Codes {

        static final int[] LITERALS_BASE = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 18, 20, 22,
        24, 28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536};
        static final int[] LITERALS_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3,
        4, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
        static final int[] MATCHES_BASE = {3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22,
        23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027,
        2051, 4099, 8195, 16387, 32771, 65539};
        static final int[] MATCHES_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    }

    private static final short[] LITERALS_DEFAULT = {4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2,
        2, 2, 2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1};
    private static final short[] MATCHES_DEFAULT = {1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1};
    private static final short[] OFFSETS_DEFAULT = {1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, -1, -1, -1, -1, -1};

    /** The predefined tables (RFC 8878, section 3.1.1.3.2.2). Never written after class initialisation. */
    static final SequenceTable LITERALS_PREDEFINED = predefined(Kind.LITERALS, LITERALS_DEFAULT, 6);
    static final SequenceTable MATCHES_PREDEFINED = predefined(Kind.MATCHES, MATCHES_DEFAULT, 6);
    static final SequenceTable OFFSETS_PREDEFINED = predefined(Kind.OFFSETS, OFFSETS_DEFAULT, 5);

    final Kind kind;
    final int[] cells = new int[1 << Fse.MAX_LOG];
    final int[] base = new int[1 << Fse.MAX_LOG];
    int log;

    SequenceTable(Kind kind) {
        this.kind = kind;
    }

    private static SequenceTable predefined(Kind kind, short[] defaults, int log) {
        SequenceTable t = new SequenceTable(kind);
        short[] counts = new short[256];
        System.arraycopy(defaults, 0, counts, 0, defaults.length);
        t.fill(counts, defaults.length - 1, log, new int[1 << Fse.MAX_LOG], new int[256]);
        return t;
    }

    /** Fills this table from normalized counts that add up to {@code 1 << log}. */
    void fill(short[] counts, int maxSymbol, int log, int[] symbols, int[] symbolNext) {
        Fse.spread(counts, maxSymbol, log, symbols, symbolNext);
        this.log = log;
        int[] extraBits = kind.extraBits;
        int[] values = kind.values;
        int size = 1 << log;
        for (int u = 0; u < size; u++) {
            int s = symbols[u];
            int next = symbolNext[s]++;
            int nb = log - (31 - Integer.numberOfLeadingZeros(next));
            cells[u] = ((next << nb) - size) | nb << 16 | extraBits[s] << 24;
            base[u] = values[s];
        }
    }

    /** Makes this table the one-state table of an RLE mode: every sequence uses {@code symbol}. */
    void fillRle(int symbol) {
        log = 0;
        set(0, symbol, 0, 0);
    }

    private void set(int state, int symbol, int nbBits, int nextBase) {
        cells[state] = nextBase | nbBits << 16 | kind.extraBits[symbol] << 24;
        base[state] = kind.values[symbol];
    }

    /** Reads this field's mode-2 table description at {@code a[pos, end)}; returns its size in bytes. */
    int read(byte[] a, int pos, int end, Fse.Description d, int[] fseCells, int[] symbolNext) throws ZstdException {
        Fse.readDescription(a, pos, end, kind.maxSymbol, kind.maxLog, d);
        fill(d.counts, d.maxSymbol, d.accuracyLog, fseCells, symbolNext);
        return d.size;
    }
}
