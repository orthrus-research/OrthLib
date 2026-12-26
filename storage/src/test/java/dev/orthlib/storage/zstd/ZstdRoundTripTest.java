package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Frames that libzstd writes, decoded by our decoder and checked byte for byte: generated cube records at every level
 * from 1 to 19 (and some fast levels) with no dictionary and with trained dictionaries of three sizes, and plain
 * shapes that reach the rarer paths (raw and RLE blocks, multi-block frames, small windows, long matches).
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ZstdRoundTripTest {
    private static final int MAX_RAW = 32 << 20;
    private static List<byte[]> cubes = List.of();
    private static final List<byte[]> DICTIONARIES = new ArrayList<>();

    @BeforeAll
    static void data() {
        cubes = TestData.cubes(1, 160);
        List<byte[]> training = TestData.cubes(2, 2500);
        for (int size : new int[] {16 << 10, 32 << 10, 64 << 10}) DICTIONARIES.add(Libzstd.train(training, size));
    }

    @ParameterizedTest
    @ValueSource(ints = {-7, -1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19})
    void cubesAtEveryLevel(int level) throws ZstdException {
        ZstdDecoder decoder = new ZstdDecoder();
        List<ZstdDictionary> parsed = new ArrayList<>();
        for (byte[] d : DICTIONARIES) parsed.add(ZstdDictionary.parse(d));
        for (byte[] cube : cubes) {
            roundTrip(decoder, cube, Libzstd.compress(cube, level, null), null);
            for (int i = 0; i < DICTIONARIES.size(); i++) {
                roundTrip(decoder, cube, Libzstd.compress(cube, level, DICTIONARIES.get(i)), parsed.get(i));
            }
        }
    }

    @Test
    void shapes() throws ZstdException {
        ZstdDecoder decoder = new ZstdDecoder();
        SplittableRandom r = new SplittableRandom(3);
        int[] sizes = {0, 1, 2, 7, 64, 300, 5000, 70_000, 131_072, 131_073, 300_000};
        for (int size : sizes) {
            List<byte[]> inputs = List.of(TestData.text(r, size), TestData.noise(r, size), TestData.runs(r, size),
                TestData.skewed(r, size), new byte[size]);
            for (byte[] in : inputs) {
                for (int level : new int[] {-3, 1, 3, 9, 19}) roundTrip(decoder, in, Libzstd.compress(in, level, null), null);
            }
        }
    }

    @Test
    void smallWindowsAreNotSingleSegment() throws ZstdException {
        ZstdDecoder decoder = new ZstdDecoder();
        SplittableRandom r = new SplittableRandom(4);
        byte[] in = new byte[600_000];
        for (int i = 0; i < in.length; i += 20_000) {
            byte[] part = (i / 20_000) % 3 == 0 ? TestData.runs(r, 20_000) : TestData.text(r, 20_000);
            System.arraycopy(part, 0, in, i, part.length);
        }
        for (int windowLog : new int[] {10, 12, 17, 19}) {
            for (int level : new int[] {1, 5, 19}) {
                byte[] frame = Libzstd.compress(in, level, null, windowLog);
                assertEquals(0, frame[4] & 0x20, "single-segment flag");
                roundTrip(decoder, in, frame, null);
            }
        }
    }

    @Test
    void largeInputsWithADictionary() throws ZstdException {
        ZstdDecoder decoder = new ZstdDecoder();
        byte[] in = new byte[0];
        for (byte[] c : cubes.subList(0, 60)) {
            byte[] n = new byte[in.length + c.length];
            System.arraycopy(in, 0, n, 0, in.length);
            System.arraycopy(c, 0, n, in.length, c.length);
            in = n;
        }
        ZstdDictionary d = ZstdDictionary.parse(DICTIONARIES.get(2));
        for (int level : new int[] {1, 3, 7, 12, 19}) roundTrip(decoder, in, Libzstd.compress(in, level, DICTIONARIES.get(2)), d);
    }

    @Test
    void committedDecodecorpusSeeds() throws Exception {
        ZstdDecoder decoder = new ZstdDecoder();
        List<ZstdFuzzer.Seed> seeds = ZstdFuzzer.committedSeeds();
        assertEquals(300, seeds.size());
        for (ZstdFuzzer.Seed s : seeds) roundTrip(decoder, s.raw(), s.frame(), s.parsed());
    }

    @Test
    void matchesFromTheStartOfTheDictionary() throws ZstdException {
        ZstdDecoder decoder = new ZstdDecoder();
        for (byte[] d : DICTIONARIES) {
            ZstdDictionary parsed = ZstdDictionary.parse(d);
            byte[] raw = ZstdFuzzer.dictionaryStart(d, parsed, cubes.get(1));
            for (int level : new int[] {1, 7, 19}) roundTrip(decoder, raw, Libzstd.compress(raw, level, d), parsed);
        }
    }

    static void roundTrip(ZstdDecoder decoder, byte[] raw, byte[] frame, ZstdDictionary dictionary) throws ZstdException {
        byte[] out = decoder.decode(frame, 0, frame.length, raw.length, dictionary, MAX_RAW);
        assertArrayEquals(raw, out);
        // At an offset into a buffer whose other bytes hold a canary: nothing may be written outside the raw length.
        int offset = 1 + Math.floorMod(frame.length * 31 + raw.length, 97);
        byte canary = (byte) (0xA5 ^ frame.length);
        byte[] padded = new byte[offset + raw.length + 4096];
        java.util.Arrays.fill(padded, canary);
        byte[] src = new byte[frame.length + 7];
        System.arraycopy(frame, 0, src, 3, frame.length);
        assertEquals(raw.length, decoder.decode(src, 3, frame.length, padded, offset, raw.length, dictionary, MAX_RAW));
        for (int i = 0; i < raw.length; i++) {
            if (padded[offset + i] != raw[i]) throw new AssertionError("byte " + i + " differs at an offset");
        }
        for (int i = 0; i < padded.length; i++) {
            if ((i < offset || i >= offset + raw.length) && padded[i] != canary) {
                throw new AssertionError("byte " + (i - offset) + " relative to the output was written");
            }
        }
    }
}
