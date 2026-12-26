// Parts of this file are ported from Zstandard 1.6.0 (lib/compress/zstd_compress_sequences.c),
// Copyright (c) Meta Platforms, Inc. and affiliates, under its BSD licence: see NOTICE.

package dev.orthlib.storage.zstd;

import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The entropy stage: turns a block's {@link SequenceStore} into a compressed block body (RFC 8878, sections 3.1.1.3.1
 * and 3.1.1.3.2), whatever match finder filled it. Literals are written raw, as one repeated byte (RLE), or
 * Huffman-coded with a new code or the previous block's, whichever is smallest; one stream up to 1023 literals and
 * four beyond. Each sequence field is coded with RLE when one code is used, else with the predefined table, the
 * previous block's or a new one, priced from its histogram (a new one with its description).
 *
 * <p>The tables the decoder holds are the dictionary's at the start of a frame. A block's choices become the decoder's
 * only when {@link #commit} is called, as the block is kept compressed: a block stored raw leaves them as they were.
 * Two work tables of each kind keep a new table from overwriting the previous block's while it may still be repeated.
 */
final class BlockEntropyEncoder {
    // Sequence codes (RFC 8878, section 3.1.1.3.2.1.1).
    private static final int[] LL_BASE = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 18, 20, 22, 24,
        28, 32, 40, 48, 64, 128, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536};
    private static final int[] LL_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 6,
        7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    private static final int[] ML_BASE = {3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23,
        24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 37, 39, 41, 43, 47, 51, 59, 67, 83, 99, 131, 259, 515, 1027,
        2051, 4099, 8195, 16387, 32771, 65539};
    private static final int[] ML_BITS = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 4, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16};
    private static final byte[] LL_CODE = new byte[64];
    private static final byte[] ML_CODE = new byte[128];
    private static final int LL_MAX = 35;
    private static final int ML_MAX = 52;
    private static final int OF_MAX = 31;

    // The predefined tables (RFC 8878, section 3.1.1.3.2.2).
    private static final short[] LL_DEFAULT = {4, 3, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2,
        2, 3, 2, 1, 1, 1, 1, 1, -1, -1, -1, -1};
    private static final short[] ML_DEFAULT = {1, 4, 3, 2, 2, 2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, -1, -1, -1, -1, -1, -1, -1};
    private static final short[] OF_DEFAULT = {1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        -1, -1, -1, -1, -1};
    private static final FseEncoder.Table LL_PREDEFINED = predefined(LL_DEFAULT, 6);
    private static final FseEncoder.Table ML_PREDEFINED = predefined(ML_DEFAULT, 6);
    private static final FseEncoder.Table OF_PREDEFINED = predefined(OF_DEFAULT, 5);

    // Table modes in the sequences section's modes byte.
    static final int PREDEFINED = 0;
    static final int RLE = 1;
    static final int COMPRESSED = 2;
    static final int REPEAT = 3;

    static {
        for (int ll = 0; ll < 64; ll++) {
            int c = 0;
            while (c + 1 <= LL_MAX && LL_BASE[c + 1] <= ll) c++;
            LL_CODE[ll] = (byte) c;
        }
        for (int m = 0; m < 128; m++) {
            int c = 0;
            while (c + 1 <= ML_MAX && ML_BASE[c + 1] - 3 <= m) c++;
            ML_CODE[m] = (byte) c;
        }
    }

    private static FseEncoder.Table predefined(short[] counts, int log) {
        FseEncoder.Table t = new FseEncoder.Table(9);
        t.build(counts, counts.length - 1, log, new int[1 << 9], new int[256]);
        return t;
    }

    private final byte[] llCodes;
    private final byte[] mlCodes;
    private final byte[] ofCodes;
    private final int[] llHistogram = new int[LL_MAX + 1];
    private final int[] mlHistogram = new int[ML_MAX + 1];
    private final int[] ofHistogram = new int[OF_MAX + 1];
    private final int[] literalHistogram = new int[256];

    // The tables the decoder holds.
    private HuffmanEncoder.@Nullable Table huffman;
    private FseEncoder.@Nullable Table llTable;
    private FseEncoder.@Nullable Table ofTable;
    private FseEncoder.@Nullable Table mlTable;
    // The tables the last block chose, the decoder's once committed.
    private HuffmanEncoder.@Nullable Table chosenHuffman;
    private FseEncoder.@Nullable Table chosenLl;
    private FseEncoder.@Nullable Table chosenOf;
    private FseEncoder.@Nullable Table chosenMl;

    private final HuffmanEncoder.Table[] huffmanWork = {new HuffmanEncoder.Table(), new HuffmanEncoder.Table()};
    private final FseEncoder.Table[] llWork = {new FseEncoder.Table(9), new FseEncoder.Table(9)};
    private final FseEncoder.Table[] ofWork = {new FseEncoder.Table(9), new FseEncoder.Table(9)};
    private final FseEncoder.Table[] mlWork = {new FseEncoder.Table(9), new FseEncoder.Table(9)};
    private final FseEncoder.Table[] rleTables = {new FseEncoder.Table(9), new FseEncoder.Table(9),
        new FseEncoder.Table(9)};
    private final HuffmanEncoder.Scratch huffmanScratch = new HuffmanEncoder.Scratch();
    private final short[] norm = new short[256];
    private final int[] fseSymbols = new int[1 << 9];
    private final int[] fseScratch = new int[256];
    private final byte[][] descriptions = {new byte[128], new byte[128], new byte[128]};
    private final int[] descriptionSizes = new int[3];
    private final byte[] treeDescription = new byte[512];
    private final ForwardBits bits = new ForwardBits();

    /** The table {@link #chooseTable} chose. */
    private FseEncoder.Table chosen = LL_PREDEFINED;

    /** An entropy stage for stores of up to {@code maxSequences} sequences. */
    BlockEntropyEncoder(int maxSequences) {
        llCodes = new byte[maxSequences];
        mlCodes = new byte[maxSequences];
        ofCodes = new byte[maxSequences];
    }

    /** Starts a frame: the decoder holds the dictionary's tables, or none. */
    void startFrame(@Nullable EncoderDictionary d) {
        if (d == null) {
            huffman = null;
            llTable = null;
            ofTable = null;
            mlTable = null;
        } else {
            huffman = d.huffman;
            llTable = d.literals;
            ofTable = d.offsets;
            mlTable = d.matches;
        }
    }

    /**
     * Writes the store's block body at {@code out[0]} and returns its size, or -1 when it would not be smaller than
     * {@code limit} bytes. The tables it chose are kept for {@link #commit}.
     */
    int compress(SequenceStore store, byte[] out, int limit) {
        chosenHuffman = huffman;
        chosenLl = llTable;
        chosenOf = ofTable;
        chosenMl = mlTable;
        int pos = literalsSection(store, out, 0);
        if (pos < 0 || pos >= limit) return -1;
        return sequencesSection(store, out, pos, limit);
    }

    /** Makes the last compressed block's tables the decoder's: the block was kept compressed. */
    void commit() {
        huffman = chosenHuffman;
        llTable = chosenLl;
        ofTable = chosenOf;
        mlTable = chosenMl;
    }

    // ---------------------------------------------------------------- literals

    private static int rawHeaderSize(int size) {
        return size < 32 ? 1 : size < 4096 ? 2 : 3;
    }

    private static int writeRawHeader(byte[] out, int pos, int type, int size) {
        if (size < 32) {
            out[pos] = (byte) (type | size << 3);
            return pos + 1;
        }
        if (size < 4096) {
            LittleEndian.putShort(out, pos, type | 1 << 2 | size << 4);
            return pos + 2;
        }
        int v = type | 3 << 2 | size << 4;
        out[pos] = (byte) v;
        out[pos + 1] = (byte) (v >>> 8);
        out[pos + 2] = (byte) (v >>> 16);
        return pos + 3;
    }

    /** The header size of compressed literals, or -1 when the sizes do not fit the format. */
    private static int compressedHeaderSize(int size, int compressed, boolean single) {
        if (single) return size <= 1023 && compressed <= 1023 ? 3 : -1;
        int m = Math.max(size, compressed);
        return m <= 1023 ? 3 : m <= 16383 ? 4 : m <= 262143 ? 5 : -1;
    }

    /** The size of the literal streams with a code, the four-stream jump table included. */
    private static int streamsSize(HuffmanEncoder.Table t, byte[] lits, int size, boolean single) {
        if (single) return t.streamSize(lits, 0, size);
        int segment = (size + 3) / 4;
        return 6 + t.streamSize(lits, 0, segment) + t.streamSize(lits, segment, 2 * segment)
            + t.streamSize(lits, 2 * segment, 3 * segment) + t.streamSize(lits, 3 * segment, size);
    }

    private int literalsSection(SequenceStore store, byte[] out, int pos) {
        int size = store.literalCount;
        byte[] lits = store.literals;
        if (size == 0) {
            out[pos] = 0;
            return pos + 1;
        }
        int[] hist = literalHistogram;
        Arrays.fill(hist, 0);
        for (int i = 0; i < size; i++) hist[lits[i] & 0xFF]++;
        int maxSymbol = 255;
        while (hist[maxSymbol] == 0) maxSymbol--;
        int distinct = 0;
        for (int s = 0; s <= maxSymbol; s++) if (hist[s] != 0) distinct++;
        int rawSize = rawHeaderSize(size) + size;
        if (distinct == 1) {
            if (rawHeaderSize(size) + 1 < rawSize) {
                pos = writeRawHeader(out, pos, 1, size);
                out[pos] = lits[0];
                return pos + 1;
            }
            pos = writeRawHeader(out, pos, 0, size);
            System.arraycopy(lits, 0, out, pos, size);
            return pos + size;
        }
        boolean single = size <= 1023;
        int best = rawSize;
        int mode = 0;
        int bestStreams = 0;
        boolean bestSingle = single;
        // The previous block's code (the dictionary's for the first block), if it codes every literal.
        HuffmanEncoder.Table previous = huffman;
        if (previous != null && previous.bits(hist, maxSymbol) >= 0) {
            boolean s = single;
            int streams = streamsSize(previous, lits, size, s);
            int header = compressedHeaderSize(size, streams, s);
            if (header < 0 && s && size >= 6) {
                s = false;
                streams = streamsSize(previous, lits, size, s);
                header = compressedHeaderSize(size, streams, s);
            }
            if (header > 0 && header + streams < best) {
                best = header + streams;
                mode = 3;
                bestStreams = streams;
                bestSingle = s;
            }
        }
        // A new code, if its description and streams beat that.
        HuffmanEncoder.Table fresh = huffmanWork[huffmanWork[0] == previous ? 1 : 0];
        HuffmanEncoder.build(hist, maxSymbol, Huffman.MAX_BITS, fresh, huffmanScratch);
        int tree = HuffmanEncoder.writeDescription(fresh, treeDescription, 0, huffmanScratch);
        if (tree > 0) {
            boolean s = single;
            int streams = streamsSize(fresh, lits, size, s);
            int header = compressedHeaderSize(size, tree + streams, s);
            if (header < 0 && s && size >= 6) {
                s = false;
                streams = streamsSize(fresh, lits, size, s);
                header = compressedHeaderSize(size, tree + streams, s);
            }
            if (header > 0 && header + tree + streams < best) {
                best = header + tree + streams;
                mode = 2;
                bestStreams = streams;
                bestSingle = s;
            }
        }
        if (mode == 0) {
            pos = writeRawHeader(out, pos, 0, size);
            System.arraycopy(lits, 0, out, pos, size);
            return pos + size;
        }
        HuffmanEncoder.Table t = mode == 2 ? fresh : Objects.requireNonNull(previous);
        int compressed = bestStreams + (mode == 2 ? tree : 0);
        int header = compressedHeaderSize(size, compressed, bestSingle);
        int format = bestSingle ? 0 : header == 3 ? 1 : header == 4 ? 2 : 3;
        int fieldBits = header == 3 ? 10 : header == 4 ? 14 : 18;
        long h = mode | (long) format << 2 | (long) size << 4 | (long) compressed << (4 + fieldBits);
        for (int k = 0; k < header; k++) out[pos + k] = (byte) (h >>> (8 * k));
        pos += header;
        if (mode == 2) {
            System.arraycopy(treeDescription, 0, out, pos, tree);
            pos += tree;
            chosenHuffman = fresh;
        }
        if (bestSingle) {
            pos = HuffmanEncoder.writeStream(t, lits, 0, size, out, pos, bits);
        } else {
            int segment = (size + 3) / 4;
            int jump = pos;
            pos += 6;
            int p1 = HuffmanEncoder.writeStream(t, lits, 0, segment, out, pos, bits);
            int p2 = HuffmanEncoder.writeStream(t, lits, segment, 2 * segment, out, p1, bits);
            int p3 = HuffmanEncoder.writeStream(t, lits, 2 * segment, 3 * segment, out, p2, bits);
            int p4 = HuffmanEncoder.writeStream(t, lits, 3 * segment, size, out, p3, bits);
            LittleEndian.putShort(out, jump, p1 - pos);
            LittleEndian.putShort(out, jump + 2, p2 - p1);
            LittleEndian.putShort(out, jump + 4, p3 - p2);
            pos = p4;
        }
        return pos;
    }

    // ---------------------------------------------------------------- sequences

    private static int highbit(int v) {
        return 31 - Integer.numberOfLeadingZeros(v);
    }

    static int llCode(int ll) {
        return ll < 64 ? LL_CODE[ll] : highbit(ll) + 19;
    }

    static int mlCode(int mlBase) {
        return mlBase < 128 ? ML_CODE[mlBase] : highbit(mlBase) + 36;
    }

    private int sequencesSection(SequenceStore store, byte[] out, int pos, int limit) {
        int count = store.count;
        if (count < 128) {
            out[pos++] = (byte) count;
        } else if (count < 0x7F00) {
            out[pos++] = (byte) ((count >>> 8) + 0x80);
            out[pos++] = (byte) count;
        } else {
            out[pos++] = (byte) 0xFF;
            LittleEndian.putShort(out, pos, count - 0x7F00);
            pos += 2;
        }
        if (count == 0) return pos;
        int[] seqLiterals = store.literalLengths;
        int[] seqMatches = store.matchLengths;
        int[] seqOffsets = store.offsetValues;
        int[] llh = llHistogram;
        int[] mlh = mlHistogram;
        int[] ofh = ofHistogram;
        Arrays.fill(llh, 0);
        Arrays.fill(mlh, 0);
        Arrays.fill(ofh, 0);
        for (int i = 0; i < count; i++) {
            int lc = llCode(seqLiterals[i]);
            int mc = mlCode(seqMatches[i] - 3);
            int oc = highbit(seqOffsets[i]);
            llCodes[i] = (byte) lc;
            mlCodes[i] = (byte) mc;
            ofCodes[i] = (byte) oc;
            llh[lc]++;
            mlh[mc]++;
            ofh[oc]++;
        }
        int llMode = chooseTable(0, llh, LL_MAX, count, llTable, LL_PREDEFINED, 9, llWork);
        FseEncoder.Table ll = chosen;
        int ofMode = chooseTable(1, ofh, OF_MAX, count, ofTable, OF_PREDEFINED, 8, ofWork);
        FseEncoder.Table of = chosen;
        int mlMode = chooseTable(2, mlh, ML_MAX, count, mlTable, ML_PREDEFINED, 9, mlWork);
        FseEncoder.Table ml = chosen;
        out[pos++] = (byte) (llMode << 6 | ofMode << 4 | mlMode << 2);
        pos = writeTable(llMode, 0, llCodes[0], out, pos);
        pos = writeTable(ofMode, 1, ofCodes[0], out, pos);
        pos = writeTable(mlMode, 2, mlCodes[0], out, pos);
        if (pos >= limit) return -1;
        // An RLE table is not offered to the next block for repeating: that would save at most its one byte.
        chosenLl = llMode == RLE ? null : ll;
        chosenOf = ofMode == RLE ? null : of;
        chosenMl = mlMode == RLE ? null : ml;

        ForwardBits b = bits;
        b.init(out, pos);
        int last = count - 1;
        int llState = ll.initState(llCodes[last]);
        int ofState = of.initState(ofCodes[last]);
        int mlState = ml.initState(mlCodes[last]);
        int c = llCodes[last];
        b.add(seqLiterals[last] - LL_BASE[c], LL_BITS[c]);
        c = mlCodes[last];
        b.add(seqMatches[last] - ML_BASE[c], ML_BITS[c]);
        b.flush();
        c = ofCodes[last];
        b.add(seqOffsets[last] - (1 << c), c);
        b.flush();
        int[] llD = ll.deltaNbBits;
        int[] llF = ll.deltaFindState;
        int[] llS = ll.states;
        int[] ofD = of.deltaNbBits;
        int[] ofF = of.deltaFindState;
        int[] ofS = of.states;
        int[] mlD = ml.deltaNbBits;
        int[] mlF = ml.deltaFindState;
        int[] mlS = ml.states;
        int stop = limit - 16;
        for (int i = last - 1; i >= 0; i--) {
            int lc = llCodes[i];
            int mc = mlCodes[i];
            int oc = ofCodes[i];
            int nb = (ofState + ofD[oc]) >>> 16;
            b.add(ofState, nb);
            ofState = ofS[(ofState >>> nb) + ofF[oc]];
            nb = (mlState + mlD[mc]) >>> 16;
            b.add(mlState, nb);
            mlState = mlS[(mlState >>> nb) + mlF[mc]];
            nb = (llState + llD[lc]) >>> 16;
            b.add(llState, nb);
            llState = llS[(llState >>> nb) + llF[lc]];
            b.addFast(seqLiterals[i] - LL_BASE[lc], LL_BITS[lc]);
            b.flush();
            b.addFast(seqMatches[i] - ML_BASE[mc], ML_BITS[mc]);
            b.addFast(seqOffsets[i] - (1 << oc), oc);
            b.flush();
            if (b.position() > stop) return -1;
        }
        b.add(mlState, ml.log);
        b.add(ofState, of.log);
        b.add(llState, ll.log);
        int e = b.close();
        return e >= limit ? -1 : e;
    }

    /**
     * Chooses the cheapest coding of one sequence field: RLE when one code is used, else the predefined table, the
     * previous one or a new one, priced from the histogram, the new one with its description. Leaves the table in
     * {@link #chosen}, and a new table's description in {@link #descriptions}; returns the mode.
     */
    private int chooseTable(int field, int[] hist, int maxSymbol, int count, FseEncoder.@Nullable Table previous,
            FseEncoder.Table predefined, int maxLog, FseEncoder.Table[] work) {
        while (maxSymbol > 0 && hist[maxSymbol] == 0) maxSymbol--;
        int distinct = 0;
        for (int s = 0; s <= maxSymbol; s++) if (hist[s] != 0) distinct++;
        if (distinct == 1) {
            FseEncoder.Table r = rleTables[field];
            short[] n = norm;
            Arrays.fill(n, 0, maxSymbol + 1, (short) 0);
            n[maxSymbol] = 1;
            r.build(n, maxSymbol, 0, fseSymbols, fseScratch);
            chosen = r;
            return RLE;
        }
        long bestCost = predefined.cost(hist, maxSymbol);
        int mode = PREDEFINED;
        chosen = predefined;
        if (previous != null) {
            long c = previous.cost(hist, maxSymbol);
            if (c >= 0 && (bestCost < 0 || c < bestCost)) {
                bestCost = c;
                mode = REPEAT;
                chosen = previous;
            }
        }
        int log = FseEncoder.optimalLog(maxLog, count, maxSymbol);
        short[] n = norm;
        FseEncoder.normalize(hist, maxSymbol, count, log, n);
        int size = FseEncoder.writeDescription(n, maxSymbol, log, descriptions[field], 0);
        long c = ((long) size << 11) + FseEncoder.cost(hist, maxSymbol, n, log);
        if (bestCost < 0 || c < bestCost) {
            FseEncoder.Table t = work[work[0] == previous ? 1 : 0];
            t.build(n, maxSymbol, log, fseSymbols, fseScratch);
            descriptionSizes[field] = size;
            chosen = t;
            mode = COMPRESSED;
        }
        return mode;
    }

    private int writeTable(int mode, int field, int firstCode, byte[] out, int pos) {
        if (mode == RLE) {
            out[pos] = (byte) firstCode;
            return pos + 1;
        }
        if (mode == COMPRESSED) {
            int size = descriptionSizes[field];
            System.arraycopy(descriptions[field], 0, out, pos, size);
            return pos + size;
        }
        return pos;
    }
}
