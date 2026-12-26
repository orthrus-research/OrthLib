package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The encoder's stages one at a time, each checked against libzstd as well as our decoder: the repeat-offset rules
 * of the sequence store (RFC 8878, section 3.1.1.5) driven case by case into blocks the entropy stage codes, the
 * block types the encoder picks (RLE, raw, compressed) around the 128 KiB block limit, and the match finder's
 * generation wrap and heads that wrap past Integer.MAX_VALUE, neither of which may change what it finds. Then the format's rarer paths, each
 * driven on purpose: sequence counts of each field size (the three-byte one from 0x7F00), Huffman codes that must be
 * limited to 11 bits, tree descriptions only FSE can write (literals of 0x00 and 0xFF), tables built for a block
 * that is then stored raw (the next block must not repeat them), a dictionary whose tables cannot code every symbol,
 * and an encode that allocates nothing.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class ZstdEncoderStagesTest {
    private static final Libzstd.Decoder LIBZSTD = new Libzstd.Decoder();

    @AfterAll
    static void close() {
        LIBZSTD.close();
    }

    /** Decodes a frame with both decoders and checks both against {@code expected}. */
    private static void decodesTo(byte[] frame, byte[] expected) throws ZstdException {
        decodesTo(frame, expected, null, null);
    }

    /** Decodes a frame with both decoders, with the dictionary if any, and checks both against {@code expected}. */
    private static void decodesTo(byte[] frame, byte[] expected, byte @Nullable [] dictionary,
            @Nullable ZstdDictionary parsed) throws ZstdException {
        byte[] ours = new ZstdDecoder().decode(frame, 0, frame.length, expected.length, parsed, expected.length);
        assertArrayEquals(expected, ours, "our decoder");
        byte[] lib = new byte[expected.length + 1];
        assertEquals(expected.length, LIBZSTD.decode(frame, frame.length, lib, lib.length, dictionary),
            "libzstd decodes");
        assertArrayEquals(expected, Arrays.copyOf(lib, expected.length), "libzstd");
    }

    /** A v1 frame header with no dictionary, single segment, for a {@code size}-byte frame. */
    private static void header(ByteArrayOutputStream out, int size) {
        int flag = size < 256 ? 0 : size < 65536 + 256 ? 1 : 2;
        byte[] h = new byte[9];
        LittleEndian.putInt(h, 0, ZstdDecoder.MAGIC);
        h[4] = (byte) (flag << 6 | 0x20);
        int n = 5;
        switch (flag) {
            case 0 -> h[n++] = (byte) size;
            case 1 -> {
                LittleEndian.putShort(h, n, size - 256);
                n += 2;
            }
            default -> {
                LittleEndian.putInt(h, n, size);
                n += 4;
            }
        }
        out.write(h, 0, n);
    }

    private static void compressedBlock(ByteArrayOutputStream out, byte[] body, int size, boolean last) {
        int v = (last ? 1 : 0) | 2 << 1 | size << 3;
        out.write(v);
        out.write(v >>> 8);
        out.write(v >>> 16);
        out.write(body, 0, size);
    }

    /**
     * One case per row: literal length, offset, match length, then the offset value the store must give and the
     * repeat offsets after it. The store starts from 1, 4 and 8. Rows cover each repeat offset with literals before
     * the match and without (where the codes shift by one and the third means the first minus one), new offsets, and
     * a new offset equal to the first repeat offset with no literals, which only a full offset can say.
     */
    private static final int[][] REPEAT_CASES = {
        {16, 8, 5, 3, 8, 1, 4}, // rep3, literals before
        {3, 8, 4, 1, 8, 1, 4}, // rep1
        {2, 1, 6, 2, 1, 8, 4}, // rep2: swaps with rep1
        {0, 8, 4, 1, 8, 1, 4}, // no literals: rep2 is code 1
        {0, 4, 4, 2, 4, 8, 1}, // no literals: rep3 is code 2
        {0, 3, 5, 3, 3, 4, 8}, // no literals: rep1 - 1 is code 3
        {1, 20, 7, 23, 20, 3, 4}, // a new offset
        {0, 3, 4, 1, 3, 20, 4}, // no literals: rep2
        {0, 3, 4, 6, 3, 3, 20}, // no literals and offset = rep1: a full offset, pushed as new
        {4, 2, 9, 5, 2, 3, 3}, // a new offset
        {2, 3, 4, 2, 3, 2, 3}, // rep2 equal to rep3
        {0, 2, 4, 1, 2, 3, 3}, // no literals: rep2
    };

    @Test
    void repeatOffsetRulesAsBothDecodersRead() throws ZstdException {
        SplittableRandom r = new SplittableRandom(11);
        byte[] literals = TestData.noise(r, 4096);
        SequenceStore store = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        store.startFrame(new EncoderWindow());
        BlockEntropyEncoder entropy = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
        entropy.startFrame(null);
        byte[] content = new byte[4096];
        int length = 0;
        List<byte[]> bodies = new ArrayList<>();
        List<Integer> sizes = new ArrayList<>();
        int lp = 0;
        // Three blocks of the same cases: the second and third start from the repeat offsets and tables the first
        // left, so repeated tables and treeless literals are read across blocks too.
        for (int block = 0; block < 3; block++) {
            store.startBlock();
            for (int[] c : REPEAT_CASES) {
                int ll = c[0];
                int offset = c[1];
                int ml = c[2];
                store.add(literals, lp, ll, offset, ml);
                System.arraycopy(literals, lp, content, length, ll);
                lp += ll;
                length += ll;
                // Byte by byte, as a decoder copies: a match may overlap its own output.
                for (int i = 0; i < ml; i++, length++) content[length] = content[length - offset];
                if (block == 0) {
                    int n = store.count - 1;
                    String row = Arrays.toString(c);
                    assertEquals(c[3], store.offsetValues[n], "offset value of " + row);
                    assertEquals(c[4], store.rep1, "rep1 after " + row);
                    assertEquals(c[5], store.rep2, "rep2 after " + row);
                    assertEquals(c[6], store.rep3, "rep3 after " + row);
                }
            }
            store.addLiterals(literals, lp, 5);
            System.arraycopy(literals, lp, content, length, 5);
            lp += 5;
            length += 5;
            byte[] body = new byte[ZstdEncoder.BLOCK_MAX + 1024];
            int size = entropy.compress(store, body, ZstdEncoder.BLOCK_MAX);
            assertTrue(size > 0, "the entropy stage codes the block");
            entropy.commit();
            bodies.add(body);
            sizes.add(size);
        }
        content = Arrays.copyOf(content, length);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        header(frame, content.length);
        for (int i = 0; i < bodies.size(); i++) {
            compressedBlock(frame, bodies.get(i), sizes.get(i), i == bodies.size() - 1);
        }
        decodesTo(frame.toByteArray(), content);
    }

    /** The blocks of a frame without a dictionary: {type, size field, last} for each. */
    private static List<int[]> blocks(byte[] frame) {
        int fhd = frame[4] & 0xFF;
        assertEquals(0, fhd & 3, "no dictionary id");
        int p = 5 + switch (fhd >>> 6) {
            case 0 -> 1;
            case 1 -> 2;
            case 2 -> 4;
            default -> 8;
        };
        List<int[]> out = new ArrayList<>();
        while (true) {
            int h = (frame[p] & 0xFF) | (frame[p + 1] & 0xFF) << 8 | (frame[p + 2] & 0xFF) << 16;
            int type = h >>> 1 & 3;
            int size = h >>> 3;
            boolean last = (h & 1) != 0;
            out.add(new int[] {type, size, last ? 1 : 0});
            p += 3 + (type == 1 ? 1 : size);
            if (last) break;
        }
        assertEquals(frame.length, p, "the blocks end the frame");
        return out;
    }

    private static final int RAW = 0;
    private static final int RLE = 1;
    private static final int COMPRESSED = 2;

    private static void assertBlocks(byte[] in, int[][] expected) throws ZstdException {
        byte[] frame = new ZstdEncoder().encode(in, 0, in.length, null);
        decodesTo(frame, in);
        List<int[]> got = blocks(frame);
        assertEquals(expected.length, got.size(), "block count");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i][0], got.get(i)[0], "type of block " + i);
            if (expected[i][1] >= 0) assertEquals(expected[i][1], got.get(i)[1], "size of block " + i);
            assertEquals(i == expected.length - 1 ? 1 : 0, got.get(i)[2], "last flag of block " + i);
        }
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return out.toByteArray();
    }

    @Test
    void blockTypesAroundTheBlockLimit() throws ZstdException {
        SplittableRandom r = new SplittableRandom(13);
        int max = ZstdEncoder.BLOCK_MAX;
        // An empty input is one empty raw block.
        assertBlocks(new byte[0], new int[][] {{RAW, 0}});
        // Runs are RLE blocks of up to 128 KiB; fewer than four bytes are not worth one.
        assertBlocks(new byte[300_000], new int[][] {{RLE, max}, {RLE, max}, {RLE, 300_000 - 2 * max}});
        assertBlocks(new byte[3], new int[][] {{RAW, 3}});
        assertBlocks(new byte[4], new int[][] {{RLE, 4}});
        // Noise does not shrink, so it is stored raw, a block at a time.
        assertBlocks(TestData.noise(r, max + 1), new int[][] {{RAW, max}, {RAW, 1}});
        assertBlocks(TestData.noise(r, 5000), new int[][] {{RAW, 5000}});
        // Text compresses; a block of exactly 128 KiB is one block, one byte more makes a second.
        assertBlocks(TestData.text(r, max), new int[][] {{COMPRESSED, -1}});
        assertBlocks(TestData.text(r, max + 1), new int[][] {{COMPRESSED, -1}, {RAW, 1}});
        // Each block picks its own type.
        assertBlocks(concat(new byte[max], TestData.noise(r, max), TestData.text(r, max)),
                new int[][] {{RLE, max}, {RAW, max}, {COMPRESSED, -1}});
        // A raw block between compressed ones leaves the repeat offsets and tables as they were.
        assertBlocks(concat(TestData.text(r, max), TestData.noise(r, max), TestData.text(r, max)),
                new int[][] {{COMPRESSED, -1}, {RAW, max}, {COMPRESSED, -1}});
    }

    /** What a match finder put in a store: literals, then the sequences. */
    private static String contents(SequenceStore s) {
        return Arrays.toString(Arrays.copyOf(s.literals, s.literalCount))
            + Arrays.toString(Arrays.copyOf(s.literalLengths, s.count))
            + Arrays.toString(Arrays.copyOf(s.matchLengths, s.count))
            + Arrays.toString(Arrays.copyOf(s.offsetValues, s.count));
    }

    @Test
    void theGenerationWrapDoesNotChangeTheMatches() {
        List<byte[]> inputs = TestData.cubes(4, 8);
        HashChainMatchFinder fresh = new HashChainMatchFinder(2, 16, 128);
        HashChainMatchFinder wrapping = new HashChainMatchFinder(2, 16, 128);
        wrapping.generation = (1 << 30) - 5;
        EncoderWindow w = new EncoderWindow();
        SequenceStore a = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        SequenceStore b = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        boolean wrapped = false;
        for (byte[] in : inputs) {
            w.load(in, 0, in.length, null);
            int end = Math.min(w.end, ZstdEncoder.BLOCK_MAX);
            for (Object[] f : new Object[][] {{fresh, a}, {wrapping, b}}) {
                HashChainMatchFinder finder = (HashChainMatchFinder) f[0];
                SequenceStore s = (SequenceStore) f[1];
                s.startFrame(w);
                s.startBlock();
                finder.startFrame(w);
                finder.parse(w, 0, end, s);
                finder.endFrame(w);
            }
            assertEquals(contents(a), contents(b));
            wrapped |= wrapping.generation < (1 << 20);
        }
        assertTrue(wrapped, "the generation wrapped");
    }

    @Test
    void headsThatWrapReadAsTheirPositions() {
        HashChainMatchFinder fresh = new HashChainMatchFinder(2, 16, 128);
        HashChainMatchFinder old = new HashChainMatchFinder(2, 16, 128);
        EncoderWindow w = new EncoderWindow();
        SequenceStore a = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        SequenceStore b = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        for (byte[] in : TestData.cubes(5, 3)) {
            // Heads hold generation + position: this frame's pass Integer.MAX_VALUE and wrap negative, and must still
            // read as their positions, as the generation is subtracted with the same wrap.
            old.generation = Integer.MAX_VALUE - 10;
            w.load(in, 0, in.length, null);
            int end = Math.min(w.end, ZstdEncoder.BLOCK_MAX);
            for (Object[] f : new Object[][] {{fresh, a}, {old, b}}) {
                HashChainMatchFinder finder = (HashChainMatchFinder) f[0];
                SequenceStore s = (SequenceStore) f[1];
                s.startFrame(w);
                s.startBlock();
                finder.startFrame(w);
                finder.parse(w, 0, end, s);
                finder.endFrame(w);
            }
            assertEquals(contents(a), contents(b));
            assertEquals(1, old.generation, "past 2^30, the generation starts again");
        }
    }

    // ---------------------------------------------------------------- the format's rarer paths

    /** The size of a block body's literals section (RFC 8878, section 3.1.1.3.1). */
    private static int literalsSectionSize(byte[] b) {
        int type = b[0] & 3;
        int format = b[0] >>> 2 & 3;
        long h = 0;
        for (int k = 0; k < 5; k++) h |= (b[k] & 0xFFL) << (8 * k);
        if (type < 2) {
            int header = format == 1 ? 2 : format == 3 ? 3 : 1;
            int size = (int) ((h & ((1L << (8 * header)) - 1)) >>> (header == 1 ? 3 : 4));
            return header + (type == 0 ? size : 1);
        }
        int header = format <= 1 ? 3 : format == 2 ? 4 : 5;
        int field = header == 3 ? 10 : header == 4 ? 14 : 18;
        return header + (int) (h >>> (4 + field) & ((1L << field) - 1));
    }

    private static final int LITERALS_TYPE = 0;
    private static final int SEQUENCES = 1;
    private static final int COUNT_BYTES = 2;
    private static final int LL_MODE = 3;
    private static final int OF_MODE = 4;
    private static final int ML_MODE = 5;

    /**
     * What a block body says of itself: its literals type (0 raw, 1 RLE, 2 new Huffman code, 3 the previous code), its
     * sequence count and the size of that field, and its three table modes (0 predefined, 1 RLE, 2 new, 3 repeat).
     */
    private static int[] sections(byte[] b) {
        int p = literalsSectionSize(b);
        int first = b[p] & 0xFF;
        int count;
        int bytes;
        if (first < 128) {
            count = first;
            bytes = 1;
        } else if (first < 255) {
            count = (first - 128) << 8 | (b[p + 1] & 0xFF);
            bytes = 2;
        } else {
            count = ((b[p + 1] & 0xFF) | (b[p + 2] & 0xFF) << 8) + 0x7F00;
            bytes = 3;
        }
        int modes = count == 0 ? 0 : b[p + bytes] & 0xFF;
        return new int[] {b[0] & 3, count, bytes, modes >>> 6, modes >>> 4 & 3, modes >>> 2 & 3};
    }

    /** Content as a decoder builds it: literals, then matches copied byte by byte. */
    private static final class Content {
        byte[] bytes = new byte[1 << 20];
        int length;

        void add(byte[] lits, int from, int ll, int offset, int ml) {
            System.arraycopy(lits, from, bytes, length, ll);
            length += ll;
            for (int i = 0; i < ml; i++, length++) bytes[length] = bytes[length - offset];
        }

        byte[] range(int from, int to) {
            return Arrays.copyOfRange(bytes, from, to);
        }
    }

    /** A frame of one compressed block, with the body {@code entropy} gives the store. */
    private static byte[] oneBlockFrame(BlockEntropyEncoder entropy, SequenceStore store, byte[] body, int length) {
        int size = entropy.compress(store, body, ZstdEncoder.BLOCK_MAX);
        assertTrue(size > 0, "the entropy stage codes the block");
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        header(frame, length);
        compressedBlock(frame, body, size, true);
        return frame.toByteArray();
    }

    @Test
    void sequenceCountsOfEveryFieldSize() throws ZstdException {
        SplittableRandom r = new SplittableRandom(17);
        // A block holds at most this many (0x8000), so the three-byte field's low half carries 0 to 0x100 here.
        int most = ZstdEncoder.BLOCK_MAX / HashChainMatchFinder.MIN_MATCH;
        for (int count : new int[] {1, 127, 128, 0x7EFF, 0x7F00, 0x7F01, 0x7FAB, most}) {
            SequenceStore store = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
            store.startFrame(new EncoderWindow());
            store.startBlock();
            BlockEntropyEncoder entropy = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
            entropy.startFrame(null);
            byte[] lits = TestData.noise(r, 16);
            Content c = new Content();
            // Sixteen literals and a long match, then matches of three or four bytes with no literals between them.
            store.add(lits, 0, 16, 16, 1000);
            c.add(lits, 0, 16, 16, 1000);
            for (int i = 1; i < count; i++) {
                int offset = r.nextInt(1, 17);
                int ml = 3 + r.nextInt(2);
                store.add(lits, 0, 0, offset, ml);
                c.add(lits, 0, 0, offset, ml);
            }
            assertTrue(c.length <= ZstdEncoder.BLOCK_MAX);
            byte[] body = new byte[ZstdEncoder.BLOCK_MAX + 1024];
            byte[] frame = oneBlockFrame(entropy, store, body, c.length);
            int[] s = sections(body);
            assertEquals(count, s[SEQUENCES], "sequence count");
            assertEquals(count < 128 ? 1 : count < 0x7F00 ? 2 : 3, s[COUNT_BYTES], "size of the count of " + count);
            decodesTo(frame, c.range(0, c.length));
        }
    }

    @Test
    void huffmanCodesAreLimitedToElevenBits() throws ZstdException {
        // Fibonacci counts make the optimal code as deep as the symbols are many, less one: 21 bits for 22.
        int[] hist = new int[256];
        int total = 0;
        for (int s = 0, a = 1, b = 1; s < 22; s++) {
            hist[s] = a;
            total += a;
            int next = a + b;
            a = b;
            b = next;
        }
        HuffmanEncoder.Table t = new HuffmanEncoder.Table();
        HuffmanEncoder.build(hist, 21, Huffman.MAX_BITS, t, new HuffmanEncoder.Scratch());
        assertTrue(t.maxBits <= Huffman.MAX_BITS, "depth " + t.maxBits);
        long kraft = 0;
        for (int s = 0; s < 22; s++) {
            assertTrue(t.lengths[s] > 0 && t.lengths[s] <= t.maxBits, "length of symbol " + s);
            kraft += 1L << (t.maxBits - t.lengths[s]);
        }
        assertEquals(1L << t.maxBits, kraft, "a complete code");

        byte[] lits = new byte[total];
        for (int s = 0, p = 0; s < 22; s++) for (int k = 0; k < hist[s]; k++) lits[p++] = (byte) s;
        SplittableRandom r = new SplittableRandom(19);
        for (int i = lits.length - 1; i > 0; i--) {
            int j = r.nextInt(i + 1);
            byte x = lits[i];
            lits[i] = lits[j];
            lits[j] = x;
        }
        SequenceStore store = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        store.startFrame(new EncoderWindow());
        store.startBlock();
        store.addLiterals(lits, 0, lits.length);
        BlockEntropyEncoder entropy = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
        entropy.startFrame(null);
        byte[] body = new byte[ZstdEncoder.BLOCK_MAX + 1024];
        byte[] frame = oneBlockFrame(entropy, store, body, lits.length);
        assertEquals(2, sections(body)[LITERALS_TYPE], "literals with a new code");
        decodesTo(frame, lits);
    }

    @Test
    void weightsOnlyFseCanDescribe() throws ZstdException {
        // Two symbols at 0x00 and 0xFF: 255 weights, more than the 128 a direct description holds.
        SplittableRandom r = new SplittableRandom(23);
        for (int size : new int[] {600, 4000, 100_000}) {
            byte[] lits = new byte[size];
            for (int i = 0; i < size; i++) lits[i] = r.nextInt(4) == 0 ? (byte) 0xFF : 0;
            SequenceStore store = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
            store.startFrame(new EncoderWindow());
            store.startBlock();
            store.addLiterals(lits, 0, size);
            BlockEntropyEncoder entropy = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
            entropy.startFrame(null);
            byte[] body = new byte[ZstdEncoder.BLOCK_MAX + 1024];
            byte[] frame = oneBlockFrame(entropy, store, body, size);
            assertEquals(2, sections(body)[LITERALS_TYPE], "literals with a new code");
            int format = body[0] >>> 2 & 3;
            int header = format <= 1 ? 3 : format == 2 ? 4 : 5;
            assertTrue((body[header] & 0xFF) < 128, "the tree description is FSE-compressed");
            decodesTo(frame, lits);
            // The whole encoder takes the same path.
            byte[] whole = new ZstdEncoder().encode(lits, 0, size, null);
            decodesTo(whole, lits);
        }
    }

    /**
     * Adds {@code n} random sequences to the store and the content: literal lengths below {@code maxLl} (the first
     * at least one), offsets below {@code maxOffset} (within the content), match lengths from 3 below {@code maxMl},
     * and literals from {@code alphabet}.
     */
    private static void randomSequences(SequenceStore store, Content c, SplittableRandom r, int n, int maxLl,
            int maxOffset, int maxMl, byte[] alphabet) {
        byte[] lits = new byte[maxLl];
        for (int i = 0; i < n; i++) {
            int ll = r.nextInt(c.length == 0 ? 1 : 0, maxLl);
            for (int k = 0; k < ll; k++) lits[k] = alphabet[r.nextInt(alphabet.length)];
            int offset = Math.min(r.nextInt(1, maxOffset), c.length + ll);
            int ml = r.nextInt(3, maxMl);
            store.add(lits, 0, ll, offset, ml);
            c.add(lits, 0, ll, offset, ml);
        }
    }

    private static byte[] alphabet(int from, int count) {
        byte[] a = new byte[count];
        for (int i = 0; i < count; i++) a[i] = (byte) (from + i);
        return a;
    }

    @Test
    void tablesOfABlockStoredRawAreNotRepeated() throws ZstdException {
        SplittableRandom r = new SplittableRandom(29);
        SequenceStore store = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        store.startFrame(new EncoderWindow());
        // The encoder under test, and a control that keeps every block's tables, as a broken encoder would.
        BlockEntropyEncoder entropy = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
        BlockEntropyEncoder control = new BlockEntropyEncoder(ZstdEncoder.BLOCK_MAX / 4 + 1);
        entropy.startFrame(null);
        control.startFrame(null);
        Content c = new Content();
        ByteArrayOutputStream blocks = new ByteArrayOutputStream();
        byte[] body = new byte[ZstdEncoder.BLOCK_MAX + 1024];
        byte[] ignored = new byte[ZstdEncoder.BLOCK_MAX + 1024];

        // Block 0: short sequences and letters, compressed and kept.
        store.startBlock();
        randomSequences(store, c, r, 2000, 4, 64, 8, alphabet('a', 16));
        int size = entropy.compress(store, body, ZstdEncoder.BLOCK_MAX);
        assertTrue(size > 0);
        entropy.commit();
        assertTrue(control.compress(store, ignored, ZstdEncoder.BLOCK_MAX) > 0);
        control.commit();
        compressedBlock(blocks, body, size, false);

        // Block A: other statistics, with new tables, but stored raw, as the encoder stores a block that does not
        // shrink: no tables kept, repeat offsets as they were.
        int r1 = store.rep1;
        int r2 = store.rep2;
        int r3 = store.rep3;
        int from = c.length;
        store.startBlock();
        randomSequences(store, c, r, 2000, 40, 2000, 60, alphabet(0x80, 16));
        assertTrue(entropy.compress(store, ignored, ZstdEncoder.BLOCK_MAX) > 0);
        int[] a = sections(ignored);
        assertEquals(2, a[LITERALS_TYPE], "block A builds a Huffman code");
        assertTrue(control.compress(store, ignored, ZstdEncoder.BLOCK_MAX) > 0);
        control.commit();
        store.rep1 = r1;
        store.rep2 = r2;
        store.rep3 = r3;
        int v = (c.length - from) << 3;
        blocks.write(v);
        blocks.write(v >>> 8);
        blocks.write(v >>> 16);
        blocks.write(c.bytes, from, c.length - from);

        // Block B: block A's statistics.
        store.startBlock();
        randomSequences(store, c, r, 2000, 40, 2000, 60, alphabet(0x80, 16));
        assertTrue(control.compress(store, ignored, ZstdEncoder.BLOCK_MAX) > 0);
        int[] kept = sections(ignored);
        // Had block A's tables been kept, block B would repeat them: the control shows the test can tell.
        assertEquals(3, kept[LITERALS_TYPE], "the control repeats block A's Huffman code");
        assertTrue(kept[LL_MODE] == 3 || kept[OF_MODE] == 3 || kept[ML_MODE] == 3,
            "the control repeats one of block A's tables: " + Arrays.toString(kept));
        size = entropy.compress(store, body, ZstdEncoder.BLOCK_MAX);
        assertTrue(size > 0);
        int[] b = sections(body);
        assertNotEquals(3, b[LITERALS_TYPE], "block 0's code cannot code block B's literals");
        compressedBlock(blocks, body, size, true);

        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        header(frame, c.length);
        byte[] bs = blocks.toByteArray();
        frame.write(bs, 0, bs.length);
        decodesTo(frame.toByteArray(), c.range(0, c.length));
    }

    /** An FSE table description of codes {@code 0..maxSymbol}, the code {@code missing} (if any) with no count. */
    private static void fseDescription(ByteArrayOutputStream out, int maxSymbol, int log, int missing) {
        int[] hist = new int[64];
        int total = 0;
        for (int s = 0; s <= maxSymbol; s++) {
            hist[s] = s == missing ? 0 : 100 * (maxSymbol + 2 - s);
            total += hist[s];
        }
        short[] norm = new short[64];
        FseEncoder.normalize(hist, maxSymbol, total, log, norm);
        byte[] buf = new byte[64];
        int n = FseEncoder.writeDescription(norm, maxSymbol, log, buf, 0);
        out.write(buf, 0, n);
    }

    /**
     * A dictionary whose tables code only part of what a block may hold: a Huffman code of 'a' to 'h', offset codes 0
     * to 4 (offsets under 29), match length codes 0 to 10 but 9 (lengths 3 to 13 but 12), literal length codes 0 to
     * 8; repeat offsets 1, 4 and 8, and 2000 letters 'a' to 'h' of content.
     */
    private static byte[] restrictedDictionary(SplittableRandom r) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = new byte[12];
        LittleEndian.putInt(h, 0, ZstdDictionary.MAGIC);
        LittleEndian.putInt(h, 4, 77);
        out.write(h, 0, 8);
        int[] hist = new int[256];
        for (int s = 'a'; s <= 'h'; s++) hist[s] = 8 + s - 'a';
        HuffmanEncoder.Table t = new HuffmanEncoder.Table();
        HuffmanEncoder.Scratch scratch = new HuffmanEncoder.Scratch();
        HuffmanEncoder.build(hist, 'h', Huffman.MAX_BITS, t, scratch);
        byte[] buf = new byte[300];
        int n = HuffmanEncoder.writeDescription(t, buf, 0, scratch);
        assertTrue(n > 0);
        out.write(buf, 0, n);
        fseDescription(out, 4, 5, -1);
        fseDescription(out, 10, 6, 9);
        fseDescription(out, 8, 6, -1);
        for (int rep : new int[] {1, 4, 8}) {
            LittleEndian.putInt(h, 0, rep);
            out.write(h, 0, 4);
        }
        for (int i = 0; i < 2000; i++) out.write('a' + r.nextInt(8));
        return out.toByteArray();
    }

    /** The first block's {type, body} of a frame with a dictionary id; the body padded for {@link #sections}. */
    private static byte[] firstBlockBody(byte[] frame) {
        int fhd = frame[4] & 0xFF;
        int p = 5 + new int[] {0, 1, 2, 4}[fhd & 3] + new int[] {1, 2, 4, 8}[fhd >>> 6];
        int h = (frame[p] & 0xFF) | (frame[p + 1] & 0xFF) << 8 | (frame[p + 2] & 0xFF) << 16;
        assertEquals(COMPRESSED, h >>> 1 & 3, "the first block is compressed");
        return Arrays.copyOfRange(frame, p + 3, p + 3 + (h >>> 3) + 8);
    }

    @Test
    void aDictionaryWhoseTablesCannotCodeEverything() throws ZstdException {
        SplittableRandom r = new SplittableRandom(31);
        byte[] bytes = restrictedDictionary(r);
        ZstdDictionary d = ZstdDictionary.parse(bytes);
        EncoderDictionary t = d.encoderTables();
        HuffmanEncoder.Table huffman = t.huffman;
        assertNotNull(huffman);
        int[] hist = new int[256];
        hist['a'] = 5;
        hist['h'] = 1;
        assertTrue(huffman.bits(hist, 'h') > 0, "letters have codes");
        hist['z'] = 1;
        assertEquals(-1, huffman.bits(hist, 'z'), "'z' has none");
        int[] codes = new int[64];
        codes[0] = 3;
        codes[4] = 1;
        assertTrue(t.offsets.cost(codes, 4) > 0, "offset codes 0 to 4");
        codes[7] = 1;
        assertEquals(-1, t.offsets.cost(codes, 7), "offset code 7, past the table");
        Arrays.fill(codes, 0);
        codes[10] = 2;
        assertTrue(t.matches.cost(codes, 10) > 0, "match length code 10");
        codes[9] = 1;
        assertEquals(-1, t.matches.cost(codes, 10), "match length code 9, in the table with no count");
        Arrays.fill(codes, 0);
        codes[8] = 1;
        assertTrue(t.literals.cost(codes, 8) > 0, "literal length code 8");
        codes[20] = 1;
        assertEquals(-1, t.literals.cost(codes, 20), "literal length code 20, past the table");

        ZstdEncoder encoder = new ZstdEncoder();
        // A block the dictionary's tables can code: letters, short literal runs, near matches.
        SequenceStore scratch = new SequenceStore(ZstdEncoder.BLOCK_MAX, HashChainMatchFinder.MIN_MATCH);
        scratch.startFrame(new EncoderWindow());
        scratch.startBlock();
        Content inside = new Content();
        randomSequences(scratch, inside, r, 60, 4, 24, 8, alphabet('a', 8));
        byte[] in = inside.range(0, inside.length);
        byte[] frame = encoder.encode(in, 0, in.length, d);
        decodesTo(frame, in, bytes, d);
        int[] s = sections(firstBlockBody(frame));
        assertTrue(s[LITERALS_TYPE] == 3 || s[LL_MODE] == 3 || s[OF_MODE] == 3 || s[ML_MODE] == 3,
            "the dictionary's tables are used where they code the block: " + Arrays.toString(s));

        // Blocks they cannot code: 'z' among the letters, long literal runs, far and long matches.
        Content outside = new Content();
        for (int k = 0; k < 400; k++) {
            byte[] lits = new byte[30];
            for (int i = 0; i < lits.length; i++) lits[i] = (byte) (r.nextInt(9) == 0 ? 'z' : 'a' + r.nextInt(8));
            int offset = Math.min(outside.length + 30, 500 + r.nextInt(500));
            outside.add(lits, 0, 30, offset, 40);
        }
        in = outside.range(0, outside.length);
        frame = encoder.encode(in, 0, in.length, d);
        decodesTo(frame, in, bytes, d);
        s = sections(firstBlockBody(frame));
        assertNotEquals(3, s[LITERALS_TYPE], "no treeless literals with a 'z'");
        assertNotEquals(3, s[LL_MODE], "literal lengths past the dictionary's table");
        assertNotEquals(3, s[OF_MODE], "offsets past the dictionary's table");
        assertNotEquals(3, s[ML_MODE], "match lengths past the dictionary's table");
    }

    @Test
    void anEncodeAllocatesNothing() throws ZstdException {
        SplittableRandom r = new SplittableRandom(37);
        // Two blocks: text, then noise and a run.
        byte[] in = concat(TestData.text(r, 140_000), TestData.noise(r, 8000), new byte[2000]);
        byte[] bytes = restrictedDictionary(r);
        ZstdDictionary d = ZstdDictionary.parse(bytes);
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int level : new int[] {ZstdEncoder.MIN_LEVEL, ZstdEncoder.DEFAULT_LEVEL, ZstdEncoder.MAX_LEVEL}) {
            ZstdEncoder encoder = new ZstdEncoder(level);
            byte[] dst = new byte[ZstdEncoder.maxFrameLength(in.length)];
            for (ZstdDictionary dictionary : new ZstdDictionary[] {null, d}) {
                int n = encoder.encode(in, 0, in.length, dst, 0, dictionary);
                decodesTo(Arrays.copyOf(dst, n), in, dictionary == null ? null : bytes, dictionary);
                // The interpreter allocates in its VarHandle calls; compiled code, by C1 or C2, must not (Arrays.sort
                // did, in C1 code: an int[2] a partition). The best round shows the compiled encoder.
                long best = Long.MAX_VALUE;
                for (int round = 0; round < 400 && best > 0; round++) {
                    long before = mx.getCurrentThreadAllocatedBytes();
                    for (int i = 0; i < 4; i++) encoder.encode(in, 0, in.length, dst, 0, dictionary);
                    best = Math.min(best, (mx.getCurrentThreadAllocatedBytes() - before) / 4);
                }
                assertTrue(best < 32, best + " bytes allocated per encode at level " + level
                    + (dictionary == null ? "" : " with a dictionary"));
            }
        }
    }
}
