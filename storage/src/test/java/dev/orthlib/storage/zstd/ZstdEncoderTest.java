package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Frames our encoder writes, decoded by our decoder and by libzstd and checked byte for byte: generated cube records
 * at every level with no dictionary and with trained dictionaries of three sizes, plain shapes of every edge size from
 * empty to the 16 MiB record limit, multi-block frames with a dictionary, and the v1 frame profile of the header.
 * libzstd's own frames of the same inputs are decoded as a check on the oracle.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ZstdEncoderTest {
    private static final int MAX_RAW = 32 << 20;
    private static List<byte[]> cubes = List.of();
    private static final List<byte[]> DICTIONARIES = new ArrayList<>();
    private static final List<ZstdDictionary> PARSED = new ArrayList<>();
    private static final Libzstd.Decoder LIBZSTD = new Libzstd.Decoder();

    @BeforeAll
    static void data() throws ZstdException {
        cubes = TestData.cubes(1, 160);
        List<byte[]> training = TestData.cubes(2, 2500);
        for (int size : new int[] {16 << 10, 32 << 10, 64 << 10}) {
            byte[] d = Libzstd.train(training, size);
            DICTIONARIES.add(d);
            PARSED.add(ZstdDictionary.parse(d));
        }
    }

    @AfterAll
    static void close() {
        LIBZSTD.close();
    }

    /** Encodes, checks the header against the v1 profile, and decodes with both decoders. Returns the frame size. */
    static int roundTrip(ZstdEncoder encoder, byte[] in, byte @Nullable [] dictionary, @Nullable ZstdDictionary parsed)
            throws ZstdException {
        byte[] frame = encoder.encode(in, 0, in.length, parsed);
        assertTrue(frame.length <= ZstdEncoder.maxFrameLength(in.length), "frame within its bound");
        checkProfile(frame, in.length, parsed);
        ZstdDecoder ours = new ZstdDecoder();
        byte[] out = ours.decode(frame, 0, frame.length, in.length, parsed, MAX_RAW);
        assertArrayEquals(in, out, "our decoder");
        byte[] lib = new byte[in.length + 1];
        int n = LIBZSTD.decode(frame, frame.length, lib, lib.length, dictionary);
        assertEquals(in.length, n, "libzstd decodes the frame");
        assertArrayEquals(in, Arrays.copyOf(lib, n), "libzstd");
        return frame.length;
    }

    /** The v1 profile: one frame, single segment, the content size, no checksum, the dictionary id if any. */
    static void checkProfile(byte[] frame, int size, @Nullable ZstdDictionary d) {
        assertEquals(ZstdDecoder.MAGIC, LittleEndian.getInt(frame, 0));
        int fhd = frame[4] & 0xFF;
        assertEquals(0x20, fhd & 0x20, "single segment");
        assertEquals(0, fhd & 0x04, "no checksum");
        assertEquals(0, fhd & 0x08, "reserved bit");
        assertEquals(d == null ? 0 : 3, fhd & 3, "dictionary id field");
        int ip = 5;
        if (d != null) {
            assertEquals(d.id(), LittleEndian.getInt(frame, ip));
            ip += 4;
        }
        long fcs = switch (fhd >>> 6) {
            case 0 -> frame[ip] & 0xFF;
            case 1 -> LittleEndian.getShort(frame, ip) + 256L;
            case 2 -> LittleEndian.getInt(frame, ip) & 0xFFFFFFFFL;
            default -> LittleEndian.getLong(frame, ip);
        };
        assertEquals(size, fcs, "content size");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9})
    void cubesAtEveryLevel(int level) throws ZstdException {
        ZstdEncoder encoder = new ZstdEncoder(level);
        long[] ours = new long[DICTIONARIES.size() + 1];
        long[] lib = new long[DICTIONARIES.size() + 1];
        for (byte[] cube : cubes) {
            ours[0] += roundTrip(encoder, cube, null, null);
            lib[0] += Libzstd.compress(cube, level, null).length;
            for (int i = 0; i < DICTIONARIES.size(); i++) {
                ours[i + 1] += roundTrip(encoder, cube, DICTIONARIES.get(i), PARSED.get(i));
                lib[i + 1] += Libzstd.compress(cube, level, DICTIONARIES.get(i)).length;
            }
        }
        System.out.printf("level %d: ours %s, libzstd %s (bytes; no dictionary, 16, 32, 64 KiB)%n", level,
                Arrays.toString(ours), Arrays.toString(lib));
    }

    @Test
    void edgeSizesAndShapes() throws ZstdException {
        SplittableRandom r = new SplittableRandom(3);
        int[] sizes = {0, 1, 2, 3, 4, 5, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 255, 256, 257, 300, 1023, 1024, 1025,
            4096, 5000, 65_535, 65_536, 65_791, 65_792, 70_000, 131_071, 131_072, 131_073, 300_000};
        for (int level : new int[] {1, ZstdEncoder.DEFAULT_LEVEL, ZstdEncoder.MAX_LEVEL}) {
            ZstdEncoder encoder = new ZstdEncoder(level);
            for (int size : sizes) {
                List<byte[]> inputs = List.of(TestData.text(r, size), TestData.noise(r, size), TestData.runs(r, size),
                    TestData.skewed(r, size), new byte[size]);
                for (byte[] in : inputs) {
                    roundTrip(encoder, in, null, null);
                    roundTrip(encoder, in, DICTIONARIES.get(1), PARSED.get(1));
                }
            }
        }
    }

    @Test
    void theRecordLimit() throws ZstdException {
        // 16 MiB, the v1 limit on stored bytes: cube records, text and noise, so blocks of every kind.
        SplittableRandom r = new SplittableRandom(5);
        byte[] in = new byte[16 << 20];
        int p = 0;
        int k = 0;
        while (p < in.length) {
            byte[] part = switch (k++ % 4) {
                case 0 -> TestData.cube(r);
                case 1 -> TestData.text(r, 50_000);
                case 2 -> TestData.noise(r, 20_000);
                default -> new byte[30_000];
            };
            int n = Math.min(part.length, in.length - p);
            System.arraycopy(part, 0, in, p, n);
            p += n;
        }
        ZstdEncoder encoder = new ZstdEncoder();
        int size = roundTrip(encoder, in, DICTIONARIES.get(1), PARSED.get(1));
        assertTrue(size < in.length, "compresses");
        assertEquals(in.length + 18 + 3 * 128, ZstdEncoder.maxFrameLength(in.length));
    }

    @Test
    void largeInputsWithADictionary() throws ZstdException {
        byte[] in = new byte[0];
        for (byte[] c : cubes.subList(0, 60)) {
            byte[] n = Arrays.copyOf(in, in.length + c.length);
            System.arraycopy(c, 0, n, in.length, c.length);
            in = n;
        }
        for (int level = ZstdEncoder.MIN_LEVEL; level <= ZstdEncoder.MAX_LEVEL; level++) {
            ZstdEncoder encoder = new ZstdEncoder(level);
            for (int i = 0; i < DICTIONARIES.size(); i++) roundTrip(encoder, in, DICTIONARIES.get(i), PARSED.get(i));
        }
    }

    @Test
    void anEncoderGivesTheSameFrameEveryTime() throws ZstdException {
        ZstdEncoder a = new ZstdEncoder();
        ZstdEncoder b = new ZstdEncoder();
        // b works through other inputs and dictionaries first, so stale tables would show.
        for (byte[] c : cubes.subList(0, 20)) {
            b.encode(c, 0, c.length, PARSED.get(0));
            b.encode(c, 0, c.length, null);
        }
        for (byte[] c : cubes) {
            for (ZstdDictionary d : new ZstdDictionary[] {null, PARSED.get(0), PARSED.get(2)}) {
                assertArrayEquals(a.encode(c, 0, c.length, d), b.encode(c, 0, c.length, d));
            }
        }
    }

    @Test
    void offsetsAndBounds() throws ZstdException {
        byte[] in = cubes.get(0);
        ZstdEncoder e = new ZstdEncoder();
        byte[] dst = new byte[ZstdEncoder.maxFrameLength(in.length) + 10];
        byte[] src = new byte[in.length + 7];
        System.arraycopy(in, 0, src, 7, in.length);
        int n = e.encode(src, 7, in.length, dst, 10, PARSED.get(1));
        assertArrayEquals(e.encode(in, 0, in.length, PARSED.get(1)), Arrays.copyOfRange(dst, 10, 10 + n));
        assertThrows(IndexOutOfBoundsException.class, () -> e.encode(src, 7, in.length, new byte[n], 0, null));
        assertThrows(IllegalArgumentException.class, () -> new ZstdEncoder(0));
        assertThrows(IllegalArgumentException.class, () -> new ZstdEncoder(ZstdEncoder.MAX_LEVEL + 1));
        // Over 128 MiB, a frame's window would be past what libzstd decodes by default: refused before any work.
        byte[] big = new byte[ZstdEncoder.MAX_INPUT + 1];
        assertThrows(IllegalArgumentException.class, () -> e.encode(big, 0, big.length, null));
        assertThrows(IllegalArgumentException.class, () -> e.encode(big, 0, big.length, new byte[16], 0, null));
    }

    @Test
    void aLargeInputLeavesTheEncoderAsItWas() throws ZstdException {
        // An input over a MiB grows the workspace for its frame only; the next frames are the same as a new encoder's.
        ZstdEncoder e = new ZstdEncoder();
        byte[] large = TestData.text(new SplittableRandom(41), 3 << 20);
        roundTrip(e, large, null, null);
        for (int i = 0; i < 3; i++) {
            byte[] in = cubes.get(i);
            assertArrayEquals(new ZstdEncoder().encode(in, 0, in.length, PARSED.get(1)),
                e.encode(in, 0, in.length, PARSED.get(1)));
        }
    }
}
