// Parts of this file are ported from Zstandard 1.6.0 (lib/compress/fse_compress.c),
// Copyright (c) Meta Platforms, Inc. and affiliates, under its BSD licence: see NOTICE.

package dev.orthlib.storage.zstd;

/**
 * FSE on the encoding side (RFC 8878, section 4.1): normalizing a histogram, writing a table description, building an
 * encoding table and pricing symbols against one. The encoding table is the inverse of the decoding table
 * {@link Fse#spread} defines, so it uses the same spread.
 */
final class FseEncoder {
    /** {@code round(256 * log2(i))} for {@code i} up to the largest table, so that costs are in 1/256 bits. */
    static final int[] LOG2_256 = new int[(1 << 12) + 1];

    static {
        for (int i = 1; i < LOG2_256.length; i++) LOG2_256[i] = (int) Math.round(256 * Math.log(i) / Math.log(2));
    }

    private FseEncoder() {
    }

    /**
     * An encoding table: for each symbol, {@code deltaNbBits} and {@code deltaFindState}, and the state table, as in
     * zstd's {@code FSE_buildCTable}. It keeps the normalized counts it was built from, for pricing.
     */
    static final class Table {
        final short[] counts = new short[256];
        final int[] deltaNbBits = new int[256];
        final int[] deltaFindState = new int[256];
        final int[] states;
        int log;
        int maxSymbol;

        Table(int maxLog) {
            states = new int[1 << maxLog];
        }

        /** Builds the table from normalized counts of symbols {@code 0..maxSymbol} that add up to {@code 1 << log}. */
        void build(short[] norm, int maxSymbol, int log, int[] symbols, int[] scratch) {
            this.log = log;
            this.maxSymbol = maxSymbol;
            java.util.Arrays.fill(counts, (short) 0);
            System.arraycopy(norm, 0, counts, 0, maxSymbol + 1);
            Fse.spread(counts, maxSymbol, log, symbols, scratch);
            int size = 1 << log;
            int total = 0;
            int[] cumul = scratch;
            for (int s = 0; s <= maxSymbol; s++) {
                int c = counts[s];
                if (c == 0) {
                    deltaNbBits[s] = ((log + 1) << 16) - size;
                    deltaFindState[s] = 0;
                    cumul[s] = total;
                } else if (c == -1 || c == 1) {
                    deltaNbBits[s] = (log << 16) - size;
                    deltaFindState[s] = total - 1;
                    cumul[s] = total;
                    total += 1;
                } else {
                    int maxBitsOut = log - (31 - Integer.numberOfLeadingZeros(c - 1));
                    int minStatePlus = c << maxBitsOut;
                    deltaNbBits[s] = (maxBitsOut << 16) - minStatePlus;
                    deltaFindState[s] = total - c;
                    cumul[s] = total;
                    total += c;
                }
            }
            for (int s = maxSymbol + 1; s < 256; s++) {
                deltaNbBits[s] = ((log + 1) << 16) - size;
                deltaFindState[s] = 0;
            }
            for (int u = 0; u < size; u++) states[cumul[symbols[u]]++] = size + u;
        }

        /** The first state of a stream whose last symbol is {@code symbol} (zstd's {@code FSE_initCState2}). */
        int initState(int symbol) {
            int dnb = deltaNbBits[symbol];
            int nbBitsOut = (dnb + (1 << 15)) >>> 16;
            int value = (nbBitsOut << 16) - dnb;
            return states[(value >>> nbBitsOut) + deltaFindState[symbol]];
        }

        /**
         * The cost, in 1/256 bits, of the histogram's symbols {@code 0..maxSymbol} against this table, or -1 when the
         * table cannot code one of them.
         */
        long cost(int[] histogram, int maxSymbol) {
            if (maxSymbol > this.maxSymbol) {
                for (int s = this.maxSymbol + 1; s <= maxSymbol; s++) if (histogram[s] != 0) return -1;
                maxSymbol = this.maxSymbol;
            }
            long bits = 0;
            int whole = log << 8;
            for (int s = 0; s <= maxSymbol; s++) {
                int h = histogram[s];
                if (h == 0) continue;
                int c = counts[s];
                if (c == 0) return -1;
                bits += (long) h * (whole - (c < 0 ? 0 : LOG2_256[c]));
            }
            return bits;
        }
    }

    /**
     * zstd's {@code FSE_optimalTableLog}: the accuracy log for {@code total} symbols with the largest value
     * {@code maxSymbol}, at most {@code maxLog}.
     */
    static int optimalLog(int maxLog, int total, int maxSymbol) {
        int maxBitsSrc = (31 - Integer.numberOfLeadingZeros(total - 1)) - 2;
        int minBits = Math.min((31 - Integer.numberOfLeadingZeros(total - 1)) + 1,
                (31 - Integer.numberOfLeadingZeros(maxSymbol)) + 2);
        int log = maxLog;
        if (maxBitsSrc < log) log = maxBitsSrc;
        if (minBits > log) log = minBits;
        return Math.max(5, Math.min(log, maxLog));
    }

    /**
     * Normalizes a histogram of {@code total} symbols to counts that add up to {@code 1 << log}, every present symbol
     * getting at least 1. Rounds first, then moves the remainder one unit at a time where it costs the fewest bits.
     * The table must have room for every present symbol.
     */
    static void normalize(int[] histogram, int maxSymbol, int total, int log, short[] out) {
        int size = 1 << log;
        int sum = 0;
        for (int s = 0; s <= maxSymbol; s++) {
            int h = histogram[s];
            if (h == 0) {
                out[s] = 0;
                continue;
            }
            int n = (int) ((((long) h << log) + (total >>> 1)) / total);
            if (n < 1) n = 1;
            out[s] = (short) n;
            sum += n;
        }
        while (sum < size) {
            // Give a unit to the symbol it saves the most bits for: h * (log2(n + 1) - log2(n)).
            int best = -1;
            long bestGain = -1;
            for (int s = 0; s <= maxSymbol; s++) {
                int n = out[s];
                if (n == 0) continue;
                long gain = (long) histogram[s] * (LOG2_256[n + 1] - LOG2_256[n]);
                if (gain > bestGain) {
                    bestGain = gain;
                    best = s;
                }
            }
            int room = size - sum;
            // The largest symbols barely change their cost per unit: hand them the bulk at once.
            int step = Math.max(1, room / 4);
            if (out[best] + step > size) step = 1;
            out[best] += (short) step;
            sum += step;
        }
        while (sum > size) {
            // Take a unit from the symbol it costs the fewest bits: h * (log2(n) - log2(n - 1)).
            int best = -1;
            long bestLoss = Long.MAX_VALUE;
            for (int s = 0; s <= maxSymbol; s++) {
                int n = out[s];
                if (n <= 1) continue;
                long loss = (long) histogram[s] * (LOG2_256[n] - LOG2_256[n - 1]);
                if (loss < bestLoss) {
                    bestLoss = loss;
                    best = s;
                }
            }
            out[best]--;
            sum--;
        }
    }

    /** The cost, in 1/256 bits, of a histogram against normalized counts at {@code log}. */
    static long cost(int[] histogram, int maxSymbol, short[] norm, int log) {
        long bits = 0;
        int whole = log << 8;
        for (int s = 0; s <= maxSymbol; s++) {
            int h = histogram[s];
            if (h != 0) bits += (long) h * (whole - LOG2_256[norm[s]]);
        }
        return bits;
    }

    /**
     * Writes the table description of normalized counts for symbols {@code 0..maxSymbol} (the last one non-zero) at
     * {@code out[pos]} (zstd's {@code FSE_writeNCount}); returns its size. {@code out} needs 8 spare bytes.
     */
    static int writeDescription(short[] norm, int maxSymbol, int log, byte[] out, int pos) {
        int start = pos;
        int size = 1 << log;
        int remaining = size + 1;
        int threshold = size;
        int nbBits = log + 1;
        long bits = log - 5;
        int count = 4;
        int symbol = 0;
        boolean previousZero = false;
        while (symbol <= maxSymbol && remaining > 1) {
            if (previousZero) {
                int first = symbol;
                while (symbol <= maxSymbol && norm[symbol] == 0) symbol++;
                while (symbol >= first + 24) {
                    first += 24;
                    bits |= 0xFFFFL << count;
                    LittleEndian.putShort(out, pos, (int) bits);
                    pos += 2;
                    bits >>>= 16;
                }
                while (symbol >= first + 3) {
                    first += 3;
                    bits |= 3L << count;
                    count += 2;
                }
                bits |= (long) (symbol - first) << count;
                count += 2;
                if (count > 16) {
                    LittleEndian.putShort(out, pos, (int) bits);
                    pos += 2;
                    bits >>>= 16;
                    count -= 16;
                }
            }
            int c = norm[symbol++];
            int max = (2 * threshold - 1) - remaining;
            remaining -= c < 0 ? -c : c;
            c++;
            if (c >= threshold) c += max;
            bits |= (long) c << count;
            count += nbBits;
            if (c < max) count--;
            previousZero = c == 1;
            while (remaining < threshold) {
                nbBits--;
                threshold >>= 1;
            }
            if (count > 16) {
                LittleEndian.putShort(out, pos, (int) bits);
                pos += 2;
                bits >>>= 16;
                count -= 16;
            }
        }
        LittleEndian.putShort(out, pos, (int) bits);
        pos += (count + 7) >>> 3;
        return pos - start;
    }
}
