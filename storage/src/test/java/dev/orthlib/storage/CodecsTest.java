package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import org.junit.jupiter.api.Test;

/**
 * Codecs 0 and 1 (stored, and raw deflate with a preset dictionary): the stored fallback, exact-length decoding, the
 * preset gotcha of raw deflate, codec 2 dispatch, dictionary identity and the decode limits.
 */
class CodecsTest {
    private static final String[] WORDS = {"stone", "dirt", "grass", "oak_log", "minecraft:", "cobblestone", "sand",
        "gravel", "water", "lava", "Palette", "BlockStates", "SkyLight", "BlockLight", "Sections", "xPos", "zPos",
        "yPos", "Biomes", "HeightMap", "Entities", "TileEntities", "Data", "Add", "Y", "id", "Count", "Damage"};
    private static final int LIMIT = Format.MAX_RAW_BYTES;

    private static byte[] text(long seed, int length) {
        Random r = new Random(seed);
        StringBuilder sb = new StringBuilder(length + 16);
        while (sb.length() < length) {
            sb.append(WORDS[r.nextInt(WORDS.length)]).append(r.nextInt(8) == 0 ? "\n" : " ");
        }
        return sb.substring(0, length).getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] random(long seed, int length) {
        byte[] b = new byte[length];
        new Random(seed).nextBytes(b);
        return b;
    }

    /** Dictionary bytes: the zstd magic and an id, then about {@code content} bytes of pseudo-text. */
    private static byte[] dictBytes(int id, int content, long seed) {
        byte[] body = text(seed, content);
        byte[] b = new byte[8 + body.length];
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 0xEC30A437).putInt(4, id);
        System.arraycopy(body, 0, b, 8, body.length);
        return b;
    }

    private static final byte[] DICT_BYTES = dictBytes(40_000, 20 * 1024, 11);
    private static final Dictionary DICT = Dictionary.of(DICT_BYTES);

    /** A value that a preset dictionary helps: a slice of the dictionary's own content. */
    private static byte[] dictSlice(int from, int length) {
        return Arrays.copyOfRange(DICT_BYTES, from, from + length);
    }

    private static DecodeLimits limits(int raw) {
        return new DecodeLimits(raw, LIMIT);
    }

    private static byte[] used(Codecs.Encoded e) {
        return Arrays.copyOf(e.payload(), e.payloadLength());
    }

    private static byte[] roundTrip(Codecs.Encoder enc, byte[] raw, Dictionary dict, int expectedCodec)
            throws Exception {
        Codecs.Encoded e = enc.encode(raw, dict);
        assertEquals(expectedCodec, e.codec());
        assertEquals(raw.length, e.rawLength());
        byte[] back = Codecs.decode(e.codec(), e.payload(), 0, e.payloadLength(), e.dictionary(), limits(raw.length),
                null);
        assertArrayEquals(raw, back);
        return used(e);
    }

    // ---- Dictionary ----

    @Test
    void dictionaryRefusesBadMagicIdAndLength() {
        byte[] ok = dictBytes(40_000, 100, 1);
        Dictionary.of(ok);

        byte[] magic = ok.clone();
        magic[0] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> Dictionary.of(magic));
        assertThrows(IllegalArgumentException.class, () -> Dictionary.of(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> Dictionary.of(Arrays.copyOf(ok, 7)));

        for (long id : new long[] {0, 1, 32_767, 0x8000_0000L, 0x8000_0001L, 0xFFFF_FFFFL}) {
            byte[] b = ok.clone();
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(4, (int) id);
            assertThrows(IllegalArgumentException.class, () -> Dictionary.of(b), "id " + id);
        }
        for (long id : new long[] {32_768, 32_769, 40_000, 0x7FFF_FFFFL}) {
            byte[] b = ok.clone();
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(4, (int) id);
            assertEquals(id, Dictionary.of(b).id(), "id " + id);
        }
        assertEquals(0xEC30A437, Dictionary.MAGIC);
        assertEquals(32_768, Dictionary.MIN_PRIVATE_ID);
    }

    @Test
    void dictionaryIdentityAndCopies() throws NoSuchAlgorithmException {
        assertEquals(40_000, DICT.id());
        assertEquals(DICT_BYTES.length, DICT.length());
        assertArrayEquals(DICT_BYTES, DICT.bytes());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(DICT_BYTES)),
                DICT.sha256Hex());
        byte[] src = DICT_BYTES.clone();
        Dictionary d = Dictionary.of(src);
        src[100] ^= 0x55;
        assertArrayEquals(DICT_BYTES, d.bytes());
        d.bytes()[100] ^= 0x55;
        assertArrayEquals(DICT_BYTES, d.bytes());
        assertEquals(DICT, Dictionary.of(DICT_BYTES));
        assertEquals(DICT.hashCode(), Dictionary.of(DICT_BYTES).hashCode());
        assertNotEquals(DICT, Dictionary.of(dictBytes(40_000, 20 * 1024, 12)));
    }

    @Test
    void deflatePresetIsTheLastMinOf32KiBAndLengthBytes() {
        assertArrayEquals(DICT_BYTES, DICT.deflatePreset());
        byte[] big = dictBytes(50_000, 40 * 1024, 5);
        byte[] preset = Dictionary.of(big).deflatePreset();
        assertEquals(32_768, preset.length);
        assertArrayEquals(Arrays.copyOfRange(big, big.length - 32_768, big.length), preset);
        byte[] exact = dictBytes(50_000, 32_768 - 8, 6);
        assertEquals(32_768, exact.length);
        assertArrayEquals(exact, Dictionary.of(exact).deflatePreset());
        byte[] over = dictBytes(50_000, 32_768 - 7, 6);
        assertArrayEquals(Arrays.copyOfRange(over, 1, over.length), Dictionary.of(over).deflatePreset());
        byte[] tiny = dictBytes(50_000, 0, 6);
        assertArrayEquals(tiny, Dictionary.of(tiny).deflatePreset());
    }

    private static int derive(byte[] bytes) throws NoSuchAlgorithmException {
        byte[] zeroed = bytes.clone();
        Arrays.fill(zeroed, 4, 8, (byte) 0);
        byte[] h = MessageDigest.getInstance("SHA-256").digest(zeroed);
        long first = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).getInt(0) & 0xFFFF_FFFFL;
        return (int) (32_768 + first % ((1L << 31) - 32_768));
    }

    @Test
    void deriveIdFollowsTheSpecFormula() throws NoSuchAlgorithmException {
        for (int i = 0; i < 50; i++) {
            byte[] b = dictBytes(40_000, 50 + i * 37, i);
            int id = Dictionary.deriveId(b);
            assertEquals(derive(b), id);
            assertTrue(id >= 32_768, "id " + id);
            byte[] other = b.clone();
            ByteBuffer.wrap(other).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 123_456);
            assertEquals(id, Dictionary.deriveId(other), "the id field itself is zeroed first");
            ByteBuffer.wrap(other).order(ByteOrder.LITTLE_ENDIAN).putInt(4, id);
            assertEquals(id, Dictionary.of(other).id());
        }
        byte[] b = dictBytes(40_000, 64, 3);
        byte[] before = b.clone();
        Dictionary.deriveId(b);
        assertArrayEquals(before, b, "deriveId leaves its argument alone");
    }

    // ---- Round trips and the stored fallback ----

    @Test
    void roundTripsWithAndWithoutADictionary() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            byte[] words = text(1, 5_000);
            for (Dictionary d : new Dictionary[] {null, DICT}) {
                byte[] payload = roundTrip(enc, words, d, Codecs.DEFLATE);
                assertTrue(payload.length < words.length / 2, "text should compress well");
                roundTrip(enc, text(2, 300), d, Codecs.DEFLATE);
                roundTrip(enc, new byte[2000], d, Codecs.DEFLATE);
                roundTrip(enc, text(3, 1 << 20), d, Codecs.DEFLATE);
                roundTrip(enc, dictSlice(300, 600), d, Codecs.DEFLATE);
            }
        } finally {
            enc.close();
        }
    }

    @Test
    void aDictionaryShrinksAValueThatSharesItsContent() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            byte[] raw = dictSlice(5_000, 600);
            byte[] with = roundTrip(enc, raw, DICT, Codecs.DEFLATE);
            byte[] without = roundTrip(enc, raw, null, Codecs.DEFLATE);
            assertTrue(with.length < 40, "a copy of the preset is a single back reference, got " + with.length);
            assertTrue(with.length < without.length / 4, with.length + " against " + without.length);
            Codecs.Encoded e = enc.encode(raw, DICT);
            assertSame(DICT, e.dictionary());
            assertNull(enc.encode(raw, null).dictionary());
        } finally {
            enc.close();
        }
    }

    @Test
    void incompressibleAndTinyValuesAreStored() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            for (Dictionary d : new Dictionary[] {null, DICT}) {
                for (byte[] raw : new byte[][] {random(1, 4096), random(2, 1 << 20), random(3, 40), new byte[0],
                    {42}, {0}, "ab".getBytes(StandardCharsets.US_ASCII)}) {
                    Codecs.Encoded e = enc.encode(raw, d);
                    assertEquals(Codecs.STORED, e.codec(), "length " + raw.length);
                    assertNull(e.dictionary(), "a stored value names no dictionary");
                    assertEquals(raw.length, e.payloadLength());
                    assertEquals(raw.length, e.rawLength());
                    assertArrayEquals(raw, used(e));
                    assertArrayEquals(raw,
                            Codecs.decode(e.codec(), e.payload(), 0, e.payloadLength(), null, limits(raw.length),
                                    null));
                }
            }
        } finally {
            enc.close();
        }
    }

    @Test
    void anEncoderWithDeflateOffStoresEverything() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(false, 6);
        try {
            byte[] raw = text(7, 4000);
            Codecs.Encoded e = enc.encode(raw, DICT);
            assertEquals(Codecs.STORED, e.codec());
            assertArrayEquals(raw, used(e));
        } finally {
            enc.close();
        }
    }

    @Test
    void anEncoderIsReusableAcrossValuesAndDictionaries() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            Dictionary other = Dictionary.of(dictBytes(41_000, 9_000, 77));
            Random r = new Random(5);
            for (int i = 0; i < 60; i++) {
                byte[] raw = r.nextBoolean() ? text(i, 100 + r.nextInt(3000)) : random(i, r.nextInt(200));
                Dictionary d = switch (r.nextInt(3)) {
                    case 0 -> null;
                    case 1 -> DICT;
                    default -> other;
                };
                Codecs.Encoded e = enc.encode(raw, d);
                assertArrayEquals(raw, Codecs.decode(e.codec(), e.payload(), 0, e.payloadLength(), e.dictionary(),
                        limits(raw.length), null));
            }
        } finally {
            enc.close();
        }
    }

    @Test
    void decodeReadsAnOffsetSliceOfALargerArray() throws Exception {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            byte[] raw = text(9, 2500);
            Codecs.Encoded e = enc.encode(raw, DICT);
            byte[] framed = new byte[e.payloadLength() + 30];
            Arrays.fill(framed, (byte) 0xA5);
            System.arraycopy(e.payload(), 0, framed, 11, e.payloadLength());
            assertArrayEquals(raw, Codecs.decode(Codecs.DEFLATE, framed, 11, e.payloadLength(), DICT,
                    limits(raw.length), null));
            assertArrayEquals(raw, Codecs.inflate(framed, 11, e.payloadLength(), DICT, raw.length));
        } finally {
            enc.close();
        }
    }

    // ---- The preset gotcha ----

    private static byte[] deflateWithPreset(byte[] raw, Dictionary d) {
        Deflater def = new Deflater(6, true);
        try {
            def.setDictionary(d.deflatePreset());
            def.setInput(raw);
            def.finish();
            byte[] out = new byte[raw.length + 64];
            int n = 0;
            while (!def.finished()) {
                n += def.deflate(out, n, out.length - n);
            }
            return Arrays.copyOf(out, n);
        } finally {
            def.end();
        }
    }

    @Test
    void aDecoderThatWaitsForNeedsDictionaryFailsOnRawDeflate() throws Exception {
        byte[] raw = dictSlice(2_000, 700);
        byte[] payload = deflateWithPreset(raw, DICT);
        assertTrue(payload.length < 60, "the stream must lean on the preset, got " + payload.length + " bytes");

        Inflater naive = new Inflater(true);
        boolean asked = false;
        boolean failed = false;
        byte[] out = new byte[raw.length];
        try {
            naive.setInput(payload);
            int n = 0;
            while (!naive.finished() && n < out.length) {
                int k = naive.inflate(out, n, out.length - n);
                if (naive.needsDictionary()) {
                    asked = true;
                    naive.setDictionary(DICT.deflatePreset());
                    continue;
                }
                if (k == 0 && naive.needsInput()) {
                    break;
                }
                n += k;
            }
        } catch (DataFormatException e) {
            failed = true;
            assertTrue(e.getMessage().contains("too far back"), e.getMessage());
        } finally {
            naive.end();
        }
        assertFalse(asked, "raw deflate never reports needsDictionary");
        assertTrue(failed || !Arrays.equals(out, raw), "inflating without the preset must not succeed");

        assertArrayEquals(raw, Codecs.inflate(payload, 0, payload.length, DICT, raw.length));
        Inflater right = new Inflater(true);
        try {
            right.setDictionary(DICT.deflatePreset());
            right.setInput(payload);
            byte[] again = new byte[raw.length];
            assertEquals(raw.length, right.inflate(again));
            assertTrue(right.finished());
            assertArrayEquals(raw, again);
        } finally {
            right.end();
        }
    }

    @Test
    void aPayloadMadeWithADictionaryNeedsItsDictionary() throws Exception {
        byte[] raw = dictSlice(2_000, 700);
        byte[] payload = deflateWithPreset(raw, DICT);
        assertThrows(CodecException.class, () -> Codecs.inflate(payload, 0, payload.length, null, raw.length));
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.DEFLATE, payload, 0, payload.length, null,
                limits(raw.length), null));
        // The thread's inflater is left clean for the next record.
        assertArrayEquals(raw, Codecs.inflate(payload, 0, payload.length, DICT, raw.length));

        Dictionary other = Dictionary.of(dictBytes(41_000, 9_000, 77));
        try {
            byte[] wrong = Codecs.inflate(payload, 0, payload.length, other, raw.length);
            assertFalse(Arrays.equals(wrong, raw), "another dictionary cannot decode to the same bytes");
        } catch (CodecException expected) {
            // Also acceptable: the distance reaches past the other dictionary.
        }
    }

    // ---- Exactness ----

    private static byte[] goodPayload(byte[] raw) {
        Codecs.Encoder enc = new Codecs.Encoder(true, 6);
        try {
            Codecs.Encoded e = enc.encode(raw, DICT);
            assertEquals(Codecs.DEFLATE, e.codec());
            return used(e);
        } finally {
            enc.close();
        }
    }

    @Test
    void inflateIsExactAboutLengthAndEndOfStream() throws Exception {
        byte[] raw = text(21, 3000);
        byte[] p = goodPayload(raw);
        assertArrayEquals(raw, Codecs.inflate(p, 0, p.length, DICT, raw.length));
        assertThrows(CodecException.class, () -> Codecs.inflate(p, 0, p.length, DICT, raw.length - 1));
        assertThrows(CodecException.class, () -> Codecs.inflate(p, 0, p.length, DICT, raw.length + 1));
        assertThrows(CodecException.class, () -> Codecs.inflate(p, 0, p.length, DICT, 0));
        assertThrows(CodecException.class, () -> Codecs.inflate(p, 0, p.length, DICT, raw.length * 2));

        byte[] extended = Arrays.copyOf(p, p.length + 1);
        assertThrows(CodecException.class, () -> Codecs.inflate(extended, 0, extended.length, DICT, raw.length));
        byte[] more = Arrays.copyOf(p, p.length + 9);
        Arrays.fill(more, p.length, more.length, (byte) 0x7F);
        assertThrows(CodecException.class, () -> Codecs.inflate(more, 0, more.length, DICT, raw.length));
        // A second valid stream after the first is also "bytes left".
        byte[] twice = new byte[p.length * 2];
        System.arraycopy(p, 0, twice, 0, p.length);
        System.arraycopy(p, 0, twice, p.length, p.length);
        assertThrows(CodecException.class, () -> Codecs.inflate(twice, 0, twice.length, DICT, raw.length));

        for (int cut : new int[] {0, 1, 2, p.length / 2, p.length - 2, p.length - 1}) {
            assertThrows(CodecException.class, () -> Codecs.inflate(p, 0, cut, DICT, raw.length), "cut at " + cut);
        }
        byte[] ones = new byte[64];
        Arrays.fill(ones, (byte) 0xFF);
        assertThrows(CodecException.class, () -> Codecs.inflate(ones, 0, ones.length, null, 100));
        assertThrows(CodecException.class, () -> Codecs.inflate(ones, 0, ones.length, DICT, 100));
        // After all of those, the next valid record still decodes.
        assertArrayEquals(raw, Codecs.inflate(p, 0, p.length, DICT, raw.length));
    }

    @Test
    void inflateOfAnEmptyDeflateStreamYieldsNothing() throws Exception {
        byte[] empty = deflateWithPreset(new byte[0], DICT);
        assertArrayEquals(new byte[0], Codecs.inflate(empty, 0, empty.length, DICT, 0));
        assertThrows(CodecException.class, () -> Codecs.inflate(empty, 0, empty.length, DICT, 1));
    }

    @Test
    void inflateFuzzThrowsNothingButCodecException() throws Exception {
        Random r = new Random(0xC0DEC);
        byte[][] raws = {text(31, 1500), dictSlice(900, 800), text(32, 40), text(33, 20_000)};
        byte[][] payloads = new byte[raws.length][];
        for (int i = 0; i < raws.length; i++) {
            payloads[i] = goodPayload(raws[i]);
        }
        int failures = 0;
        int successes = 0;
        for (int i = 0; i < 6000; i++) {
            int which = r.nextInt(raws.length);
            byte[] p = payloads[which].clone();
            int rawLength = raws[which].length;
            switch (r.nextInt(6)) {
                case 0 -> p[r.nextInt(p.length)] ^= (byte) (1 << r.nextInt(8));
                case 1 -> p[r.nextInt(p.length)] = (byte) r.nextInt(256);
                case 2 -> p = Arrays.copyOf(p, r.nextInt(p.length + 1));
                case 3 -> p = Arrays.copyOf(p, p.length + 1 + r.nextInt(8));
                case 4 -> rawLength = Math.max(0, rawLength + r.nextInt(7) - 3);
                default -> {
                    p = new byte[r.nextInt(80)];
                    r.nextBytes(p);
                    rawLength = r.nextInt(300);
                }
            }
            Dictionary d = r.nextInt(4) == 0 ? null : DICT;
            int off = r.nextInt(3);
            byte[] framed = new byte[off + p.length + r.nextInt(3)];
            System.arraycopy(p, 0, framed, off, p.length);
            try {
                byte[] out = Codecs.inflate(framed, off, p.length, d, rawLength);
                assertEquals(rawLength, out.length);
                successes++;
            } catch (CodecException e) {
                failures++;
            } catch (Throwable t) {
                fail("inflate threw " + t + " for input " + HexFormat.of().formatHex(p) + " raw length " + rawLength,
                        t);
            }
            if (i % 50 == 0) {
                byte[] good = payloads[which];
                assertArrayEquals(raws[which], Codecs.inflate(good, 0, good.length, DICT, raws[which].length));
            }
        }
        assertTrue(failures > 2000, "failures " + failures);
        assertTrue(successes > 0, "successes " + successes);
    }

    // ---- Codec dispatch ----

    @Test
    void storedCodecNeedsStoredLengthEqualToRawLength() throws Exception {
        byte[] src = random(4, 50);
        assertArrayEquals(Arrays.copyOfRange(src, 5, 25),
                Codecs.decode(Codecs.STORED, src, 5, 20, null, limits(20), null));
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.STORED, src, 5, 20, null, limits(19), null));
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.STORED, src, 5, 20, null, limits(21), null));
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.STORED, src, 0, 0, null, limits(1), null));
        assertEquals(0, Codecs.decode(Codecs.STORED, src, 0, 0, null, limits(0), null).length);
        byte[] copy = Codecs.decode(Codecs.STORED, src, 0, 50, null, limits(50), null);
        copy[0] ^= 1;
        assertNotEquals(copy[0], src[0], "decode returns a copy");
    }

    @Test
    void codecTwoNeedsADecoderAndChecksItsOutputLength() throws Exception {
        byte[] src = random(5, 40);
        assertThrows(Codecs.Unavailable.class, () -> Codecs.decode(Codecs.ZSTD, src, 0, 40, null, limits(100), null));

        ZstdFrameDecoder wrong = (s, off, len, d, l) -> new byte[l.rawLength() - 1];
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.ZSTD, src, 0, 40, null, limits(100), wrong));
        ZstdFrameDecoder longer = (s, off, len, d, l) -> new byte[l.rawLength() + 1];
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.ZSTD, src, 0, 40, null, limits(100), longer));

        AtomicInteger seenOff = new AtomicInteger(-1);
        AtomicInteger seenLen = new AtomicInteger(-1);
        AtomicReference<Dictionary> seenDict = new AtomicReference<>();
        AtomicReference<DecodeLimits> seenLimits = new AtomicReference<>();
        ZstdFrameDecoder right = (s, off, len, d, l) -> {
            seenOff.set(off);
            seenLen.set(len);
            seenDict.set(d);
            seenLimits.set(l);
            return new byte[l.rawLength()];
        };
        DecodeLimits lim = new DecodeLimits(100, 4096);
        assertEquals(100, Codecs.decode(Codecs.ZSTD, src, 3, 30, DICT, lim, right).length);
        assertEquals(3, seenOff.get());
        assertEquals(30, seenLen.get());
        assertSame(DICT, seenDict.get());
        assertEquals(lim, seenLimits.get());

        ZstdFrameDecoder refusing = (s, off, len, d, l) -> {
            throw new CodecException("outside the profile");
        };
        assertThrows(CodecException.class, () -> Codecs.decode(Codecs.ZSTD, src, 0, 40, null, limits(100), refusing));
    }

    @Test
    void anUnknownCodecIsRefused() {
        byte[] src = new byte[8];
        assertThrows(CodecException.class, () -> Codecs.decode(3, src, 0, 8, null, limits(8), null));
        assertThrows(CodecException.class, () -> Codecs.decode(-1, src, 0, 8, null, limits(8), null));
        assertTrue(Codecs.known(0) && Codecs.known(1) && Codecs.known(2));
        assertFalse(Codecs.known(3) || Codecs.known(-1) || Codecs.known(255));
    }

    // ---- Decode limits ----

    @Test
    void decodeLimitsRefuseARawLengthOverTheMaximumAndNegatives() {
        assertEquals(10, new DecodeLimits(10, 10).rawLength());
        assertEquals(32 << 20, new DecodeLimits(0, 32 << 20).maxRawBytes());
        new DecodeLimits(0, 0);
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(11, 10));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(1, 0));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(-1, 10));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(0, -1));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(-1, -1));
        assertThrows(IllegalArgumentException.class, () -> new DecodeLimits(Integer.MIN_VALUE, Integer.MAX_VALUE));
        assertEquals(new DecodeLimits(5, 9), new DecodeLimits(5, 9));
    }
}
