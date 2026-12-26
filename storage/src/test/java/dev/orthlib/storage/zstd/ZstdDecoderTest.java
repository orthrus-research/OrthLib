package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.orthlib.storage.zstd.ZstdException.Reason;
import java.io.ByteArrayOutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Hand-made frames for the paths and refusals of the v1 profile, and the {@link MemorySegment} edge. */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ZstdDecoderTest {
    private static final int MAX_RAW = 32 << 20;
    private final ZstdDecoder decoder = new ZstdDecoder();

    /** A frame header: magic, descriptor, then the given fields. */
    private static ByteArrayOutputStream header(int descriptor, int... fields) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {0x28, (byte) 0xB5, 0x2F, (byte) 0xFD, (byte) descriptor});
        for (int f : fields) out.write(f);
        return out;
    }

    private static void block(ByteArrayOutputStream out, boolean last, int type, int size, byte... content) {
        int h = size << 3 | type << 1 | (last ? 1 : 0);
        out.write(h);
        out.write(h >>> 8);
        out.write(h >>> 16);
        out.writeBytes(content);
    }

    /** A single-segment frame with a one-byte content size and the given blocks already written. */
    private static ByteArrayOutputStream single(int contentSize) {
        return header(0x20, contentSize);
    }

    private ZstdException refused(byte[] frame, int rawLength, ZstdDictionary dictionary, int maxRaw) {
        return assertThrows(ZstdException.class, () -> decoder.decode(frame, 0, frame.length, rawLength, dictionary, maxRaw));
    }

    @Test
    void rawAndRleBlocks() throws ZstdException {
        var f = single(9);
        block(f, false, 0, 5, (byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5);
        block(f, true, 1, 4, (byte) 7);
        byte[] frame = f.toByteArray();
        assertArrayEquals(new byte[] {1, 2, 3, 4, 5, 7, 7, 7, 7}, decoder.decode(frame, 0, frame.length, 9, null, MAX_RAW));
    }

    @Test
    void emptyFrame() throws ZstdException {
        var f = single(0);
        block(f, true, 0, 0);
        byte[] frame = f.toByteArray();
        assertEquals(0, decoder.decode(frame, 0, frame.length, 0, null, MAX_RAW).length);
        assertArrayEquals(frame, Libzstd.compress(new byte[0], 3, null));
    }

    @Test
    void contentSizeFieldWidths() throws ZstdException {
        // Two bytes hold the size minus 256; four and eight bytes hold it as it is.
        byte[] raw = new byte[300];
        Arrays.fill(raw, (byte) 9);
        for (int[] fcs : new int[][] {{0x60, 300 - 256, 0}, {0xA0, 44, 1, 0, 0}, {0xE0, 44, 1, 0, 0, 0, 0, 0, 0}}) {
            var f = header(fcs[0], Arrays.copyOfRange(fcs, 1, fcs.length));
            block(f, true, 1, 300, (byte) 9);
            byte[] frame = f.toByteArray();
            assertArrayEquals(raw, decoder.decode(frame, 0, frame.length, 300, null, MAX_RAW));
        }
    }

    @Test
    void profileRefusals() {
        var checksum = header(0x24, 1);
        block(checksum, true, 0, 1, (byte) 1);
        checksum.writeBytes(new byte[4]);
        assertEquals(Reason.PROFILE, refused(checksum.toByteArray(), 1, null, MAX_RAW).reason());

        var noSize = header(0x00, 0x00);
        block(noSize, true, 0, 1, (byte) 1);
        assertEquals(Reason.PROFILE, refused(noSize.toByteArray(), 1, null, MAX_RAW).reason());

        var ok = single(1);
        block(ok, true, 0, 1, (byte) 1);
        byte[] good = ok.toByteArray();
        assertEquals(Reason.SIZE, refused(good, 2, null, MAX_RAW).reason());
        assertEquals(Reason.SIZE, refused(good, 1, null, 0).reason());

        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertEquals(Reason.PROFILE, refused(trailing, 1, null, MAX_RAW).reason());

        byte[] skippable = {0x50, 0x2A, 0x4D, 0x18, 0, 0, 0, 0};
        assertEquals(Reason.PROFILE, refused(skippable, 0, null, MAX_RAW).reason());
        assertEquals(Reason.BAD_MAGIC, refused(new byte[] {1, 2, 3, 4, 5}, 0, null, MAX_RAW).reason());

        // A 1 MiB window (exponent 10), content size two bytes, over a 64 KiB limit.
        var window = header(0x40, 10 << 3, 0, 0);
        block(window, true, 0, 0);
        byte[] w = window.toByteArray();
        assertEquals(Reason.PROFILE, refused(w, 256, null, 64 << 10).reason());
    }

    @Test
    void corruptRefusals() {
        var reserved = header(0x28, 1);
        block(reserved, true, 0, 1, (byte) 1);
        assertEquals(Reason.CORRUPT, refused(reserved.toByteArray(), 1, null, MAX_RAW).reason());

        var reservedBlock = single(1);
        block(reservedBlock, true, 3, 1, (byte) 1);
        assertEquals(Reason.CORRUPT, refused(reservedBlock.toByteArray(), 1, null, MAX_RAW).reason());

        // A block may not be larger than the window, which is the content size in a single-segment frame.
        var big = single(3);
        block(big, true, 0, 5, new byte[5]);
        assertEquals(Reason.CORRUPT, refused(big.toByteArray(), 3, null, MAX_RAW).reason());

        // Blocks that decode past the content size.
        var past = single(6);
        block(past, false, 0, 4, new byte[4]);
        block(past, true, 1, 6, (byte) 1);
        assertEquals(Reason.SIZE, refused(past.toByteArray(), 6, null, MAX_RAW).reason());

        // Blocks that end before it.
        var short_ = single(6);
        block(short_, true, 0, 4, new byte[4]);
        assertEquals(Reason.SIZE, refused(short_.toByteArray(), 6, null, MAX_RAW).reason());
    }

    @Test
    void huffmanWeightTablesLibzstdHasNoRoomFor() {
        // Two FSE-compressed weight descriptions the fuzzer found. Their weights are valid, but their tables name
        // symbols past what libzstd's weight workspace holds at their accuracy log, so libzstd refuses them.
        int[][] descriptions = {
            {0x09, 0xd1, 0xe9, 0x54, 0x65, 0x02, 0x80, 0xb0, 0x3f, 0x16},
            {0x0a, 0x31, 0x49, 0x64, 0x15, 0x10, 0xc1, 0x40, 0xe0, 0x00, 0xc3},
        };
        for (int[] description : descriptions) {
            byte[] a = new byte[description.length + ZstdDecoder.PADDING];
            for (int i = 0; i < description.length; i++) a[i] = (byte) description[i];
            var e = assertThrows(ZstdException.class, () -> Huffman.readTable(
                    a, 0, description.length, new int[Huffman.TABLE_SIZE], new Huffman.Scratch()));
            assertEquals(Reason.CORRUPT, e.reason());
            assertEquals("Huffman weight table names too many symbols", e.getMessage());
        }
    }

    @Test
    void everyTruncationIsATypedRefusal() {
        SplittableRandom r = new SplittableRandom(5);
        for (byte[] raw : List.of(TestData.cube(r), TestData.text(r, 3000), TestData.runs(r, 200_000))) {
            byte[] frame = Libzstd.compress(raw, 7, null);
            for (int n = 0; n < frame.length; n++) {
                byte[] cut = Arrays.copyOf(frame, n);
                refused(cut, raw.length, null, MAX_RAW);
            }
        }
    }

    @Test
    void dictionaryIds() throws ZstdException {
        List<byte[]> samples = TestData.cubes(7, 1500);
        byte[] d1 = Libzstd.train(samples, 16 << 10);
        byte[] d2 = Libzstd.train(samples.subList(0, 1000), 8 << 10);
        ZstdDictionary p1 = ZstdDictionary.parse(d1);
        ZstdDictionary p2 = ZstdDictionary.parse(d2);
        assertEquals(LittleEndianIds.of(d1), p1.id());
        assertEquals(d1.length, p1.size());
        byte[] raw = samples.get(0);
        byte[] withDict = Libzstd.compress(raw, 7, d1);
        byte[] without = Libzstd.compress(raw, 7, null);
        assertArrayEquals(raw, decoder.decode(withDict, 0, withDict.length, raw.length, p1, MAX_RAW));
        assertEquals(Reason.DICTIONARY, refused(withDict, raw.length, null, MAX_RAW).reason());
        assertEquals(Reason.DICTIONARY, refused(withDict, raw.length, p2, MAX_RAW).reason());
        assertEquals(Reason.DICTIONARY, refused(without, raw.length, p1, MAX_RAW).reason());
        // The decoder carries nothing from one frame to the next.
        assertArrayEquals(raw, decoder.decode(without, 0, without.length, raw.length, null, MAX_RAW));
        assertArrayEquals(raw, decoder.decode(withDict, 0, withDict.length, raw.length, p1, MAX_RAW));
    }

    @Test
    void malformedDictionaries() throws ZstdException {
        byte[] d = Libzstd.train(TestData.cubes(8, 1500), 16 << 10);
        ZstdDictionary parsed = ZstdDictionary.parse(d);
        // Where the entropy tables end and the repeat offsets begin.
        int tablesEnd = d.length - parsed.contentSize() - 12;
        byte[] badMagic = d.clone();
        badMagic[0] ^= 1;
        assertEquals(Reason.DICTIONARY, assertThrows(ZstdException.class, () -> ZstdDictionary.parse(badMagic)).reason());
        for (int n : new int[] {0, 4, 8, 9, tablesEnd / 2, tablesEnd - 1, tablesEnd, tablesEnd + 11}) {
            byte[] cut = Arrays.copyOf(d, n);
            assertEquals(Reason.DICTIONARY, assertThrows(ZstdException.class, () -> ZstdDictionary.parse(cut)).reason());
        }
    }

    @Test
    void dictionaryIdZeroIsRefused() {
        // With id 0, a frame that names no dictionary would pass the id check and decode against this one's history.
        byte[] d = Libzstd.train(TestData.cubes(8, 1500), 16 << 10);
        byte[] zero = d.clone();
        Arrays.fill(zero, 4, 8, (byte) 0);
        var e = assertThrows(ZstdException.class, () -> ZstdDictionary.parse(zero));
        assertEquals(Reason.DICTIONARY, e.reason());
        assertEquals("dictionary id 0 cannot be named by a frame", e.getMessage());
    }

    @Test
    void memorySegments() throws ZstdException {
        byte[] raw = TestData.cube(new SplittableRandom(9));
        byte[] frame = Libzstd.compress(raw, 5, null);
        byte[] out = new byte[raw.length];
        decoder.decode(MemorySegment.ofArray(frame), MemorySegment.ofArray(out), null, MAX_RAW);
        assertArrayEquals(raw, out);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment src = arena.allocate(frame.length + 16).asSlice(16);
            MemorySegment.copy(frame, 0, src, ValueLayout.JAVA_BYTE, 0, frame.length);
            MemorySegment dst = arena.allocate(raw.length);
            decoder.decode(src, dst, null, MAX_RAW);
            assertArrayEquals(raw, dst.toArray(ValueLayout.JAVA_BYTE));
            // A slice of a heap segment, read-only input, and an offset output.
            byte[] big = new byte[frame.length + 10];
            System.arraycopy(frame, 0, big, 10, frame.length);
            byte[] bigOut = new byte[raw.length + 3];
            decoder.decode(MemorySegment.ofArray(big).asSlice(10).asReadOnly(), MemorySegment.ofArray(bigOut).asSlice(3), null, MAX_RAW);
            assertArrayEquals(raw, Arrays.copyOfRange(bigOut, 3, bigOut.length));
            assertThrows(IllegalArgumentException.class,
                () -> decoder.decode(MemorySegment.ofArray(frame), MemorySegment.ofArray(out).asReadOnly(), null, MAX_RAW));
        }
    }

    /** The dictionary id field of a standard dictionary: bytes 4 to 8, little-endian. */
    private static final class LittleEndianIds {
        static int of(byte[] d) {
            return (d[4] & 0xFF) | (d[5] & 0xFF) << 8 | (d[6] & 0xFF) << 16 | (d[7] & 0xFF) << 24;
        }
    }
}
