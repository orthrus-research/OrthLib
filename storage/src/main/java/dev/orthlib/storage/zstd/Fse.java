package dev.orthlib.storage.zstd;

/**
 * FSE table descriptions and decoding tables (RFC 8878, section 4.1).
 *
 * <p>A decoding table cell is one {@code int}: the symbol in bits 0-7, the number of bits to read for the next state in
 * bits 8-15, and the next state's baseline in bits 16-31.
 */
final class Fse {
    /** The largest accuracy log any FSE table in a frame may have (literals and match lengths: 9). */
    static final int MAX_LOG = 9;

    private Fse() {
    }

    /** What {@link #readDescription} read. */
    static final class Description {
        /** Normalized counts, -1 for "less than 1", indexed by symbol; entries past {@link #maxSymbol} are zero. */
        final short[] counts = new short[256];
        int accuracyLog;
        int maxSymbol;
        /** Bytes the description took. */
        int size;
    }

    /**
     * Reads a table description from {@code a[pos, end)}: an accuracy log of at most {@code maxLog} and normalized
     * counts for symbols up to {@code maxSymbol}, which must add up to exactly the table size.
     */
    static void readDescription(byte[] a, int pos, int end, int maxSymbol, int maxLog, Description out)
            throws ZstdException {
        if (pos >= end) throw ZstdException.truncated("FSE table description is empty");
        short[] counts = out.counts;
        java.util.Arrays.fill(counts, (short) 0);
        long bit = 0;
        int log = (int) bits(a, pos, end, bit, 4) + 5;
        bit += 4;
        if (log > maxLog) throw ZstdException.corrupt("FSE accuracy log " + log + " is over " + maxLog);
        int remaining = (1 << log) + 1;
        int threshold = 1 << log;
        int nbBits = log + 1;
        int symbol = 0;
        boolean previousZero = false;
        while (remaining > 1 && symbol <= maxSymbol) {
            if (previousZero) {
                // Repeat flags: each 2-bit field adds that many zero-count symbols, and 3 means another field follows.
                int repeat;
                do {
                    repeat = (int) bits(a, pos, end, bit, 2);
                    bit += 2;
                    symbol += repeat;
                    if (bit > 8L * (end - pos)) throw ZstdException.truncated("FSE table description is truncated");
                } while (repeat == 3);
                if (symbol > maxSymbol) break;
            }
            int max = (2 * threshold - 1) - remaining;
            int value = (int) bits(a, pos, end, bit, nbBits);
            int count;
            if ((value & (threshold - 1)) < max) {
                count = value & (threshold - 1);
                bit += nbBits - 1;
            } else {
                count = value & (2 * threshold - 1);
                if (count >= threshold) count -= max;
                bit += nbBits;
            }
            count--;
            remaining -= count < 0 ? -count : count;
            counts[symbol++] = (short) count;
            previousZero = count == 0;
            if (remaining < threshold) {
                if (remaining <= 1) break;
                nbBits = 32 - Integer.numberOfLeadingZeros(remaining);
                threshold = 1 << (nbBits - 1);
            }
            if (symbol > maxSymbol) break;
        }
        if (remaining != 1) throw ZstdException.corrupt("FSE counts do not fill the table");
        long size = (bit + 7) >>> 3;
        if (size > end - pos) throw ZstdException.truncated("FSE table description is truncated");
        out.accuracyLog = log;
        out.maxSymbol = symbol - 1;
        out.size = (int) size;
    }

    /** Up to 32 bits of the forward bitstream at {@code a[pos, end)}, from bit {@code bit}; zeros past the end. */
    private static long bits(byte[] a, int pos, int end, long bit, int n) {
        long byteIndex = pos + (bit >>> 3);
        int shift = (int) (bit & 7);
        long v;
        if (byteIndex + 8 <= end) {
            v = LittleEndian.getLong(a, (int) byteIndex);
        } else {
            v = 0;
            for (int k = 0; k < 8 && byteIndex + k < end; k++) v |= (a[(int) byteIndex + k] & 0xFFL) << (8 * k);
        }
        return (v >>> shift) & ((1L << n) - 1);
    }

    /**
     * Spreads the symbols of normalized counts for symbols {@code 0..maxSymbol} over {@code 1 << log} cells (RFC
     * 8878, section 4.1.1): {@code symbols[u]} receives the symbol of state {@code u}, and {@code symbolNext[s]} the
     * first "next state" number of symbol {@code s}. The counts must add up to the table size, as {@link
     * #readDescription} ensures.
     */
    static void spread(short[] counts, int maxSymbol, int log, int[] symbols, int[] symbolNext) {
        int size = 1 << log;
        int high = size - 1;
        for (int s = 0; s <= maxSymbol; s++) {
            if (counts[s] == -1) {
                symbols[high--] = s;
                symbolNext[s] = 1;
            } else {
                symbolNext[s] = counts[s];
            }
        }
        int mask = size - 1;
        int step = (size >>> 1) + (size >>> 3) + 3;
        int position = 0;
        if (high == size - 1) {
            for (int s = 0; s <= maxSymbol; s++) {
                for (int i = counts[s]; i > 0; i--) {
                    symbols[position] = s;
                    position = (position + step) & mask;
                }
            }
        } else {
            for (int s = 0; s <= maxSymbol; s++) {
                for (int i = counts[s]; i > 0; i--) {
                    symbols[position] = s;
                    do {
                        position = (position + step) & mask;
                    } while (position > high);
                }
            }
        }
    }

    /**
     * Builds the decoding table of {@code 1 << log} cells for the normalized counts of symbols {@code 0..maxSymbol}.
     * The counts must add up to the table size, as {@link #readDescription} ensures.
     */
    static void build(short[] counts, int maxSymbol, int log, int[] cells, int[] symbolNext) {
        spread(counts, maxSymbol, log, cells, symbolNext);
        int size = 1 << log;
        for (int u = 0; u < size; u++) {
            int s = cells[u];
            int next = symbolNext[s]++;
            int nb = log - (31 - Integer.numberOfLeadingZeros(next));
            cells[u] = s | nb << 8 | ((next << nb) - size) << 16;
        }
    }
}
