package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Coverage-guided fuzzing of the encoder with Jazzer: the fuzzer picks the level, the dictionary (none, or one of
 * two trained ones), the offsets into the source and destination buffers, and the input. Every frame must fit its
 * bound, keep to the v1 profile, and decode to the input with our decoder and with libzstd.
 *
 * <p>The build runs it in Jazzer's regression mode, replaying the seed corpus kept under this class's {@code Inputs}
 * resources (a merged corpus of a fuzzing run). {@code JAZZER_FUZZ=1 ./gradlew :storage:test --tests
 * '*ZstdEncoderJazzerTest'} fuzzes for the duration below, with inputs of up to 300,000 bytes (storage/build.gradle).
 * One input in eight is tiled out to a size of its own choosing, so that short inputs reach past the 128 KiB block
 * limit too.
 */
class ZstdEncoderJazzerTest {
    private static final byte[][] DICTIONARIES;
    private static final ZstdDictionary[] PARSED;
    private static final Libzstd.Decoder LIBZSTD = new Libzstd.Decoder();
    private static final ZstdEncoder[] ENCODERS = new ZstdEncoder[ZstdEncoder.MAX_LEVEL + 1];

    static {
        List<byte[]> training = TestData.cubes(2, 1500);
        DICTIONARIES = new byte[][] {Libzstd.train(training, 8 << 10), Libzstd.train(training, 32 << 10)};
        PARSED = new ZstdDictionary[DICTIONARIES.length];
        try {
            for (int i = 0; i < DICTIONARIES.length; i++) PARSED[i] = ZstdDictionary.parse(DICTIONARIES[i]);
        } catch (ZstdException e) {
            throw new ExceptionInInitializerError(e);
        }
        for (int l = ZstdEncoder.MIN_LEVEL; l <= ZstdEncoder.MAX_LEVEL; l++) ENCODERS[l] = new ZstdEncoder(l);
    }

    private static final int MAX_TILED = 300_000;

    /** {@code piece} repeated to {@code length} bytes, the k-th copy with its first byte raised by k; or itself. */
    static byte[] tile(byte[] piece, int length) {
        if (piece.length == 0 || length <= piece.length) return piece;
        byte[] out = new byte[length];
        for (int at = 0, k = 0; at < length; at += piece.length, k++) {
            int n = Math.min(piece.length, length - at);
            System.arraycopy(piece, 0, out, at, n);
            out[at] += (byte) k;
        }
        return out;
    }

    @FuzzTest(maxDuration = "10m")
    void framesDecodeToTheirInput(FuzzedDataProvider data) throws ZstdException {
        int level = data.consumeInt(ZstdEncoder.MIN_LEVEL, ZstdEncoder.MAX_LEVEL);
        int which = data.consumeInt(-1, DICTIONARIES.length - 1);
        int srcOffset = data.consumeInt(0, 15);
        int dstOffset = data.consumeInt(0, 15);
        // One input in eight is tiled out to a size the fuzzer picks, up to 300,000 bytes, so that a short input
        // reaches second and third blocks and the 128 KiB boundary. Each tile differs from the last in one byte, so
        // the result is not one long repeat.
        int tiled = data.consumeInt(0, 7) == 0 ? data.consumeInt(1, MAX_TILED) : 0;
        byte[] input = tile(data.consumeRemainingAsBytes(), tiled);
        byte @Nullable [] dictionary = which < 0 ? null : DICTIONARIES[which];
        @Nullable ZstdDictionary parsed = which < 0 ? null : PARSED[which];

        byte[] src = new byte[srcOffset + input.length];
        System.arraycopy(input, 0, src, srcOffset, input.length);
        // The destination is exactly the bound, so a frame that overran it would throw.
        byte[] dst = new byte[dstOffset + ZstdEncoder.maxFrameLength(input.length)];
        int n = ENCODERS[level].encode(src, srcOffset, input.length, dst, dstOffset, parsed);
        byte[] frame = Arrays.copyOfRange(dst, dstOffset, dstOffset + n);
        ZstdEncoderTest.checkProfile(frame, input.length, parsed);

        byte[] ours = new ZstdDecoder().decode(frame, 0, n, input.length, parsed, input.length);
        assertArrayEquals(input, ours, "our decoder");
        byte[] lib = new byte[input.length + 1];
        int m = LIBZSTD.decode(frame, n, lib, lib.length, dictionary);
        assertEquals(input.length, m, "libzstd decodes the frame");
        assertTrue(Arrays.equals(input, 0, input.length, lib, 0, m), "libzstd");
    }
}
