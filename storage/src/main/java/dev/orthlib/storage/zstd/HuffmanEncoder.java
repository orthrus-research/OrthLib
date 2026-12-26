// Parts of this file are ported from Zstandard 1.6.0 (lib/compress/huf_compress.c),
// Copyright (c) Meta Platforms, Inc. and affiliates, under its BSD licence: see NOTICE.

package dev.orthlib.storage.zstd;

import java.util.Arrays;

/**
 * Huffman coding of literals on the encoding side (RFC 8878, sections 4.2 and 3.1.1.3.1): code lengths limited to 11
 * bits, the tree description, and the literal streams. Codes are canonical in the order the decoder builds its table:
 * longest codes first, and by symbol within a length.
 */
final class HuffmanEncoder {
    private static final int WEIGHTS_MAX_LOG = 6;

    private HuffmanEncoder() {
    }

    /** A code: the length and value of each byte's code, 0 length for a byte it cannot code. */
    static final class Table {
        final byte[] lengths = new byte[256];
        final int[] codes = new int[256];
        int maxBits;
        /** The highest symbol with a code. */
        int lastSymbol;
        private final int[] rankCount = new int[Huffman.MAX_BITS + 2];
        private final int[] start = new int[Huffman.MAX_BITS + 2];

        /** Sets the codes from the lengths (all at most {@code maxBits}, forming a complete code). */
        void assignCodes() {
            int[] rankCount = this.rankCount;
            Arrays.fill(rankCount, 0);
            lastSymbol = 0;
            for (int s = 0; s < 256; s++) {
                int l = lengths[s];
                if (l > 0) {
                    rankCount[maxBits + 1 - l]++;
                    lastSymbol = s;
                }
            }
            int[] start = this.start;
            int next = 0;
            for (int w = 1; w <= maxBits; w++) {
                start[w] = next;
                next += rankCount[w] << (w - 1);
            }
            for (int s = 0; s <= lastSymbol; s++) {
                int l = lengths[s];
                if (l == 0) continue;
                int w = maxBits + 1 - l;
                codes[s] = start[w] >>> (w - 1);
                start[w] += 1 << (w - 1);
            }
        }

        /** Sets the code from a dictionary's weights; false when they code nothing. */
        boolean fromWeights(byte[] weights) {
            int total = 0;
            for (int s = 0; s < 256; s++) if (weights[s] > 0) total += 1 << (weights[s] - 1);
            if (total == 0) return false;
            maxBits = 31 - Integer.numberOfLeadingZeros(total);
            for (int s = 0; s < 256; s++) lengths[s] = (byte) (weights[s] > 0 ? maxBits + 1 - weights[s] : 0);
            assignCodes();
            return true;
        }

        /** The bits the histogram's symbols take with this code, or -1 when one of them has no code. */
        long bits(int[] histogram, int maxSymbol) {
            long bits = 0;
            for (int s = 0; s <= maxSymbol; s++) {
                int h = histogram[s];
                if (h == 0) continue;
                int l = lengths[s];
                if (l == 0) return -1;
                bits += (long) h * l;
            }
            return bits;
        }

        /** The size of one stream of {@code lits[from, to)}, its marker included. */
        int streamSize(byte[] lits, int from, int to) {
            long bits = 0;
            for (int i = from; i < to; i++) bits += lengths[lits[i] & 0xFF];
            return (int) ((bits + 8) >>> 3);
        }
    }

    /** Workspace for building a code; one per encoder. */
    static final class Scratch {
        final long[] nodes = new long[256];
        final int[] weight = new int[512];
        final int[] parent = new int[512];
        final int[] depth = new int[512];
        final int[] fseHistogram = new int[Huffman.MAX_BITS + 1];
        final short[] fseNorm = new short[256];
        final FseEncoder.Table fseTable = new FseEncoder.Table(WEIGHTS_MAX_LOG);
        final int[] fseSymbols = new int[1 << WEIGHTS_MAX_LOG];
        final int[] fseScratch = new int[256];
        final byte[] weights = new byte[256];
        final ForwardBits bits = new ForwardBits();
    }

    /**
     * Sorts {@code a[0, n)} in place, by heap sort. Arrays.sort's dual-pivot partition makes an int[2] a partition
     * (over 65 keys), which only C2 removes; this allocates nothing. The keys are distinct (each holds its symbol), so
     * the order, and the code, are those of any sort.
     */
    private static void sort(long[] a, int n) {
        for (int i = n / 2 - 1; i >= 0; i--) siftDown(a, i, n);
        for (int end = n - 1; end > 0; end--) {
            long t = a[0];
            a[0] = a[end];
            a[end] = t;
            siftDown(a, 0, end);
        }
    }

    private static void siftDown(long[] a, int i, int n) {
        long v = a[i];
        while (true) {
            int c = 2 * i + 1;
            if (c >= n) break;
            if (c + 1 < n && a[c + 1] > a[c]) c++;
            if (a[c] <= v) break;
            a[i] = a[c];
            i = c;
        }
        a[i] = v;
    }

    /**
     * Builds a code of at most {@code maxBits} bits for the histogram, which must have at least two present symbols.
     */
    static void build(int[] histogram, int maxSymbol, int maxBits, Table out, Scratch scratch) {
        long[] nodes = scratch.nodes;
        int n = 0;
        for (int s = 0; s <= maxSymbol; s++) {
            if (histogram[s] != 0) nodes[n++] = (long) histogram[s] << 8 | s;
        }
        sort(nodes, n);
        // Two queues: the sorted leaves, and the internal nodes in the order they are made (weights never decrease).
        int[] weight = scratch.weight;
        int[] parent = scratch.parent;
        for (int i = 0; i < n; i++) weight[i] = (int) (nodes[i] >>> 8);
        int leaf = 0;
        int inner = n;
        int made = n;
        for (int k = 0; k < n - 1; k++) {
            int a = (leaf < n && (inner >= made || weight[leaf] <= weight[inner])) ? leaf++ : inner++;
            int b = (leaf < n && (inner >= made || weight[leaf] <= weight[inner])) ? leaf++ : inner++;
            weight[made] = weight[a] + weight[b];
            parent[a] = made;
            parent[b] = made;
            made++;
        }
        int[] depth = scratch.depth;
        int root = made - 1;
        depth[root] = 0;
        for (int i = root - 1; i >= 0; i--) depth[i] = depth[parent[i]] + 1;
        Arrays.fill(out.lengths, (byte) 0);
        int longest = 0;
        for (int i = 0; i < n; i++) longest = Math.max(longest, depth[i]);
        if (longest > maxBits) {
            // Clamp, then lengthen the shortest codes that can take it (the rarest first) until the code fits
            // (Kraft sum at most 2^maxBits), then shorten the longest codes (the most frequent first) until it is
            // complete again.
            long kraft = 0;
            for (int i = 0; i < n; i++) {
                if (depth[i] > maxBits) depth[i] = maxBits;
                kraft += 1L << (maxBits - depth[i]);
            }
            long full = 1L << maxBits;
            while (kraft > full) {
                int pick = -1;
                for (int i = 0; i < n; i++) {
                    if (depth[i] < maxBits && (pick < 0 || depth[i] > depth[pick])) pick = i;
                }
                kraft -= 1L << (maxBits - depth[pick] - 1);
                depth[pick]++;
            }
            while (kraft < full) {
                int pick = -1;
                for (int i = n - 1; i >= 0; i--) {
                    if ((1L << (maxBits - depth[i])) <= full - kraft && (pick < 0 || depth[i] > depth[pick])) pick = i;
                }
                kraft += 1L << (maxBits - depth[pick]);
                depth[pick]--;
            }
            longest = 0;
            for (int i = 0; i < n; i++) longest = Math.max(longest, depth[i]);
        }
        for (int i = 0; i < n; i++) out.lengths[(int) (nodes[i] & 0xFF)] = (byte) depth[i];
        out.maxBits = longest;
        out.assignCodes();
    }

    /**
     * Writes the tree description of a code at {@code out[pos]}, FSE-compressed when that is smaller, and returns its
     * size, or -1 when the code cannot be described (more than 128 weights that FSE cannot compress either).
     * {@code out} needs 8 spare bytes.
     */
    static int writeDescription(Table table, byte[] out, int pos, Scratch scratch) {
        int count = table.lastSymbol;
        byte[] weights = scratch.weights;
        int[] hist = scratch.fseHistogram;
        Arrays.fill(hist, 0);
        int maxWeight = 0;
        for (int s = 0; s < count; s++) {
            int l = table.lengths[s];
            int w = l == 0 ? 0 : table.maxBits + 1 - l;
            weights[s] = (byte) w;
            hist[w]++;
            maxWeight = Math.max(maxWeight, w);
        }
        int direct = count <= 128 ? 1 + (count + 1) / 2 : -1;
        int compressed = -1;
        if (count > 2 && hist[maxWeightBucket(hist, maxWeight)] != count) {
            compressed = compressWeights(weights, count, hist, maxWeight, out, pos + 1, scratch);
            if (compressed >= 128 || compressed <= 1) compressed = -1;
        }
        if (compressed > 0 && (direct < 0 || compressed + 1 < direct)) {
            out[pos] = (byte) compressed;
            return 1 + compressed;
        }
        if (direct < 0) return -1;
        out[pos] = (byte) (127 + count);
        for (int i = 0; i < count; i += 2) {
            int hi = weights[i];
            int lo = i + 1 < count ? weights[i + 1] : 0;
            out[pos + 1 + i / 2] = (byte) (hi << 4 | lo);
        }
        return direct;
    }

    /** The bucket of the most frequent weight. */
    private static int maxWeightBucket(int[] hist, int maxWeight) {
        int best = 0;
        for (int w = 1; w <= maxWeight; w++) if (hist[w] > hist[best]) best = w;
        return best;
    }

    /** FSE-compresses the weights at {@code out[pos]}, two interleaved states as zstd does; returns the size. */
    private static int compressWeights(byte[] weights, int count, int[] hist, int maxWeight, byte[] out, int pos,
            Scratch scratch) {
        int log = FseEncoder.optimalLog(WEIGHTS_MAX_LOG, count, maxWeight);
        short[] norm = scratch.fseNorm;
        FseEncoder.normalize(hist, maxWeight, count, log, norm);
        int header = FseEncoder.writeDescription(norm, maxWeight, log, out, pos);
        FseEncoder.Table t = scratch.fseTable;
        t.build(norm, maxWeight, log, scratch.fseSymbols, scratch.fseScratch);
        ForwardBits bits = scratch.bits;
        bits.init(out, pos + header);
        int i = count - 1;
        int s1;
        int s2;
        // Weight i goes through state 1 when i is even, state 2 when it is odd; the two highest start the states.
        if ((i & 1) == 0) {
            s1 = t.initState(weights[i--]);
            s2 = t.initState(weights[i--]);
        } else {
            s2 = t.initState(weights[i--]);
            s1 = t.initState(weights[i--]);
        }
        int[] dnb = t.deltaNbBits;
        int[] dfs = t.deltaFindState;
        int[] states = t.states;
        for (; i >= 0; i--) {
            int w = weights[i];
            if ((i & 1) == 0) {
                int nb = (s1 + dnb[w]) >>> 16;
                bits.add(s1, nb);
                s1 = states[(s1 >>> nb) + dfs[w]];
            } else {
                int nb = (s2 + dnb[w]) >>> 16;
                bits.add(s2, nb);
                s2 = states[(s2 >>> nb) + dfs[w]];
            }
            bits.flush();
        }
        bits.add(s2, log);
        bits.add(s1, log);
        int end = bits.close();
        return end - pos;
    }

    /** Writes {@code lits[from, to)} as one stream at {@code out[pos]}; returns the stream's end. */
    static int writeStream(Table table, byte[] lits, int from, int to, byte[] out, int pos, ForwardBits bits) {
        bits.init(out, pos);
        byte[] lengths = table.lengths;
        int[] codes = table.codes;
        int i = to;
        // At most 11 bits a literal: four of them fit with the 7 bits a flush leaves.
        while (i - from >= 4) {
            int a = lits[--i] & 0xFF;
            bits.addFast(codes[a], lengths[a]);
            int b = lits[--i] & 0xFF;
            bits.addFast(codes[b], lengths[b]);
            int c = lits[--i] & 0xFF;
            bits.addFast(codes[c], lengths[c]);
            int d = lits[--i] & 0xFF;
            bits.addFast(codes[d], lengths[d]);
            bits.flush();
        }
        while (i > from) {
            int a = lits[--i] & 0xFF;
            bits.addFast(codes[a], lengths[a]);
        }
        return bits.close();
    }
}
