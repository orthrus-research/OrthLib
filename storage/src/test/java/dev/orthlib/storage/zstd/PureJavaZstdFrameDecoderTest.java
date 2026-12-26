package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.CodecException;
import dev.orthlib.storage.DecodeLimits;
import dev.orthlib.storage.Dictionary;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The library's codec 2 adapter: limits, dictionaries by SHA-256, typed refusals only, and use from many threads. */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class PureJavaZstdFrameDecoderTest {
    private static final int MAX_RAW = 1 << 20;

    /** A trained dictionary with a private-range id, as the storage format requires. */
    private static Dictionary dictionary(int seed) {
        byte[] d = Libzstd.train(TestData.cubes(seed, 1500), 16 << 10);
        int id = Dictionary.deriveId(d);
        for (int i = 0; i < 4; i++) d[4 + i] = (byte) (id >>> (8 * i));
        return Dictionary.of(d);
    }

    /**
     * A decode with a dictionary allocates its output and nothing for the dictionary lookup: the cache is keyed by
     * the {@link Dictionary} itself, not by a hex string made on every call.
     */
    @Test
    void aDecodeAllocatesOnlyItsOutput() throws CodecException {
        Dictionary d = dictionary(33);
        PureJavaZstdFrameDecoder decoder = new PureJavaZstdFrameDecoder();
        byte[] raw = TestData.cube(new SplittableRandom(5));
        byte[] frame = Libzstd.compress(raw, 7, d.bytes());
        DecodeLimits limits = new DecodeLimits(raw.length, MAX_RAW);
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long output = 16 + ((raw.length + 7) & ~7L);
        long best = Long.MAX_VALUE;
        for (int round = 0; round < 20; round++) {
            long before = mx.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < 100; i++) decoder.decode(frame, 0, frame.length, d, limits);
            best = Math.min(best, (mx.getCurrentThreadAllocatedBytes() - before) / 100 - output);
        }
        // A 64-character hex string alone is over 100 bytes.
        assertTrue(best < 32, best + " bytes beyond the output per decode");
    }

    @Test
    void decodesWithinTheLimitsAndRefusesWithCodecException() throws CodecException {
        Dictionary d = dictionary(31);
        Dictionary other = dictionary(32);
        PureJavaZstdFrameDecoder decoder = new PureJavaZstdFrameDecoder();
        decoder.prepare(d);
        byte[] raw = TestData.cube(new SplittableRandom(3));
        byte[] frame = Libzstd.compress(raw, 7, d.bytes());
        byte[] src = new byte[frame.length + 9];
        System.arraycopy(frame, 0, src, 4, frame.length);
        assertArrayEquals(raw, decoder.decode(src, 4, frame.length, d, new DecodeLimits(raw.length, MAX_RAW)));

        // The frame names another dictionary, or none is given.
        assertThrows(CodecException.class, () -> decoder.decode(frame, 0, frame.length, other,
            new DecodeLimits(raw.length, MAX_RAW)));
        assertThrows(CodecException.class, () -> decoder.decode(frame, 0, frame.length, null,
            new DecodeLimits(raw.length, MAX_RAW)));
        // Another raw length, or a limit under the raw length's frame.
        assertThrows(CodecException.class, () -> decoder.decode(frame, 0, frame.length, d,
            new DecodeLimits(raw.length - 1, MAX_RAW)));
        var e = assertThrows(CodecException.class, () -> decoder.decode(frame, 0, frame.length - 1, d,
            new DecodeLimits(raw.length, MAX_RAW)));
        assertTrue(e.getMessage().startsWith("zstd frame refused (TRUNCATED)"), e.getMessage());
        // A caller's bad range is a CodecException too, not an index exception.
        assertThrows(CodecException.class, () -> decoder.decode(frame, 5, frame.length, d,
            new DecodeLimits(raw.length, MAX_RAW)));
    }

    @Test
    void aDictionaryTheDecoderCannotParseIsRefusedEveryTime() {
        // Magic and a private-range id, then bytes that are no entropy tables.
        byte[] b = new byte[4096];
        java.util.Arrays.fill(b, (byte) 'x');
        int magic = Dictionary.MAGIC;
        for (int i = 0; i < 4; i++) b[i] = (byte) (magic >>> (8 * i));
        int id = 40_000;
        for (int i = 0; i < 4; i++) b[4 + i] = (byte) (id >>> (8 * i));
        Dictionary bad = Dictionary.of(b);
        PureJavaZstdFrameDecoder decoder = new PureJavaZstdFrameDecoder();
        var first = assertThrows(CodecException.class, () -> decoder.prepare(bad));
        assertTrue(first.getMessage().contains(bad.sha256Hex()), first.getMessage());
        byte[] frame = Libzstd.compress(new byte[100], 3, null);
        // The parse's refusal is kept: a later record against the dictionary is refused the same way.
        var later = assertThrows(CodecException.class, () -> decoder.decode(frame, 0, frame.length, bad,
            new DecodeLimits(100, MAX_RAW)));
        assertEquals(first.getMessage(), later.getMessage());
    }

    @Test
    void manyThreadsShareOneDecoder() throws Exception {
        Dictionary d = dictionary(33);
        PureJavaZstdFrameDecoder decoder = new PureJavaZstdFrameDecoder();
        List<byte[]> raws = TestData.cubes(34, 200);
        List<byte[]> frames = new ArrayList<>();
        for (int i = 0; i < raws.size(); i++) {
            frames.add(Libzstd.compress(raws.get(i), 1 + i % 19, i % 3 == 0 ? null : d.bytes()));
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> runs = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                long seed = t;
                runs.add(pool.submit(() -> {
                    SplittableRandom r = new SplittableRandom(seed);
                    for (int n = 0; n < 5000; n++) {
                        int i = r.nextInt(raws.size());
                        byte[] f = frames.get(i);
                        byte[] out = decoder.decode(f, 0, f.length, i % 3 == 0 ? null : d,
                            new DecodeLimits(raws.get(i).length, MAX_RAW));
                        assertArrayEquals(raws.get(i), out);
                    }
                    return 5000;
                }));
            }
            for (Future<Integer> f : runs) assertEquals(5000, f.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
