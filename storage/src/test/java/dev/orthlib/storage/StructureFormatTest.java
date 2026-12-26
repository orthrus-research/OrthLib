package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.zip.CRC32C;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * Golden byte tests of the root, index page, record, manifest and store descriptor against the offsets of
 * docs/region-storage-format.md, the index layouts, every refusal of the decoders, and a seeded fuzz that checks the
 * decoders throw nothing but {@link FormatException}.
 */
class StructureFormatTest {
    private static final UUID GROUP = new UUID(0x0123456789ABCDEFL, 0xFEDCBA9876543210L);
    private static final int FUZZ_ITERATIONS = 60_000;

    // ---- Independent little-endian reads and CRC, not using the library's Le or Crc. ----

    private static ByteBuffer le(byte[] b) {
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int u8(byte[] b, int at) {
        return b[at] & 0xFF;
    }

    private static int u16(byte[] b, int at) {
        return le(b).getShort(at) & 0xFFFF;
    }

    private static int i32(byte[] b, int at) {
        return le(b).getInt(at);
    }

    private static long i64(byte[] b, int at) {
        return le(b).getLong(at);
    }

    private static void put8(byte[] b, int at, int v) {
        b[at] = (byte) v;
    }

    private static void put16(byte[] b, int at, int v) {
        le(b).putShort(at, (short) v);
    }

    private static void put32(byte[] b, int at, int v) {
        le(b).putInt(at, v);
    }

    private static String ascii(byte[] b, int at, int n) {
        return new String(b, at, n, StandardCharsets.US_ASCII);
    }

    /** CRC32C of {@code b[from, to)} with the four bytes at {@code field} read as zero. */
    private static int crcZeroed(byte[] b, int from, int to, int field) {
        byte[] copy = b.clone();
        Arrays.fill(copy, field, field + 4, (byte) 0);
        CRC32C c = new CRC32C();
        c.update(copy, from, to - from);
        return (int) c.getValue();
    }

    private static void refixRoot(byte[] b) {
        int l = i32(b, 8);
        if (l >= 16 && l <= b.length) {
            put32(b, 12, crcZeroed(b, 0, l, 12));
        }
    }

    private static void refixManifest(byte[] b) {
        refixRoot(b);
    }

    private static void refixPage(byte[] b, int at) {
        if (at >= 0 && at + 800 <= b.length) {
            put32(b, at + 28, crcZeroed(b, at, at + 800, at + 28));
        }
    }

    private static void refixRecord(byte[] b, int at) {
        if (at < 0 || at + 32 > b.length) {
            return;
        }
        long stored = i32(b, at + 8) & 0xFFFF_FFFFL;
        if (stored > b.length - at - 32) {
            return;
        }
        CRC32C c = new CRC32C();
        c.update(b, at, 28);
        c.update(b, at + 32, (int) stored);
        put32(b, at + 28, (int) c.getValue());
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    // ---- Fixtures ----

    private static byte[] sha(int seed) {
        byte[] h = new byte[32];
        for (int i = 0; i < 32; i++) {
            h[i] = (byte) (seed * 31 + i);
        }
        return h;
    }

    private static List<DictEntry> rootDicts() {
        return List.of(new DictEntry(1, 1, 32_768, 40_000, sha(1)), new DictEntry(7, 1, 1_000, 2_000_000_000, sha(2)));
    }

    private static RootBlock bricksRoot(List<DictEntry> dicts) {
        int p = 64;
        int[] off = new int[p];
        int[] crc = new int[p];
        int[] seq = new int[p];
        for (int i = 1; i < p; i++) {
            off[i] = 128 + 13 * i;
            crc[i] = 0x01020304 * i + 17;
            seq[i] = 100 + i;
        }
        return new RootBlock(0x1_0000_0007L, 0x2_0000_0009L, 1, 2, 4, GROUP, Le.magic("cube"), 3, 4, 1, 6, -3, 5, -7,
                16 << 20, 32 << 20, 5000, 321, off, crc, seq, dicts);
    }

    private static RootBlock tilesRoot() {
        int p = 16;
        int[] off = new int[p];
        int[] crc = new int[p];
        int[] seq = new int[p];
        for (int i = 0; i < p; i++) {
            off[i] = 200 + i;
            crc[i] = -i - 1;
            seq[i] = 5 * i;
        }
        return new RootBlock(2, 3, 0, 0, 0, GROUP, Le.magic("colm"), 2, 5, 2, 6, 11, 0, -12, 16 << 20, 32 << 20, 300,
                10, off, crc, seq, List.of());
    }

    private static IndexPage samplePage() {
        IndexPage.Builder b = IndexPage.empty(5, 1).edit();
        b.set(0, 130, 100, 0x11);
        b.set(17, 4000, 4096, 0x22);
        b.set(63, 128, 32, -1);
        return b.build(0x0A0B0C0D, 0x01020304);
    }

    private static Dictionary dict(int id) {
        byte[] b = new byte[64];
        put32(b, 0, 0xEC30A437);
        put32(b, 4, id);
        for (int i = 8; i < b.length; i++) {
            b[i] = (byte) i;
        }
        return Dictionary.of(b);
    }

    private static ManifestBlock sampleManifest() {
        return new ManifestBlock(3, GROUP, 0, 0, 0, 65_536, 0, "cubature:regions",
                List.of(StoreSpec.threeAxis("cubes", "cube"), StoreSpec.twoAxis("columns", "colm")),
                List.of(new DictEntry(0, 1, 32_768, 40_000, sha(3)), new DictEntry(0, 1, 16_384, 40_001, sha(4))));
    }

    private static final int REC_AT = 64;

    private static byte[] recordBytes(int codec, int dictSlot, int slot, byte[] payload, int raw, int seq, int epoch) {
        byte[] out = new byte[REC_AT + 32 + payload.length];
        RecordFormat.write(out, REC_AT, codec, dictSlot, slot, payload, 0, payload.length, raw, seq, epoch);
        return out;
    }

    private static byte[] samplePayload() {
        byte[] p = new byte[77];
        for (int i = 0; i < p.length; i++) {
            p[i] = (byte) (i * 7 + 3);
        }
        return p;
    }

    private static byte[] goodRecord() {
        return recordBytes(1, 1, 300, samplePayload(), 500, 42, 9);
    }

    private static DictionaryTable table() {
        return DictionaryTable.EMPTY.with(dict(40_000));
    }

    private static ReadResult.@Nullable Reason check(byte[] b) {
        return RecordFormat.check(b, REC_AT, 32 + 77, 300, 42, 9, 4096, 1000, table());
    }

    // ---- Root golden ----

    @Test
    void rootBricksGoldenBytes() {
        RootBlock root = bricksRoot(rootDicts());
        byte[] b = root.encode();
        int l = 128 + 12 * 64 + 44 * 2;
        assertEquals(984, l);
        assertEquals(1024, b.length);
        assertEquals("OSRT", ascii(b, 0, 4));
        assertEquals(1, u16(b, 4));
        assertEquals(0, u16(b, 6));
        assertEquals(l, i32(b, 8));
        assertEquals(crcZeroed(b, 0, l, 12), i32(b, 12));
        assertEquals(0x1_0000_0007L, i64(b, 16));
        assertEquals(0x2_0000_0009L, i64(b, 24));
        assertEquals(1, i64(b, 32));
        assertEquals(2, i64(b, 40));
        assertEquals(4, i64(b, 48));
        assertEquals(GROUP.getMostSignificantBits(), i64(b, 56));
        assertEquals(GROUP.getLeastSignificantBits(), i64(b, 64));
        assertEquals("cube", ascii(b, 72, 4));
        assertEquals(3, u8(b, 76));
        assertEquals(4, u8(b, 77));
        assertEquals(1, u8(b, 78));
        assertEquals(6, u8(b, 79));
        assertEquals(-3, i32(b, 80));
        assertEquals(5, i32(b, 84));
        assertEquals(-7, i32(b, 88));
        assertEquals(16 << 20, i32(b, 92));
        assertEquals(32 << 20, i32(b, 96));
        assertEquals(5000, i32(b, 100));
        assertEquals(321, i32(b, 104));
        assertEquals(64, u16(b, 108));
        assertEquals(2, u8(b, 110));
        for (int i = 111; i < 128; i++) {
            assertEquals(0, b[i], "reserved byte " + i);
        }
        for (int i = 0; i < 64; i++) {
            int at = 128 + 12 * i;
            assertEquals(i == 0 ? 0 : 128 + 13 * i, i32(b, at), "page offset " + i);
            assertEquals(i == 0 ? 0 : 0x01020304 * i + 17, i32(b, at + 4), "page crc " + i);
            assertEquals(i == 0 ? 0 : 100 + i, i32(b, at + 8), "page sequence " + i);
        }
        int d0 = 128 + 12 * 64;
        assertEquals(1, u8(b, d0));
        assertEquals(1, u8(b, d0 + 1));
        assertEquals(0, u16(b, d0 + 2));
        assertEquals(32_768, i32(b, d0 + 4));
        assertEquals(40_000, i32(b, d0 + 8));
        assertArrayEquals(sha(1), Arrays.copyOfRange(b, d0 + 12, d0 + 44));
        int d1 = d0 + 44;
        assertEquals(7, u8(b, d1));
        assertEquals(1, u8(b, d1 + 1));
        assertEquals(1_000, i32(b, d1 + 4));
        assertEquals(2_000_000_000, i32(b, d1 + 8));
        assertArrayEquals(sha(2), Arrays.copyOfRange(b, d1 + 12, d1 + 44));
        for (int i = l; i < b.length; i++) {
            assertEquals(0, b[i], "padding byte " + i);
        }
    }

    @Test
    void rootTilesGoldenBytes() {
        byte[] b = tilesRoot().encode();
        assertEquals(128 + 192, i32(b, 8));
        assertEquals(512, b.length);
        assertEquals(16, u16(b, 108));
        assertEquals(0, u8(b, 110));
        assertEquals("colm", ascii(b, 72, 4));
        assertEquals(2, u8(b, 76));
        assertEquals(5, u8(b, 77));
        assertEquals(2, u8(b, 78));
        assertEquals(11, i32(b, 80));
        assertEquals(0, i32(b, 84));
        assertEquals(-12, i32(b, 88));
        for (int i = 0; i < 16; i++) {
            assertEquals(200 + i, i32(b, 128 + 12 * i));
            assertEquals(-i - 1, i32(b, 128 + 12 * i + 4));
            assertEquals(5 * i, i32(b, 128 + 12 * i + 8));
        }
        assertEquals(crcZeroed(b, 0, 320, 12), i32(b, 12));
    }

    @Test
    void rootRoundTrips() throws FormatException {
        for (RootBlock root : List.of(bricksRoot(rootDicts()), bricksRoot(List.of()), tilesRoot())) {
            byte[] b = root.encode();
            RootBlock back = RootBlock.decode(b, b.length);
            assertEquals(root.sequence, back.sequence);
            assertEquals(root.epoch, back.epoch);
            assertEquals(root.incompat, back.incompat);
            assertEquals(root.roCompat, back.roCompat);
            assertEquals(root.compat, back.compat);
            assertEquals(root.group, back.group);
            assertEquals(root.kindTag, back.kindTag);
            assertEquals(root.axes, back.axes);
            assertEquals(root.shift, back.shift);
            assertEquals(root.layout, back.layout);
            assertEquals(root.unitLog2, back.unitLog2);
            assertEquals(root.rx, back.rx);
            assertEquals(root.ry, back.ry);
            assertEquals(root.rz, back.rz);
            assertEquals(root.maxRecordBytes, back.maxRecordBytes);
            assertEquals(root.maxRawBytes, back.maxRawBytes);
            assertEquals(root.dataEnd, back.dataEnd);
            assertEquals(root.live, back.live);
            assertEquals(root.pageCount(), back.pageCount());
            for (int i = 0; i < root.pageCount(); i++) {
                assertEquals(root.pageOffset(i), back.pageOffset(i));
                assertEquals(root.pageCrc(i), back.pageCrc(i));
                assertEquals(root.pageSequence(i), back.pageSequence(i));
            }
            assertEquals(root.dictionaries, back.dictionaries);
            assertArrayEquals(b, back.encode());
        }
    }

    @Test
    void rootSlotFollowsSequence() {
        assertEquals(1, bricksRoot(List.of()).slot());
        assertEquals(0, tilesRoot().slot());
    }

    private static byte[] rootBytes() {
        return bricksRoot(rootDicts()).encode();
    }

    private static void assertRootRefused(byte[] b, int available, String word) {
        FormatException e = assertThrows(FormatException.class, () -> RootBlock.decode(b, available));
        assertTrue(e.getMessage().contains(word), e.getMessage());
    }

    @Test
    void rootRefusals() {
        byte[] b = rootBytes();
        byte[] c = b.clone();
        c[0] = 'X';
        refixRoot(c);
        assertRootRefused(c, c.length, "magic");

        c = b.clone();
        put16(c, 4, 2);
        refixRoot(c);
        assertRootRefused(c, c.length, "major");

        c = Arrays.copyOf(b, 8192);
        put32(c, 8, 4097);
        refixRoot(c);
        assertRootRefused(c, c.length, "length");

        c = b.clone();
        put32(c, 8, 128 + 12 * 64 + 44 * 2 + 1);
        refixRoot(c);
        assertRootRefused(c, c.length, "tables");

        c = b.clone();
        put32(c, 8, 128 + 12 * 64 + 44);
        refixRoot(c);
        assertRootRefused(c, c.length, "tables");

        c = b.clone();
        put8(c, 300, c[300] ^ 1);
        assertRootRefused(c, c.length, "checksum");

        c = b.clone();
        put16(c, 108, 16);
        refixRoot(c);
        assertRootRefused(c, c.length, "page count");

        c = b.clone();
        put8(c, 78, 9);
        refixRoot(c);
        assertRootRefused(c, c.length, "layout");

        c = b.clone();
        put8(c, 110, 33);
        refixRoot(c);
        assertRootRefused(c, c.length, "dictionaries");

        c = b.clone();
        put8(c, 128 + 768, 0);
        refixRoot(c);
        assertRootRefused(c, c.length, "dictionary slot");

        c = b.clone();
        put8(c, 128 + 768 + 44, 1);
        refixRoot(c);
        assertRootRefused(c, c.length, "dictionary slot");

        c = b.clone();
        put8(c, 128 + 768 + 1, 2);
        refixRoot(c);
        assertRootRefused(c, c.length, "kind");

        c = b.clone();
        put32(c, 128 + 12 * 3, 127);
        refixRoot(c);
        assertRootRefused(c, c.length, "root slots");

        c = b.clone();
        put32(c, 128 + 12 * 3, 1);
        refixRoot(c);
        assertRootRefused(c, c.length, "root slots");

        c = b.clone();
        put32(c, 16, 0);
        put32(c, 20, 0);
        refixRoot(c);
        assertRootRefused(c, c.length, "sequence");

        assertRootRefused(b, 127, "short");
        assertRootRefused(b, b.length + 1, "short");
        assertRootRefused(b, 900, "length");
    }

    @Test
    void rootAcceptsPageOffsetsAtTheEdges() throws FormatException {
        byte[] c = rootBytes();
        put32(c, 128, 128);
        put32(c, 128 + 12, 0);
        refixRoot(c);
        RootBlock r = RootBlock.decode(c, c.length);
        assertEquals(128, r.pageOffset(0));
        assertEquals(0, r.pageOffset(1));
    }

    // ---- Index page golden ----

    @Test
    void indexPageGoldenBytes() {
        byte[] b = samplePage().encode();
        assertEquals(800, b.length);
        assertEquals("OSIX", ascii(b, 0, 4));
        assertEquals(5, u16(b, 4));
        assertEquals(1, u16(b, 6));
        assertEquals(0x0A0B0C0D, i32(b, 8));
        assertEquals(0x01020304, i32(b, 12));
        assertEquals(3, i32(b, 16));
        for (int i = 20; i < 28; i++) {
            assertEquals(0, b[i], "reserved byte " + i);
        }
        assertEquals(crcZeroed(b, 0, 800, 28), i32(b, 28));
        for (int i = 0; i < 64; i++) {
            int at = 32 + 12 * i;
            int off = i == 0 ? 130 : i == 17 ? 4000 : i == 63 ? 128 : 0;
            int len = i == 0 ? 100 : i == 17 ? 4096 : i == 63 ? 32 : 0;
            int seq = i == 0 ? 0x11 : i == 17 ? 0x22 : i == 63 ? -1 : 0;
            assertEquals(off, i32(b, at), "offset " + i);
            assertEquals(len, i32(b, at + 4), "length " + i);
            assertEquals(seq, i32(b, at + 8), "sequence " + i);
        }
        assertEquals(32 + 12 * 64, b.length);
    }

    @Test
    void indexPageRoundTrips() throws FormatException {
        IndexPage page = samplePage();
        byte[] b = page.encode();
        byte[] padded = new byte[832 + 13];
        System.arraycopy(b, 0, padded, 13, b.length);
        for (IndexPage back : List.of(IndexPage.decode(b, 0), IndexPage.decode(padded, 13))) {
            assertEquals(5, back.number);
            assertEquals(1, back.layout);
            assertEquals(0x0A0B0C0D, back.sequence);
            assertEquals(0x01020304, back.epoch);
            assertEquals(3, back.live);
            for (int i = 0; i < 64; i++) {
                assertEquals(page.offset(i), back.offset(i));
                assertEquals(page.length(i), back.length(i));
                assertEquals(page.recordSequence(i), back.recordSequence(i));
            }
            assertArrayEquals(b, back.encode());
        }
        assertEquals(13, Format.PAGE_UNITS);
        assertEquals(i32(b, 28), IndexPage.storedCrc(b, 0));
    }

    private static void assertPageRefused(byte[] b, String word) {
        FormatException e = assertThrows(FormatException.class, () -> IndexPage.decode(b, 0));
        assertTrue(e.getMessage().contains(word), e.getMessage());
    }

    @Test
    void indexPageRefusals() {
        byte[] b = samplePage().encode();
        byte[] c = b.clone();
        c[3] = 'Y';
        refixPage(c, 0);
        assertPageRefused(c, "magic");

        c = b.clone();
        put8(c, 100, c[100] ^ 0x10);
        assertPageRefused(c, "checksum");

        c = b.clone();
        put32(c, 16, 4);
        refixPage(c, 0);
        assertPageRefused(c, "live");

        c = b.clone();
        put32(c, 32 + 12 + 4, 40);
        refixPage(c, 0);
        assertPageRefused(c, "empty");

        c = b.clone();
        put32(c, 32 + 12 + 8, 5);
        refixPage(c, 0);
        assertPageRefused(c, "empty");

        c = b.clone();
        put32(c, 32, 127);
        refixPage(c, 0);
        assertPageRefused(c, "shape");

        c = b.clone();
        put32(c, 32, 0);
        put32(c, 16, 2);
        put32(c, 32 + 4, 0);
        put32(c, 32 + 8, 0);
        refixPage(c, 0);
        assertNotNull(assertDecodes(c));

        c = b.clone();
        put32(c, 32 + 4, 31);
        refixPage(c, 0);
        assertPageRefused(c, "shape");

        byte[] none = IndexPage.empty(2, 1).encode();
        assertPageRefused(none, "no entries");

        assertPageRefused(Arrays.copyOf(b, 799), "short");
        assertThrows(FormatException.class, () -> IndexPage.decode(b, -1));
        assertThrows(FormatException.class, () -> IndexPage.decode(b, 1));
    }

    private static IndexPage assertDecodes(byte[] b) {
        try {
            return IndexPage.decode(b, 0);
        } catch (FormatException e) {
            throw new AssertionError(e);
        }
    }

    // ---- Record ----

    @Test
    void recordGoldenBytes() {
        byte[] payload = samplePayload();
        byte[] b = recordBytes(1, 3, 0x1234, payload, 0x00ABCDEF, 0x7BCDEF01, -5);
        int at = REC_AT;
        assertEquals("OSRC", ascii(b, at, 4));
        assertEquals(1, u8(b, at + 4));
        assertEquals(3, u8(b, at + 5));
        assertEquals(0x1234, u16(b, at + 6));
        assertEquals(77, i32(b, at + 8));
        assertEquals(0x00ABCDEF, i32(b, at + 12));
        assertEquals(0x7BCDEF01, i32(b, at + 16));
        assertEquals(-5, i32(b, at + 20));
        assertEquals(0, i32(b, at + 24));
        CRC32C c = new CRC32C();
        c.update(b, at, 28);
        c.update(payload, 0, payload.length);
        assertEquals((int) c.getValue(), i32(b, at + 28));
        assertArrayEquals(payload, Arrays.copyOfRange(b, at + 32, at + 32 + 77));
        for (int i = 0; i < at; i++) {
            assertEquals(0, b[i], "bytes before the record are untouched");
        }
    }

    @Test
    void recordWriteCopiesTheRequestedPayloadSlice() {
        byte[] src = new byte[20];
        for (int i = 0; i < src.length; i++) {
            src[i] = (byte) (i + 1);
        }
        byte[] out = new byte[64];
        RecordFormat.write(out, 0, 0, 0, 7, src, 5, 10, 10, 1, 1);
        assertEquals(10, i32(out, 8));
        assertArrayEquals(Arrays.copyOfRange(src, 5, 15), Arrays.copyOfRange(out, 32, 42));
        assertEquals(64, RecordFormat.paddedLength(10));
        assertEquals(64, RecordFormat.paddedLength(32));
        assertEquals(128, RecordFormat.paddedLength(33));
        assertEquals(64, RecordFormat.paddedLength(0));
    }

    @Test
    void recordCheckAcceptsAGoodRecordAndNamesEachFailure() {
        byte[] good = goodRecord();
        assertNull(check(good));
        assertNull(RecordFormat.check(good, REC_AT, 32 + 77, 300, 42, null, 4096, 1000, table()));

        byte[] c = good.clone();
        c[REC_AT + 1] = 'X';
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.BAD_MAGIC, check(c));

        c = good.clone();
        put8(c, REC_AT + 40, c[REC_AT + 40] ^ 1);
        assertEquals(ReadResult.Reason.BAD_CHECKSUM, check(c));

        c = good.clone();
        put16(c, REC_AT + 6, 301);
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.WRONG_SLOT, check(c));

        c = good.clone();
        put32(c, REC_AT + 16, 43);
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.WRONG_SEQUENCE, check(c));

        c = good.clone();
        put32(c, REC_AT + 20, 10);
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.WRONG_EPOCH, check(c));
        assertNull(RecordFormat.check(c, REC_AT, 32 + 77, 300, 42, null, 4096, 1000, table()));

        c = good.clone();
        put32(c, REC_AT + 8, 76);
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.BAD_LENGTH, check(c));
        assertEquals(ReadResult.Reason.BAD_LENGTH,
                RecordFormat.check(good, REC_AT, 32 + 76, 300, 42, 9, 4096, 1000, table()));
        assertEquals(ReadResult.Reason.BAD_LENGTH,
                RecordFormat.check(good, REC_AT, 31, 300, 42, 9, 4096, 1000, table()));
        assertEquals(ReadResult.Reason.BAD_LENGTH,
                RecordFormat.check(good, REC_AT, 32 + 78, 300, 42, 9, 4096, 1000, table()));

        // Stored over max - 32: 77 stored bytes against a 108-byte record limit.
        assertEquals(ReadResult.Reason.TOO_LARGE,
                RecordFormat.check(good, REC_AT, 32 + 77, 300, 42, 9, 108, 1000, table()));
        assertNull(RecordFormat.check(good, REC_AT, 32 + 77, 300, 42, 9, 109, 1000, table()));
        assertEquals(ReadResult.Reason.TOO_LARGE,
                RecordFormat.check(good, REC_AT, 32 + 77, 300, 42, 9, 4096, 499, table()));
        assertNull(RecordFormat.check(good, REC_AT, 32 + 77, 300, 42, 9, 4096, 500, table()));

        c = recordBytes(3, 1, 300, samplePayload(), 500, 42, 9);
        assertEquals(ReadResult.Reason.UNKNOWN_CODEC, check(c));

        c = recordBytes(1, 2, 300, samplePayload(), 500, 42, 9);
        assertEquals(ReadResult.Reason.UNKNOWN_DICTIONARY, check(c));
        c = recordBytes(1, 255, 300, samplePayload(), 500, 42, 9);
        assertEquals(ReadResult.Reason.UNKNOWN_DICTIONARY, check(c));
        c = recordBytes(1, 0, 300, samplePayload(), 500, 42, 9);
        assertNull(check(c));

        c = good.clone();
        put32(c, REC_AT + 24, 1);
        refixRecord(c, REC_AT);
        assertEquals(ReadResult.Reason.BAD_FLAGS, check(c));

        c = recordBytes(0, 0, 300, samplePayload(), 78, 42, 9);
        assertEquals(ReadResult.Reason.BAD_LENGTH, check(c));
        c = recordBytes(0, 0, 300, samplePayload(), 77, 42, 9);
        assertNull(check(c));
        c = recordBytes(2, 0, 300, samplePayload(), 900, 42, 9);
        assertNull(check(c));
    }

    // ---- Manifest and store descriptor ----

    @Test
    void manifestGoldenBytes() {
        byte[] b = sampleManifest().encode();
        int l = 160 + 32 * 2 + 44 * 2;
        assertEquals(312, l);
        assertEquals(512, b.length);
        assertEquals("OSMF", ascii(b, 0, 4));
        assertEquals(1, u16(b, 4));
        assertEquals(0, u16(b, 6));
        assertEquals(l, i32(b, 8));
        assertEquals(crcZeroed(b, 0, l, 12), i32(b, 12));
        assertEquals(3, i64(b, 16));
        assertEquals(GROUP.getMostSignificantBits(), i64(b, 24));
        assertEquals(GROUP.getLeastSignificantBits(), i64(b, 32));
        assertEquals(0, i64(b, 40));
        assertEquals(0, i64(b, 48));
        assertEquals(0, i64(b, 56));
        assertEquals(65_536, i64(b, 64));
        assertEquals(0, i64(b, 72));
        assertEquals(16, u8(b, 80));
        assertEquals("cubature:regions", ascii(b, 81, 16));
        for (int i = 97; i < 144; i++) {
            assertEquals(0, b[i], "owner padding " + i);
        }
        assertEquals(2, u8(b, 144));
        assertEquals(2, u8(b, 145));
        for (int i = 146; i < 160; i++) {
            assertEquals(0, b[i], "reserved byte " + i);
        }
        assertDescriptor(b, 160, "cubes", "cube", 3, 4, 1);
        assertDescriptor(b, 192, "columns", "colm", 2, 5, 2);
        int d0 = 224;
        assertEquals(0, u8(b, d0));
        assertEquals(1, u8(b, d0 + 1));
        assertEquals(0, u16(b, d0 + 2));
        assertEquals(32_768, i32(b, d0 + 4));
        assertEquals(40_000, i32(b, d0 + 8));
        assertArrayEquals(sha(3), Arrays.copyOfRange(b, d0 + 12, d0 + 44));
        int d1 = d0 + 44;
        assertEquals(0, u8(b, d1));
        assertEquals(16_384, i32(b, d1 + 4));
        assertEquals(40_001, i32(b, d1 + 8));
        assertArrayEquals(sha(4), Arrays.copyOfRange(b, d1 + 12, d1 + 44));
        for (int i = l; i < b.length; i++) {
            assertEquals(0, b[i], "padding byte " + i);
        }
    }

    private static void assertDescriptor(byte[] b, int at, String name, String tag, int axes, int shift, int layout) {
        assertEquals(name, ascii(b, at, name.length()));
        for (int i = at + name.length(); i < at + 16; i++) {
            assertEquals(0, b[i], "name padding " + i);
        }
        assertEquals(tag, ascii(b, at + 16, 4));
        assertEquals(axes, u8(b, at + 20));
        assertEquals(shift, u8(b, at + 21));
        assertEquals(layout, u8(b, at + 22));
        assertEquals(6, u8(b, at + 23));
        assertEquals(16 << 20, i32(b, at + 24));
        assertEquals(32 << 20, i32(b, at + 28));
    }

    @Test
    void storeDescriptorBytesAndRoundTrip() throws FormatException {
        byte[] b = new byte[64];
        Arrays.fill(b, (byte) 0x55);
        StoreSpec spec = StoreSpec.threeAxis("a-long_name0123", "cube");
        spec.writeDescriptor(b, 8);
        Arrays.fill(b, 8 + 15, 8 + 16, (byte) 0);
        assertDescriptor(b, 8, "a-long_name0123", "cube", 3, 4, 1);
        assertEquals(0x55, u8(b, 7));
        assertEquals(0x55, u8(b, 8 + 32));
        assertEquals(spec, StoreSpec.readDescriptor(b, 8));

        // A name of the full 16 characters fills the field with no terminator.
        byte[] full = new byte[32];
        StoreSpec sixteen = StoreSpec.twoAxis("0123456789abcdef", "colm");
        sixteen.writeDescriptor(full, 0);
        assertEquals("0123456789abcdef", ascii(full, 0, 16));
        assertDescriptor(full, 0, "0123456789abcdef", "colm", 2, 5, 2);
        assertEquals(sixteen, StoreSpec.readDescriptor(full, 0));
    }

    @Test
    void storeDescriptorRefusals() {
        byte[] b = new byte[32];
        StoreSpec.threeAxis("cubes", "cube").writeDescriptor(b, 0);
        byte[] c = b.clone();
        put8(c, 10, 'x');
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(c, 0));
        byte[] unit = b.clone();
        put8(unit, 23, 7);
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(unit, 0));
        byte[] limits = b.clone();
        put32(limits, 24, 1 << 20);
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(limits, 0));
        byte[] layout = b.clone();
        put8(layout, 22, 2);
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(layout, 0));
        byte[] name = b.clone();
        put8(name, 0, 'C');
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(name, 0));
        byte[] empty = b.clone();
        put8(empty, 0, 0);
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(empty, 0));
        byte[] tag = b.clone();
        put8(tag, 16, 0xC3);
        assertThrows(FormatException.class, () -> StoreSpec.readDescriptor(tag, 0));
    }

    @Test
    void manifestRoundTrips() throws FormatException {
        for (ManifestBlock m : List.of(sampleManifest(),
                new ManifestBlock(1, GROUP, 1, 2, 3, 5, 6, "", List.of(), List.of()),
                new ManifestBlock(8, GROUP, 0, 0, 0, 1L << 40, 0, "r\u00e9gions \u2603",
                        List.of(StoreSpec.threeAxis("cubes", "cube")), List.of()),
                new ManifestBlock(9, GROUP, 0, 0, 0, 1, 0, "x".repeat(63), List.of(), List.of()))) {
            byte[] b = m.encode();
            ManifestBlock back = ManifestBlock.decode(b, b.length);
            assertEquals(m, back);
            assertArrayEquals(b, back.encode());
            assertEquals(m.sequence() & 1, m.slot());
        }
        assertThrows(IllegalArgumentException.class,
                () -> new ManifestBlock(1, GROUP, 0, 0, 0, 1, 0, "x".repeat(64), List.of(), List.of()));
    }

    private static void assertManifestRefused(byte[] b, int available, String word) {
        FormatException e = assertThrows(FormatException.class, () -> ManifestBlock.decode(b, available));
        assertTrue(e.getMessage().contains(word), e.getMessage());
    }

    @Test
    void manifestRefusals() {
        byte[] b = sampleManifest().encode();
        byte[] c = b.clone();
        c[2] = 'Z';
        refixManifest(c);
        assertManifestRefused(c, c.length, "magic");

        c = b.clone();
        put16(c, 4, 2);
        refixManifest(c);
        assertManifestRefused(c, c.length, "major");

        c = Arrays.copyOf(b, 8192);
        put32(c, 8, 4097);
        refixManifest(c);
        assertManifestRefused(c, c.length, "length");

        c = b.clone();
        put32(c, 8, 159);
        refixManifest(c);
        assertManifestRefused(c, c.length, "length");

        c = b.clone();
        put32(c, 8, 311);
        refixManifest(c);
        assertManifestRefused(c, c.length, "tables");

        c = b.clone();
        put8(c, 200, c[200] ^ 4);
        assertManifestRefused(c, c.length, "checksum");

        c = b.clone();
        put8(c, 144, 9);
        refixManifest(c);
        assertManifestRefused(c, c.length, "too many");

        c = b.clone();
        put8(c, 145, 33);
        refixManifest(c);
        assertManifestRefused(c, c.length, "too many");

        c = b.clone();
        put8(c, 80, 64);
        refixManifest(c);
        assertManifestRefused(c, c.length, "owner");

        c = b.clone();
        put8(c, 80, 2);
        put8(c, 81, 0xC3);
        put8(c, 82, 0x28);
        refixManifest(c);
        assertManifestRefused(c, c.length, "UTF-8");

        c = b.clone();
        put8(c, 80, 1);
        put8(c, 81, 0xFF);
        refixManifest(c);
        assertManifestRefused(c, c.length, "UTF-8");

        c = b.clone();
        put8(c, 224, 1);
        refixManifest(c);
        assertManifestRefused(c, c.length, "dictionary");

        c = b.clone();
        put8(c, 225, 2);
        refixManifest(c);
        assertManifestRefused(c, c.length, "dictionary");

        c = b.clone();
        put8(c, 160 + 23, 5);
        refixManifest(c);
        assertManifestRefused(c, c.length, "unit");

        assertManifestRefused(b, 159, "short");
        assertManifestRefused(b, b.length + 1, "short");
        assertManifestRefused(b, 300, "length");

        byte[] twice = new ManifestBlock(3, GROUP, 0, 0, 0, 1, 0, "o",
                List.of(StoreSpec.threeAxis("cubes", "cube"), StoreSpec.twoAxis("cubes", "colm")), List.of())
                .encode();
        assertManifestRefused(twice, twice.length, "twice");
    }

    // ---- Index layouts ----

    @Test
    void indexLayoutIsABijectionOverAllSlots() {
        for (IndexLayout layout : IndexLayout.values()) {
            int slots = layout.slots();
            assertEquals(layout.pages * 64, slots);
            boolean[] seen = new boolean[layout.pages * 64];
            for (int s = 0; s < slots; s++) {
                int p = layout.page(s);
                int e = layout.entry(s);
                assertTrue(p >= 0 && p < layout.pages, layout + " page " + p + " of slot " + s);
                assertTrue(e >= 0 && e < 64, layout + " entry " + e + " of slot " + s);
                assertTrue(!seen[p * 64 + e], layout + " slot " + s + " collides");
                seen[p * 64 + e] = true;
                assertEquals(s, layout.slotOf(p, e));
            }
            for (int i = 0; i < seen.length; i++) {
                assertTrue(seen[i], layout + " (page, entry) " + i + " has no slot");
            }
            for (int p = 0; p < layout.pages; p++) {
                for (int e = 0; e < 64; e++) {
                    int s = layout.slotOf(p, e);
                    assertTrue(s >= 0 && s < slots);
                    assertEquals(p, layout.page(s));
                    assertEquals(e, layout.entry(s));
                }
            }
        }
    }

    @Test
    void indexLayoutFollowsTheSpecFormulas() {
        IndexLayout bricks = IndexLayout.BRICKS;
        for (int x = 0; x < 16; x++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    int slot = x << 8 | y << 4 | z;
                    assertEquals(slot, bricks.slot(x, y, z));
                    assertEquals((x >> 2) << 4 | (y >> 2) << 2 | z >> 2, bricks.page(slot));
                    assertEquals((x & 3) << 4 | (y & 3) << 2 | z & 3, bricks.entry(slot));
                }
            }
        }
        IndexLayout tiles = IndexLayout.TILES;
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 32; z++) {
                int slot = x << 5 | z;
                assertEquals(slot, tiles.slot(x, 0, z));
                assertEquals((x >> 3) << 2 | z >> 3, tiles.page(slot));
                assertEquals((x & 7) << 3 | z & 7, tiles.entry(slot));
            }
        }
    }

    @Test
    void indexLayoutHandComputedExamples() throws FormatException {
        IndexLayout bricks = IndexLayout.BRICKS;
        assertEquals(1383, bricks.slot(5, 6, 7));
        assertEquals((5 << 8) | (6 << 4) | 7, 1383);
        assertEquals(21, bricks.page(1383));
        assertEquals(27, bricks.entry(1383));
        assertEquals(1383, bricks.slotOf(21, 27));
        assertEquals(0, bricks.page(0));
        assertEquals(0, bricks.entry(0));
        assertEquals(63, bricks.page(4095));
        assertEquals(63, bricks.entry(4095));
        assertEquals(1 << 4, bricks.page(4 << 8));
        assertEquals(0, bricks.entry(4 << 8));

        IndexLayout tiles = IndexLayout.TILES;
        assertEquals(438, tiles.slot(13, 0, 22));
        assertEquals(6, tiles.page(438));
        assertEquals(46, tiles.entry(438));
        assertEquals(438, tiles.slotOf(6, 46));
        assertEquals(15, tiles.page(1023));
        assertEquals(63, tiles.entry(1023));

        assertEquals(IndexLayout.BRICKS, IndexLayout.byId(1));
        assertEquals(IndexLayout.TILES, IndexLayout.byId(2));
        assertEquals(64, IndexLayout.BRICKS.pages);
        assertEquals(16, IndexLayout.TILES.pages);
        assertThrows(FormatException.class, () -> IndexLayout.byId(0));
        assertThrows(FormatException.class, () -> IndexLayout.byId(3));
    }

    // ---- Fuzz ----

    @FunctionalInterface
    private interface Call {
        void run() throws Exception;
    }

    /** Runs {@code call}; returns true when it accepted the input, false on FormatException, and fails otherwise. */
    private static boolean onlyFormatException(byte[] input, String what, Call call) {
        try {
            call.run();
            return true;
        } catch (FormatException e) {
            return false;
        } catch (Throwable t) {
            return fail(what + " threw " + t + " on input " + hex(input), t);
        }
    }

    private static int pos(Random r, int len, int hot) {
        return r.nextInt(4) != 0 ? r.nextInt(Math.min(hot, len)) : r.nextInt(len);
    }

    private static final int[] INTERESTING = {0, 1, 2, 31, 32, 33, 63, 64, 65, 127, 128, 129, 255, 256, 800, 1023,
        1024, 4095, 4096, 4097, 0x7FFF, 0x8000, 0xFFFF, 0x10000, 0x7FFFFFFF, 0x80000000, -1, -2};

    private static byte[] mutate(Random r, byte[] base, int hot) {
        byte[] b = base.clone();
        int n = 1 + r.nextInt(4);
        for (int i = 0; i < n; i++) {
            int at = pos(r, b.length, hot);
            switch (r.nextInt(6)) {
                case 0 -> b[at] ^= (byte) (1 << r.nextInt(8));
                case 1 -> b[at] = (byte) r.nextInt(256);
                case 2 -> {
                    if (at + 4 <= b.length) {
                        put32(b, at, r.nextBoolean() ? INTERESTING[r.nextInt(INTERESTING.length)] : r.nextInt());
                    }
                }
                case 3 -> {
                    if (at + 2 <= b.length) {
                        put16(b, at, INTERESTING[r.nextInt(INTERESTING.length)]);
                    }
                }
                case 4 -> {
                    int end = Math.min(b.length, at + 1 + r.nextInt(48));
                    Arrays.fill(b, at, end, r.nextBoolean() ? (byte) 0 : (byte) 0xFF);
                }
                default -> {
                    int end = Math.min(b.length, at + 1 + r.nextInt(16));
                    for (int k = at; k < end; k++) {
                        b[k] = (byte) r.nextInt(256);
                    }
                }
            }
        }
        return b;
    }

    private static byte[] maybeTruncate(Random r, byte[] b) {
        return r.nextInt(8) == 0 ? Arrays.copyOf(b, r.nextInt(b.length + 1)) : b;
    }

    @Test
    void fuzzRootDecoderThrowsOnlyFormatException() {
        Random r = new Random(0x5EED_0001L);
        List<byte[]> bases = List.of(bricksRoot(rootDicts()).encode(), bricksRoot(List.of()).encode(),
                tilesRoot().encode());
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < FUZZ_ITERATIONS; i++) {
            byte[] b = mutate(r, bases.get(r.nextInt(bases.size())), 128);
            if (r.nextBoolean()) {
                refixRoot(b);
            }
            byte[] in = maybeTruncate(r, b);
            int available = r.nextInt(16) == 0 ? r.nextInt(in.length + 1) : in.length;
            if (onlyFormatException(in, "RootBlock.decode(" + available + ")", () -> RootBlock.decode(in, available))) {
                accepted++;
            } else {
                refused++;
            }
        }
        assertTrue(accepted > 100, "the fuzz must reach accepted roots, got " + accepted);
        assertTrue(refused > 100, "the fuzz must reach refusals, got " + refused);
    }

    @Test
    void fuzzIndexPageDecoderThrowsOnlyFormatException() {
        Random r = new Random(0x5EED_0002L);
        List<byte[]> bases = List.of(samplePage().encode(), fullPage());
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < FUZZ_ITERATIONS; i++) {
            byte[] b = mutate(r, bases.get(r.nextInt(bases.size())), 64);
            if (r.nextBoolean()) {
                refixPage(b, 0);
            }
            byte[] in = maybeTruncate(r, b);
            int at = r.nextInt(4) == 0 ? r.nextInt(40) - 8 : 0;
            if (onlyFormatException(in, "IndexPage.decode(" + at + ")", () -> IndexPage.decode(in, at))) {
                accepted++;
            } else {
                refused++;
            }
        }
        assertTrue(accepted > 100, "the fuzz must reach accepted pages, got " + accepted);
        assertTrue(refused > 100, "the fuzz must reach refusals, got " + refused);
    }

    private static byte[] fullPage() {
        IndexPage.Builder b = IndexPage.empty(9, 2).edit();
        for (int i = 0; i < 64; i++) {
            b.set(i, 128 + 2 * i, 32 + i, i);
        }
        return b.build(77, 78).encode();
    }

    @Test
    void fuzzManifestDecoderThrowsOnlyFormatException() {
        Random r = new Random(0x5EED_0003L);
        List<byte[]> bases = new ArrayList<>();
        bases.add(sampleManifest().encode());
        bases.add(new ManifestBlock(1, GROUP, 0, 0, 0, 1, 0, "", List.of(), List.of()).encode());
        bases.add(new ManifestBlock(4, GROUP, 0, 0, 0, 1, 0, "r\u00e9gions",
                List.of(StoreSpec.threeAxis("cubes", "cube")), List.of(new DictEntry(0, 1, 9, 40_000, sha(9))))
                .encode());
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < FUZZ_ITERATIONS; i++) {
            byte[] b = mutate(r, bases.get(r.nextInt(bases.size())), 256);
            if (r.nextBoolean()) {
                refixManifest(b);
            }
            byte[] in = maybeTruncate(r, b);
            int available = r.nextInt(16) == 0 ? r.nextInt(in.length + 1) : in.length;
            if (onlyFormatException(in, "ManifestBlock.decode(" + available + ")",
                    () -> ManifestBlock.decode(in, available))) {
                accepted++;
            } else {
                refused++;
            }
        }
        assertTrue(accepted > 100, "the fuzz must reach accepted manifests, got " + accepted);
        assertTrue(refused > 100, "the fuzz must reach refusals, got " + refused);
    }

    private static byte[] fromRecord(byte[] withPrefix) {
        return Arrays.copyOfRange(withPrefix, REC_AT, withPrefix.length);
    }

    @Test
    void fuzzRecordCheckNeverThrows() {
        Random r = new Random(0x5EED_0004L);
        List<byte[]> bases = List.of(fromRecord(goodRecord()),
                fromRecord(recordBytes(0, 0, 5, new byte[0], 0, 1, 1)),
                fromRecord(recordBytes(2, 1, 4095, new byte[300], 100_000, -1, -1)));
        DictionaryTable dicts = table();
        int accepted = 0;
        int refused = 0;
        for (int i = 0; i < FUZZ_ITERATIONS; i++) {
            byte[] b = mutate(r, bases.get(r.nextInt(bases.size())), 64);
            if (r.nextBoolean()) {
                refixRecord(b, 0);
            }
            byte[] in = maybeTruncate(r, b);
            int at = r.nextInt(8) == 0 ? r.nextInt(in.length + 40) - 8 : 0;
            int length = r.nextInt(4) == 0 ? INTERESTING[r.nextInt(INTERESTING.length)] : 32 + (i32(b, 8) & 0xFFFF);
            int slot = r.nextInt(3) == 0 ? r.nextInt(4096) : u16(b, 6);
            int sequence = r.nextInt(3) == 0 ? r.nextInt() : i32(b, 16);
            Integer epoch = r.nextInt(3) == 0 ? null : Integer.valueOf(r.nextInt(3) == 0 ? r.nextInt() : i32(b, 20));
            int maxRecord = r.nextInt(4) == 0 ? r.nextInt(1 << 12) : 16 << 20;
            int maxRaw = r.nextInt(4) == 0 ? r.nextInt(1 << 12) : 32 << 20;
            ReadResult.Reason reason;
            try {
                reason = RecordFormat.check(in, at, length, slot, sequence, epoch, maxRecord, maxRaw, dicts);
            } catch (Throwable t) {
                fail("RecordFormat.check threw " + t + " for at " + at + " length " + length + " on " + hex(in), t);
                return;
            }
            if (reason == null) {
                accepted++;
            } else {
                refused++;
            }
        }
        assertTrue(accepted > 50, "the fuzz must reach accepted records, got " + accepted);
        assertTrue(refused > 100, "the fuzz must reach refusals, got " + refused);
    }
}
