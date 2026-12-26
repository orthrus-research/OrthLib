package dev.orthlib.storage.zstd;

import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A pure-Java zstd encoder (RFC 8878) for the region storage format's codec 2: one frame in the v1 profile
 * (docs/region-storage-format.md, section 8) with a single segment, the content size, no checksum, and the
 * dictionary's id when there is one.
 *
 * <p>The encoder is staged as libzstd's is: a {@link MatchFinder} splits each block into sequences and literals in a
 * {@link SequenceStore}, and the {@link BlockEntropyEncoder} codes the store. This class frames the result: a block
 * of one repeated byte is written as an RLE block, and a block that compression does not shrink is stored raw, leaving
 * the repeat offsets and entropy tables as they were. Matches are found by hash chains with lazy evaluation
 * ({@link HashChainMatchFinder}); a dictionary's content is indexed once ({@link ZstdDictionary} keeps the index), so
 * a frame costs nothing per dictionary byte.
 *
 * <p>An encoder keeps its workspace (about 1 MiB) and is not thread-safe: use one per thread. An input over 1 MiB
 * grows it for its own frame only. Inputs are limited to {@link #MAX_INPUT}. Dictionaries may be shared. The same
 * input, dictionary and level always give the same frame.
 */
public final class ZstdEncoder {
    /** The lowest and highest levels; higher levels search more and compress better, at more CPU. */
    public static final int MIN_LEVEL = 1;
    public static final int MAX_LEVEL = 9;
    /** The level codec 2 writes with, chosen by measurement (phase 4 report). */
    public static final int DEFAULT_LEVEL = 5;

    static final int BLOCK_MAX = 128 * 1024;
    /**
     * The longest input: a single-segment frame's window is its content size, and libzstd decodes windows of up to
     * 128 MiB without being told to allow more ({@code ZSTD_WINDOWLOG_LIMIT_DEFAULT}, 27).
     */
    public static final int MAX_INPUT = 1 << 27;
    /** Buffers grown past this by one input are let go after its frame, so a thread keeps only record-sized ones. */
    static final int RETAINED = 1 << 20;
    /** Blocks this short or shorter are written as literals only. */
    private static final int MIN_PARSE = 16;

    /** Each level's search: depth (0 greedy, 1 lazy, 2 lazy2), chain entries tried, and the length that ends it. */
    private static final int[][] LEVELS = {
        {0, 4, 32}, {0, 8, 48}, {1, 8, 64}, {1, 16, 96}, {2, 16, 128}, {2, 32, 192}, {2, 64, 256}, {2, 128, 512},
        {2, 256, 1024}};

    private final int level;
    private final EncoderWindow window = new EncoderWindow();
    private final MatchFinder matchFinder;
    private final SequenceStore store = new SequenceStore(BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
    private final BlockEntropyEncoder entropy =
        new BlockEntropyEncoder(BLOCK_MAX / HashChainMatchFinder.MIN_MATCH + 1);
    private final byte[] blockOut = new byte[BLOCK_MAX + 1024];
    private byte[] frame = new byte[0];

    /** An encoder at {@link #DEFAULT_LEVEL}. */
    public ZstdEncoder() {
        this(DEFAULT_LEVEL);
    }

    /**
     * An encoder at a level from {@link #MIN_LEVEL} to {@link #MAX_LEVEL}.
     *
     * @throws IllegalArgumentException for any other level
     */
    public ZstdEncoder(int level) {
        if (level < MIN_LEVEL || level > MAX_LEVEL) throw new IllegalArgumentException("zstd encoder level " + level);
        this.level = level;
        int[] p = LEVELS[level - 1];
        matchFinder = new HashChainMatchFinder(p[0], p[1], p[2]);
    }

    public int level() {
        return level;
    }

    /** The largest frame a {@code rawLength}-byte input can give: room for one raw block per 128 KiB. */
    public static int maxFrameLength(int rawLength) {
        if (rawLength < 0) throw new IllegalArgumentException("negative length " + rawLength);
        int blocks = Math.max(1, (int) ((rawLength + (long) BLOCK_MAX - 1) / BLOCK_MAX));
        return Math.addExact(rawLength, 18 + 3 * blocks);
    }

    /** Encodes {@code src[srcOffset, srcOffset + srcLength)} as one frame, into a new array of exactly its size. */
    public byte[] encode(byte[] src, int srcOffset, int srcLength, @Nullable ZstdDictionary dictionary) {
        checkLength(srcLength);
        int bound = maxFrameLength(srcLength);
        if (frame.length < bound) frame = new byte[bound];
        int n = encode(src, srcOffset, srcLength, frame, 0, dictionary);
        byte[] out = Arrays.copyOf(frame, n);
        if (frame.length > RETAINED) frame = new byte[0];
        return out;
    }

    /**
     * Encodes {@code src[srcOffset, srcOffset + srcLength)} as one frame at {@code dst[dstOffset]}, which must have
     * room for {@link #maxFrameLength} bytes. Returns the frame's length.
     */
    public int encode(byte[] src, int srcOffset, int srcLength, byte[] dst, int dstOffset,
            @Nullable ZstdDictionary dictionary) {
        Objects.checkFromIndexSize(srcOffset, srcLength, src.length);
        checkLength(srcLength);
        Objects.checkFromIndexSize(dstOffset, maxFrameLength(srcLength), dst.length);
        EncoderDictionary d = dictionary == null ? null : dictionary.encoderTables();
        EncoderWindow w = window;
        w.load(src, srcOffset, srcLength, d);
        store.startFrame(w);
        entropy.startFrame(d);
        matchFinder.startFrame(w);
        int op = header(dst, dstOffset, srcLength, dictionary);
        if (srcLength == 0) {
            // One empty raw block, the last.
            dst[op] = 1;
            dst[op + 1] = 0;
            dst[op + 2] = 0;
            op += 3;
        } else {
            for (int bs = w.dictLength; bs < w.end; bs += BLOCK_MAX) {
                int be = Math.min(w.end, bs + BLOCK_MAX);
                op = block(bs, be, be == w.end, dst, op);
            }
        }
        matchFinder.endFrame(w);
        if (w.bytes.length > RETAINED) w.release();
        return op - dstOffset;
    }

    private static void checkLength(int srcLength) {
        if (srcLength > MAX_INPUT) {
            throw new IllegalArgumentException("input of " + srcLength + " bytes is over " + MAX_INPUT);
        }
    }

    private static int header(byte[] dst, int op, int size, @Nullable ZstdDictionary dictionary) {
        LittleEndian.putInt(dst, op, ZstdDecoder.MAGIC);
        op += 4;
        int sizeFlag = size < 256 ? 0 : size < 65536 + 256 ? 1 : 2;
        dst[op++] = (byte) (sizeFlag << 6 | 0x20 | (dictionary == null ? 0 : 3));
        if (dictionary != null) {
            LittleEndian.putInt(dst, op, dictionary.id());
            op += 4;
        }
        switch (sizeFlag) {
            case 0 -> dst[op++] = (byte) size;
            case 1 -> {
                LittleEndian.putShort(dst, op, size - 256);
                op += 2;
            }
            default -> {
                LittleEndian.putInt(dst, op, size);
                op += 4;
            }
        }
        return op;
    }

    private int block(int bs, int be, boolean last, byte[] dst, int op) {
        int n = be - bs;
        byte[] w = window.bytes;
        if (n >= 4 && same(w, bs, be)) {
            put24(dst, op, (last ? 1 : 0) | 1 << 1 | n << 3);
            dst[op + 3] = w[bs];
            return op + 4;
        }
        SequenceStore s = store;
        int r1 = s.rep1;
        int r2 = s.rep2;
        int r3 = s.rep3;
        int size = -1;
        if (n > MIN_PARSE) {
            s.startBlock();
            matchFinder.parse(window, bs, be, s);
            size = entropy.compress(s, blockOut, n);
        }
        if (size < 0 || size >= n) {
            // Stored raw: the decoder sees no sequences and no tables, so neither changes.
            s.rep1 = r1;
            s.rep2 = r2;
            s.rep3 = r3;
            put24(dst, op, (last ? 1 : 0) | n << 3);
            System.arraycopy(w, bs, dst, op + 3, n);
            return op + 3 + n;
        }
        entropy.commit();
        put24(dst, op, (last ? 1 : 0) | 2 << 1 | size << 3);
        System.arraycopy(blockOut, 0, dst, op + 3, size);
        return op + 3 + size;
    }

    private static boolean same(byte[] a, int from, int to) {
        byte b = a[from];
        for (int i = from + 1; i < to; i++) if (a[i] != b) return false;
        return true;
    }

    private static void put24(byte[] a, int i, int v) {
        a[i] = (byte) v;
        a[i + 1] = (byte) (v >>> 8);
        a[i + 2] = (byte) (v >>> 16);
    }
}
