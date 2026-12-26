package dev.orthlib.storage.zstd;

/**
 * Huffman tree descriptions and literal streams (RFC 8878, sections 3.1.1.3.1 and 4.2).
 *
 * <p>A decoding table has {@code 1 << maxBits} entries, indexed by the next {@code maxBits} bits of a stream. An entry
 * is the symbol in bits 0-7 and its code length in bits 8-15.
 */
final class Huffman {
    /** The longest code RFC 8878 allows. */
    static final int MAX_BITS = 11;
    /** The table size every Huffman table array has. */
    static final int TABLE_SIZE = 1 << MAX_BITS;
    private static final int WEIGHTS_MAX_LOG = 6;

    private Huffman() {
    }

    /** Scratch space for reading a tree description; one per decoder. */
    static final class Scratch {
        final byte[] weights = new byte[256];
        final int[] rankCount = new int[MAX_BITS + 2];
        final int[] rankStart = new int[MAX_BITS + 2];
        final Fse.Description description = new Fse.Description();
        final int[] fseCells = new int[1 << WEIGHTS_MAX_LOG];
        final int[] symbolNext = new int[256];
        final BackwardBits bits = new BackwardBits();
    }

    /**
     * Reads a tree description at {@code a[pos, end)} into {@code table}. Returns the description's size in bytes in
     * the low 16 bits and the table's {@code maxBits} in the next 8.
     */
    static int readTable(byte[] a, int pos, int end, int[] table, Scratch scratch) throws ZstdException {
        if (pos >= end) throw ZstdException.truncated("Huffman tree description is empty");
        byte[] weights = scratch.weights;
        int header = a[pos] & 0xFF;
        int count;
        int size;
        if (header >= 128) {
            // Direct representation: 4 bits a weight, two weights a byte, the first in the high nibble.
            count = header - 127;
            size = 1 + (count + 1) / 2;
            if (size > end - pos) throw ZstdException.truncated("Huffman weights are truncated");
            for (int i = 0; i < count; i++) {
                int b = a[pos + 1 + i / 2] & 0xFF;
                weights[i] = (byte) ((i & 1) == 0 ? b >>> 4 : b & 15);
            }
        } else {
            size = 1 + header;
            if (size > end - pos) throw ZstdException.truncated("Huffman weights are truncated");
            count = fseWeights(a, pos + 1, pos + size, scratch);
        }
        // The last weight is implied: it completes the sum of 2^(w-1) to the next power of two.
        int[] rankCount = scratch.rankCount;
        for (int w = 0; w < rankCount.length; w++) rankCount[w] = 0;
        int total = 0;
        for (int i = 0; i < count; i++) {
            int w = weights[i] & 0xFF;
            if (w > MAX_BITS) throw ZstdException.corrupt("Huffman weight " + w + " is too large");
            rankCount[w]++;
            if (w > 0) total += 1 << (w - 1);
        }
        if (total == 0) throw ZstdException.corrupt("Huffman weights are all zero");
        int maxBits = 32 - Integer.numberOfLeadingZeros(total);
        if (maxBits > MAX_BITS) throw ZstdException.corrupt("Huffman code length " + maxBits + " is too large");
        int rest = (1 << maxBits) - total;
        if ((rest & (rest - 1)) != 0) throw ZstdException.corrupt("Huffman weights do not complete a power of two");
        int last = 32 - Integer.numberOfLeadingZeros(rest);
        weights[count] = (byte) last;
        rankCount[last]++;
        int symbols = count + 1;
        // A complete prefix code has an even number, at least two, of the longest codes.
        if (rankCount[1] < 2 || (rankCount[1] & 1) != 0) throw ZstdException.corrupt("Huffman weights are invalid");
        int[] rankStart = scratch.rankStart;
        int next = 0;
        for (int w = 1; w <= maxBits; w++) {
            rankStart[w] = next;
            next += rankCount[w] << (w - 1);
        }
        for (int s = 0; s < symbols; s++) {
            int w = weights[s] & 0xFF;
            if (w == 0) continue;
            int length = 1 << (w - 1);
            int entry = s | (maxBits + 1 - w) << 8;
            int from = rankStart[w];
            if (length <= 8) {
                for (int k = 0; k < length; k++) table[from + k] = entry;
            } else {
                java.util.Arrays.fill(table, from, from + length, entry);
            }
            rankStart[w] = from + length;
        }
        return size | maxBits << 16;
    }

    /** Decodes FSE-compressed weights from {@code a[pos, end)} into the scratch weights; returns their count. */
    private static int fseWeights(byte[] a, int pos, int end, Scratch scratch) throws ZstdException {
        Fse.Description d = scratch.description;
        Fse.readDescription(a, pos, end, 255, WEIGHTS_MAX_LOG, d);
        // libzstd decodes weights in a fixed workspace that fits the table and per-symbol counts only up to
        // symbol 11 at accuracy log 6, or up to symbol 91 at log 5, and refuses a description naming more. The
        // weights it would decode can still be valid, so this is a compatibility rule rather than a format one.
        if (d.maxSymbol > (d.accuracyLog == WEIGHTS_MAX_LOG ? 11 : 91)) {
            throw ZstdException.corrupt("Huffman weight table names too many symbols");
        }
        int[] cells = scratch.fseCells;
        Fse.build(d.counts, d.maxSymbol, d.accuracyLog, cells, scratch.symbolNext);
        BackwardBits br = scratch.bits;
        if (!br.init(a, pos + d.size, end)) throw ZstdException.corrupt("Huffman weight stream is invalid");
        int log = d.accuracyLog;
        int state1 = (int) br.read(log);
        int state2 = (int) br.read(log);
        br.reload();
        if (br.overflowed()) throw ZstdException.corrupt("Huffman weight stream is too short");
        // Two interleaved states share one stream. When an update reads past the start of the stream, the other
        // state's symbol is the last one.
        byte[] weights = scratch.weights;
        int n = 0;
        int limit = 255;
        while (true) {
            if (n > limit - 2) throw ZstdException.corrupt("too many Huffman weights");
            int c = cells[state1];
            weights[n++] = (byte) c;
            state1 = (c >>> 16) + (int) br.read((c >>> 8) & 0xFF);
            br.reload();
            if (br.overflowed()) {
                weights[n++] = (byte) cells[state2];
                break;
            }
            if (n > limit - 2) throw ZstdException.corrupt("too many Huffman weights");
            c = cells[state2];
            weights[n++] = (byte) c;
            state2 = (c >>> 16) + (int) br.read((c >>> 8) & 0xFF);
            br.reload();
            if (br.overflowed()) {
                weights[n++] = (byte) cells[state1];
                break;
            }
        }
        return n;
    }

    /** Decodes {@code count} literals from one stream at {@code a[start, end)} into {@code out[op, op + count)}. */
    static void decodeStream(int[] table, int maxBits, byte[] a, int start, int end, byte[] out, int op, int count,
            BackwardBits br) throws ZstdException {
        if (!br.init(a, start, end)) throw ZstdException.corrupt("Huffman stream is invalid");
        finish(table, maxBits, br, out, op, op + count);
    }

    /**
     * Decodes four streams at {@code a[p1, p2)}, {@code a[p2, p3)}, {@code a[p3, p4)} and {@code a[p4, end)} into
     * {@code out[0, size)}: {@code segment} literals each for the first three, the rest for the fourth. The streams
     * are decoded side by side while all four have room, so that their table lookups overlap.
     */
    static void decodeFour(int[] table, int maxBits, byte[] a, int p1, int p2, int p3, int p4, int end, byte[] out,
            int segment, int size, BackwardBits br) throws ZstdException {
        int shift = 64 - maxBits;
        if (!br.init(a, p1, p2)) throw ZstdException.corrupt("Huffman stream is invalid");
        long b1 = br.bits;
        int c1 = br.consumed;
        int q1 = br.ptr;
        if (!br.init(a, p2, p3)) throw ZstdException.corrupt("Huffman stream is invalid");
        long b2 = br.bits;
        int c2 = br.consumed;
        int q2 = br.ptr;
        if (!br.init(a, p3, p4)) throw ZstdException.corrupt("Huffman stream is invalid");
        long b3 = br.bits;
        int c3 = br.consumed;
        int q3 = br.ptr;
        if (!br.init(a, p4, end)) throw ZstdException.corrupt("Huffman stream is invalid");
        long b4 = br.bits;
        int c4 = br.consumed;
        int q4 = br.ptr;
        int o1 = 0;
        int o2 = segment;
        int o3 = 2 * segment;
        int o4 = 3 * segment;
        // The streams advance together, and the fourth has the fewest literals: when it has five left, all do.
        while (o4 + 5 <= size && q1 >= p1 + 8 && q2 >= p2 + 8 && q3 >= p3 + 8 && q4 >= p4 + 8) {
            q1 -= c1 >>> 3;
            c1 &= 7;
            b1 = LittleEndian.getLong(a, q1);
            q2 -= c2 >>> 3;
            c2 &= 7;
            b2 = LittleEndian.getLong(a, q2);
            q3 -= c3 >>> 3;
            c3 &= 7;
            b3 = LittleEndian.getLong(a, q3);
            q4 -= c4 >>> 3;
            c4 &= 7;
            b4 = LittleEndian.getLong(a, q4);
            for (int k = 0; k < 5; k++) {
                int e1 = table[(int) ((b1 << c1) >>> shift)];
                int e2 = table[(int) ((b2 << c2) >>> shift)];
                int e3 = table[(int) ((b3 << c3) >>> shift)];
                int e4 = table[(int) ((b4 << c4) >>> shift)];
                out[o1++] = (byte) e1;
                out[o2++] = (byte) e2;
                out[o3++] = (byte) e3;
                out[o4++] = (byte) e4;
                c1 += e1 >>> 8;
                c2 += e2 >>> 8;
                c3 += e3 >>> 8;
                c4 += e4 >>> 8;
            }
        }
        br.start = p1;
        br.bits = b1;
        br.consumed = c1;
        br.ptr = q1;
        finish(table, maxBits, br, out, o1, segment);
        br.start = p2;
        br.bits = b2;
        br.consumed = c2;
        br.ptr = q2;
        finish(table, maxBits, br, out, o2, 2 * segment);
        br.start = p3;
        br.bits = b3;
        br.consumed = c3;
        br.ptr = q3;
        finish(table, maxBits, br, out, o3, 3 * segment);
        br.start = p4;
        br.bits = b4;
        br.consumed = c4;
        br.ptr = q4;
        finish(table, maxBits, br, out, o4, size);
    }

    /** Decodes the stream in {@code br} into {@code out[op, stop)}, and checks that it ends exactly there. */
    private static void finish(int[] table, int maxBits, BackwardBits br, byte[] out, int op, int stop)
            throws ZstdException {
        int shift = 64 - maxBits;
        int start = br.start;
        byte[] a = br.a;
        // While the container can be refilled whole, it holds at least 57 bits: five codes of at most 11 bits.
        long bits = br.bits;
        int consumed = br.consumed;
        int ptr = br.ptr;
        while (stop - op >= 5 && ptr >= start + 8) {
            ptr -= consumed >>> 3;
            consumed &= 7;
            bits = LittleEndian.getLong(a, ptr);
            int e = table[(int) ((bits << consumed) >>> shift)];
            out[op] = (byte) e;
            consumed += e >>> 8;
            e = table[(int) ((bits << consumed) >>> shift)];
            out[op + 1] = (byte) e;
            consumed += e >>> 8;
            e = table[(int) ((bits << consumed) >>> shift)];
            out[op + 2] = (byte) e;
            consumed += e >>> 8;
            e = table[(int) ((bits << consumed) >>> shift)];
            out[op + 3] = (byte) e;
            consumed += e >>> 8;
            e = table[(int) ((bits << consumed) >>> shift)];
            out[op + 4] = (byte) e;
            consumed += e >>> 8;
            op += 5;
        }
        br.bits = bits;
        br.consumed = consumed;
        br.ptr = ptr;
        // Near the start of the stream: one code a reload. Past the start the bits are unspecified, which the end
        // check then refuses.
        while (op < stop) {
            br.reload();
            int e = table[(int) br.peek(maxBits)];
            out[op++] = (byte) e;
            br.consumed += e >>> 8;
        }
        if (!br.complete()) throw ZstdException.corrupt("Huffman stream does not end where its literals do");
    }
}
