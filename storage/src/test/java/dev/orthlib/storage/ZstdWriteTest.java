package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.luben.zstd.ZstdDictTrainer;
import dev.orthlib.storage.zstd.PureJavaZstdFrameDecoder;
import dev.orthlib.storage.zstd.PureJavaZstdFrameEncoder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Codec 2 written by the library's own encoder ({@link StorageConfig.WriteCodec#ZSTD}), and the writer's decode check
 * with its fallback to codec 1, then 0 (section 8). A record's codec shows through a group opened with no codec 2
 * decoder: a codec 2 record reads {@code CODEC_UNAVAILABLE}, a codec 0 or 1 record reads its value.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ZstdWriteTest {
    private static Dictionary dictionary = TestDictionaries.small();
    private static final Map<Key, byte[]> CUBES = new LinkedHashMap<>();
    private static final Map<Key, byte[]> COLUMNS = new LinkedHashMap<>();
    private static final PureJavaZstdFrameEncoder OURS = new PureJavaZstdFrameEncoder();

    @BeforeAll
    static void data() {
        SplittableRandom r = new SplittableRandom(31);
        ZstdDictTrainer trainer = new ZstdDictTrainer(64 << 20, 16 << 10);
        for (int i = 0; i < 1500; i++) trainer.addSample(cube(r));
        byte[] trained = trainer.trainSamples();
        Le.i32(trained, 4, Dictionary.deriveId(trained));
        dictionary = Dictionary.of(trained);
        for (int x = 0; x < 6; x++) {
            for (int z = 0; z < 6; z++) {
                for (int y = 0; y < 3; y++) CUBES.put(Key.of(x - 3, y, z - 3), cube(r));
                COLUMNS.put(Key.of(x - 3, z - 3), cube(r));
            }
        }
    }

    /** A cube-like record: names, then runs of a few palette indices. */
    private static byte[] cube(SplittableRandom r) {
        byte[] b = new byte[2000 + r.nextInt(4000)];
        String names = "minecraft:stone minecraft:dirt minecraft:grass_block minecraft:air Sections Palette ";
        for (int i = 0; i < 200; i++) b[i] = (byte) names.charAt((i + r.nextInt(3)) % names.length());
        int run = 0;
        byte v = 0;
        for (int i = 200; i < b.length; i++) {
            if (run-- <= 0) {
                v = (byte) r.nextInt(6);
                run = r.nextInt(40);
            }
            b[i] = v;
        }
        return b;
    }

    private static StorageConfig.Builder config() {
        return StorageConfig.builder("test:regions").store(Fx.CUBES, dictionary).store(Fx.COLUMNS, null);
    }

    private static void write(Path dir, StorageConfig.Builder b, Map<Key, byte[]> cubes, Map<Key, byte[]> columns)
            throws IOException {
        try (StorageGroup g = StorageGroup.open(dir, b.build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), cubes));
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), columns));
        }
    }

    /**
     * For each value, whether its record is codec 2: it reads as unavailable without a decoder, and as its value with
     * the default one. A codec 0 or 1 record reads as its value either way.
     */
    private static boolean[] codec2(Path dir, String store, Map<Key, byte[]> values) throws IOException {
        boolean[] out = new boolean[values.size()];
        try (StorageGroup none = StorageGroup.open(dir, config().zstdDecoder(null).readOnly(true).build());
                StorageGroup ours = StorageGroup.open(dir, config().readOnly(true).build())) {
            int i = 0;
            for (var e : values.entrySet()) {
                ReadResult r = none.store(store).read(e.getKey());
                if (r instanceof ReadResult.Present p) {
                    assertArrayEquals(e.getValue(), p.value());
                } else {
                    ReadResult.Corrupt c = assertInstanceOf(ReadResult.Corrupt.class, r);
                    assertEquals(ReadResult.Reason.CODEC_UNAVAILABLE, c.reason());
                    out[i] = true;
                }
                Fx.assertValue(ours.store(store), e.getKey(), e.getValue());
                i++;
            }
            assertEquals(0, ours.counters().corruptReads());
        }
        return out;
    }

    private static int codec2Count(Path dir, String store, Map<Key, byte[]> values) throws IOException {
        int n = 0;
        for (boolean b : codec2(dir, store, values)) if (b) n++;
        return n;
    }

    @Test
    void theDefaultStillWritesCodec1(@TempDir Path dir) throws IOException {
        write(dir, config(), CUBES, COLUMNS);
        assertEquals(0, codec2Count(dir, "cubes", CUBES));
        assertEquals(0, codec2Count(dir, "columns", COLUMNS));
    }

    @Test
    void writeCodecZstdWritesCodec2WithTheLibrarysEncoder(@TempDir Path dir) throws IOException {
        write(dir, config().writeCodec(StorageConfig.WriteCodec.ZSTD), CUBES, COLUMNS);
        assertEquals(CUBES.size(), codec2Count(dir, "cubes", CUBES));
        assertEquals(COLUMNS.size(), codec2Count(dir, "columns", COLUMNS));
    }

    @Test
    void codec2ValuesThatDoNotShrinkFallBack(@TempDir Path dir) throws IOException {
        SplittableRandom r = new SplittableRandom(5);
        byte[] noise = new byte[3000];
        for (int i = 0; i < noise.length; i++) noise[i] = (byte) r.nextInt();
        byte[] empty = new byte[0];
        byte[] one = {7};
        Map<Key, byte[]> values = new LinkedHashMap<>();
        values.put(Key.of(0, 0, 0), noise);
        values.put(Key.of(1, 0, 0), empty);
        values.put(Key.of(2, 0, 0), one);
        write(dir, config().writeCodec(StorageConfig.WriteCodec.ZSTD), values, Map.of());
        assertEquals(0, codec2Count(dir, "cubes", values));
    }

    /** An encoder whose frames fail the decode check in one of several ways, for every other value. */
    private static byte[] faulty(byte[] raw, @Nullable Dictionary d, int kind) {
        byte[] good = OURS.encode(raw, d);
        return switch (kind) {
            // A frame of other bytes: it decodes, to the wrong value.
            case 0 -> {
                byte[] other = raw.clone();
                other[other.length / 2] ^= 1;
                yield OURS.encode(other, d);
            }
            // A damaged frame.
            case 1 -> {
                byte[] f = good.clone();
                for (int i = f.length / 2; i < f.length; i++) f[i] ^= (byte) 0x5A;
                yield f;
            }
            // A frame cut short.
            case 2 -> Arrays.copyOf(good, good.length - 3);
            // A frame against no dictionary (its header names none) when the store has one.
            case 3 -> OURS.encode(raw, null);
            // An encoder that throws.
            case 4 -> throw new IllegalStateException("encoder failure");
            // Bytes after the frame.
            default -> Arrays.copyOf(good, good.length + 1);
        };
    }

    @Test
    void framesThatFailTheDecodeCheckFallBackToCodec1(@TempDir Path dir) throws IOException {
        for (int kind = 0; kind < 6; kind++) {
            Path d = dir.resolve("k" + kind);
            int k = kind;
            List<Key> keys = new ArrayList<>(CUBES.keySet());
            java.util.Set<byte[]> bad = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int i = 0; i < keys.size(); i += 2) bad.add(CUBES.get(keys.get(i)));
            write(d, config().zstdEncoderForTests((raw, dict) -> bad.contains(raw) ? faulty(raw, dict, k)
                    : OURS.encode(raw, dict)), CUBES, Map.of());
            boolean[] codec2 = codec2(d, "cubes", CUBES);
            for (int i = 0; i < keys.size(); i++) assertEquals(i % 2 == 1, codec2[i], "kind " + kind + ", record " + i);
        }
    }

    @Test
    void theEncoderCountsItsFallbacks() {
        byte[] raw = CUBES.values().iterator().next();
        Codecs.Encoder good = new Codecs.Encoder(true, 6, OURS::encode, new Codecs.ZstdStats(),
                new PureJavaZstdFrameDecoder());
        Codecs.Encoded e = good.encode(raw, dictionary);
        assertEquals(Codecs.ZSTD, e.codec());
        assertEquals(1, good.zstdWritten);
        assertEquals(0, good.zstdFailed);
        for (int kind = 0; kind < 6; kind++) {
            int k = kind;
            Codecs.Encoder bad = new Codecs.Encoder(true, 6, (v, d) -> faulty(v, d, k), new Codecs.ZstdStats(),
                    new PureJavaZstdFrameDecoder());
            Codecs.Encoded f = bad.encode(raw, dictionary);
            assertEquals(Codecs.DEFLATE, f.codec(), "kind " + kind);
            assertEquals(1, bad.zstdFailed, "kind " + kind);
            assertEquals(0, bad.zstdWritten);
            assertArrayEquals(raw, decode(f));
            bad.close();
        }
        good.close();
    }

    /** An encoder that returns a frame of {@code length} zero bytes, for the size rules alone (no check). */
    private static Codecs.Encoded withFrameOf(int length, byte[] raw, long[] counters) {
        Codecs.ZstdStats stats = new Codecs.ZstdStats();
        Codecs.Encoder enc = new Codecs.Encoder(true, 6, (v, d) -> new byte[length], stats);
        Codecs.Encoded e = enc.encode(raw, null);
        counters[0] = enc.zstdWritten;
        counters[1] = enc.zstdSmaller1;
        assertEquals(enc.zstdWritten, stats.frames.sum(), "the group's count of frames");
        assertEquals(enc.zstdSmaller1, stats.smallFramesToCodec1.sum(), "the group's count of small frames");
        enc.close();
        return e;
    }

    @Test
    void smallFramesGiveWayToCodec1WhenItTakesFewerUnits() {
        // 1400 bytes of a short repeat: codec 1 gives a payload of a few bytes, one 64-byte unit with its header.
        byte[] small = Fx.value("abc ", 1400);
        long[] c = new long[2];
        assertEquals(1, Codecs.units(new Codecs.Encoder(true, 6).encode(small, null).payloadLength()));
        // A frame of 33 to 48 bytes takes two units: codec 1 is tried, and wins.
        for (int n : new int[] {Codecs.SMALL_FRAME_MIN, 40, Codecs.SMALL_FRAME_MAX}) {
            assertEquals(2, Codecs.units(n));
            assertEquals(Codecs.DEFLATE, withFrameOf(n, small, c).codec(), "frame of " + n);
            assertEquals(0, c[0]);
            assertEquals(1, c[1]);
        }
        // A frame of one unit, or past the small range, is kept without trying codec 1.
        for (int n : new int[] {1, Codecs.SMALL_FRAME_MIN - 1, Codecs.SMALL_FRAME_MAX + 1, 200}) {
            assertEquals(Codecs.ZSTD, withFrameOf(n, small, c).codec(), "frame of " + n);
            assertEquals(1, c[0]);
            assertEquals(0, c[1]);
        }
        // When codec 1 takes as many units (here codec 0, as noise does not deflate), the frame stays.
        byte[] noise = new byte[60];
        new SplittableRandom(7).nextBytes(noise);
        assertEquals(Codecs.ZSTD, withFrameOf(40, noise, c).codec());
        assertEquals(0, c[1]);
    }

    @Test
    void aSmallFrameThatFailsTheCheckFallsBackToTheCodec1ItTried() {
        byte[] noise = new byte[60];
        new SplittableRandom(8).nextBytes(noise);
        // Zero bytes are not a frame: the check fails, and the codec 1 (here 0) encoding already made is used.
        Codecs.Encoder enc = new Codecs.Encoder(true, 6, (v, d) -> new byte[40], new Codecs.ZstdStats(),
                new PureJavaZstdFrameDecoder());
        Codecs.Encoded e = enc.encode(noise, null);
        assertEquals(Codecs.STORED, e.codec());
        assertArrayEquals(noise, Arrays.copyOf(e.payload(), e.payloadLength()));
        assertEquals(1, enc.zstdFailed);
        assertEquals(0, enc.zstdWritten);
        enc.close();
    }

    @Test
    void withoutTheCheckAFaultyFrameIsWritten() {
        // The check is what keeps a bad frame out: without it (the tests' switch), the frame is used as it is.
        byte[] raw = CUBES.values().iterator().next();
        Codecs.Encoder unchecked = new Codecs.Encoder(true, 6, (v, d) -> faulty(v, d, 0), new Codecs.ZstdStats());
        Codecs.Encoded e = unchecked.encode(raw, dictionary);
        assertEquals(Codecs.ZSTD, e.codec());
        unchecked.close();
    }

    private static byte[] decode(Codecs.Encoded e) {
        try {
            return Codecs.decode(e.codec(), e.payload(), 0, e.payloadLength(), e.dictionary(),
                    new DecodeLimits(e.rawLength(), e.rawLength()), new PureJavaZstdFrameDecoder());
        } catch (CodecException | Codecs.Unavailable x) {
            throw new AssertionError(x);
        }
    }

    @Test
    void theLibrarysEncoderNeedsAZstdDictionary() {
        // A storage dictionary (magic and id) whose body is plain text, not zstd's entropy tables.
        byte[] b = Fx.value("not entropy tables ", 4096);
        Le.i32(b, 0, Dictionary.MAGIC);
        Le.i32(b, 4, 40_003);
        Dictionary notZstd = Dictionary.of(b);
        try {
            OURS.encode(new byte[100], notZstd);
            throw new AssertionError("encoded against a dictionary that is not a zstd dictionary");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains(notZstd.sha256Hex()));
        }
        // Through the engine it falls back instead of failing the round.
        Codecs.Encoder enc = new Codecs.Encoder(true, 6, OURS::encode, new Codecs.ZstdStats());
        Codecs.Encoded e = enc.encode(Fx.value("abcabcabc", 3000), notZstd);
        assertEquals(Codecs.DEFLATE, e.codec());
        assertEquals(1, enc.zstdFailed);
        enc.close();
    }

    @Test
    void zstdIsOptIn() {
        StorageConfig c = config().build();
        assertEquals(StorageConfig.WriteCodec.DEFLATE, c.writeCodec);
        assertNull(c.zstdEncoder);
        assertNotNull(config().writeCodec(StorageConfig.WriteCodec.ZSTD).build().zstdEncoder);
        assertTrue(c.verifyZstd);
    }

    @Test
    void aGroupThatWritesCodec2NeedsADecoder() {
        // With no decoder, the group would read its own codec 2 records as CODEC_UNAVAILABLE.
        assertThrows(IllegalStateException.class,
                () -> config().writeCodec(StorageConfig.WriteCodec.ZSTD).zstdDecoder(null).build());
        assertThrows(IllegalStateException.class,
                () -> config().zstdEncoderForTests(OURS::encode).zstdDecoder(null).build());
        // Reading only, or writing codec 1, it may have none.
        config().writeCodec(StorageConfig.WriteCodec.ZSTD).zstdDecoder(null).readOnly(true).build();
        config().zstdDecoder(null).build();
    }

    private static Map<Key, byte[]> everyOther(Map<Key, byte[]> values) {
        Map<Key, byte[]> out = new LinkedHashMap<>();
        int i = 0;
        for (var e : values.entrySet()) if (i++ % 2 == 0) out.put(e.getKey(), e.getValue());
        return out;
    }

    @Test
    void theGroupCountsCodec2AndItsFallbacks(@TempDir Path dir) throws IOException {
        java.util.Set<byte[]> bad = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        bad.addAll(everyOther(CUBES).values());
        byte[] noise = new byte[3000];
        SplittableRandom r = new SplittableRandom(7);
        for (int i = 0; i < noise.length; i++) noise[i] = (byte) r.nextInt();
        Map<Key, byte[]> cubes = new LinkedHashMap<>(CUBES);
        cubes.put(Key.of(9, 0, 9), noise);
        try (StorageGroup g = StorageGroup.open(dir, config().zstdEncoderForTests(
                (raw, dict) -> bad.contains(raw) ? faulty(raw, dict, 1) : OURS.encode(raw, dict)).build())) {
            assertEquals(new StorageGroup.Counters(0, 0, 0, 0, 0, 0, null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), g.counters());
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), cubes));
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), COLUMNS));
            StorageGroup.Counters c = g.counters();
            assertEquals(bad.size(), c.zstdFallbacks());
            assertEquals(cubes.size() + COLUMNS.size(), c.committedRecords(), "every record, whatever its codec");
            assertEquals(CUBES.size() - bad.size() + COLUMNS.size(), c.zstdFrames());
            assertEquals(1, c.zstdNotSmaller(), "the noise");
            String why = c.firstZstdFallback();
            assertNotNull(why);
            assertTrue(why.startsWith("the decode check by " + PureJavaZstdFrameDecoder.class.getName() + " failed"),
                    why);
            assertTrue(why.contains(dictionary.sha256Hex()), why);
        }
        // Small frames that give way to codec 1 are counted apart; they are not fallbacks.
        Map<Key, byte[]> small = new LinkedHashMap<>();
        for (int i = 0; i < 5; i++) small.put(Key.of(i, 0, 0), Fx.value("abc" + i + " ", 1400));
        try (StorageGroup g = StorageGroup.open(dir.resolve("small"),
                config().zstdEncoderForTests((raw, dict) -> new byte[40]).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), small));
            StorageGroup.Counters c = g.counters();
            assertEquals(small.size(), c.zstdSmallFramesToCodec1());
            assertEquals(0, c.zstdFallbacks());
            assertEquals(0, c.zstdFrames());
        }
        // An encoder that throws says so.
        try (StorageGroup g = StorageGroup.open(dir.resolve("throws"),
                config().zstdEncoderForTests((raw, dict) -> faulty(raw, dict, 4)).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), COLUMNS));
            StorageGroup.Counters c = g.counters();
            assertEquals(COLUMNS.size(), c.zstdFallbacks());
            assertEquals(0, c.zstdFrames());
            String why = c.firstZstdFallback();
            assertNotNull(why);
            assertTrue(why.startsWith("the encoder threw java.lang.IllegalStateException: encoder failure"), why);
            assertTrue(why.endsWith("dictionary none)"), why);
        }
    }

    /** A codec 2 decoder of the group's own, which reads frames as ours does, or refuses them all. */
    private static ZstdFrameDecoder ownDecoder(boolean reads) {
        ZstdFrameDecoder ours = new PureJavaZstdFrameDecoder();
        return new ZstdFrameDecoder() {
            @Override
            public byte[] decode(byte[] src, int offset, int length, @Nullable Dictionary d, DecodeLimits limits)
                    throws CodecException {
                if (!reads) throw new CodecException("this decoder reads no frame");
                return ours.decode(src, offset, length, d, limits);
            }
        };
    }

    @Test
    void aGroupWithItsOwnDecoderChecksFramesWithIt(@TempDir Path dir) throws IOException {
        try (StorageGroup g = StorageGroup.open(dir.resolve("reads"),
                config().writeCodec(StorageConfig.WriteCodec.ZSTD).zstdDecoder(ownDecoder(true)).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), CUBES));
            assertEquals(CUBES.size(), g.counters().zstdFrames());
            assertEquals(0, g.counters().zstdFallbacks());
        }
        assertEquals(CUBES.size(), codec2Count(dir.resolve("reads"), "cubes", CUBES));
        // A decoder that cannot read the frames: the group could not read them back, so they are written as codec 1.
        try (StorageGroup g = StorageGroup.open(dir.resolve("refuses"),
                config().writeCodec(StorageConfig.WriteCodec.ZSTD).zstdDecoder(ownDecoder(false)).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), CUBES));
            StorageGroup.Counters c = g.counters();
            assertEquals(0, c.zstdFrames());
            assertEquals(CUBES.size(), c.zstdFallbacks());
            String why = c.firstZstdFallback();
            assertNotNull(why);
            assertTrue(why.contains("this decoder reads no frame"), why);
        }
        assertEquals(0, codec2Count(dir.resolve("refuses"), "cubes", CUBES));
    }
}
