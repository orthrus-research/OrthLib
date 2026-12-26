package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * A differential fuzzer for the encoder: random inputs (mutated cube records, spliced shapes, byte noise of every
 * small size, long runs, inputs that repeat the dictionary) at random levels, with and without dictionaries. Every
 * frame must be in the v1 profile, within {@link ZstdEncoder#maxFrameLength}, and decode to its input with both our
 * decoder and libzstd. One encoder per level is reused throughout, so state left by one frame that changed the next
 * would show.
 *
 * <p>The build runs 20,000 executions; {@code -Pzstd.encoder.fuzz.executions=N} and {@code -Pzstd.fuzz.seed=S} run
 * more or another seed.
 */
class ZstdEncoderFuzzTest {
    @Test
    void fuzz() throws Exception {
        long executions = Long.getLong("zstd.encoder.fuzz.executions", 20_000);
        long seed = Long.getLong("zstd.fuzz.seed", 1);
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(120 + executions / 1000), () -> run(executions, seed));
    }

    private static void run(long executions, long seed) throws Exception {
        SplittableRandom r = new SplittableRandom(seed);
        List<byte[]> cubes = TestData.cubes(seed + 100, 300);
        List<byte[]> dictionaries = new ArrayList<>();
        List<ZstdDictionary> parsed = new ArrayList<>();
        for (int size : new int[] {8 << 10, 32 << 10}) {
            byte[] d = Libzstd.train(TestData.cubes(seed + 200 + size, 1500), size);
            dictionaries.add(d);
            parsed.add(ZstdDictionary.parse(d));
        }
        ZstdEncoder[] encoders = new ZstdEncoder[ZstdEncoder.MAX_LEVEL + 1];
        for (int l = ZstdEncoder.MIN_LEVEL; l <= ZstdEncoder.MAX_LEVEL; l++) encoders[l] = new ZstdEncoder(l);
        ZstdDecoder decoder = new ZstdDecoder();
        long bytes = 0;
        try (Libzstd.Decoder lib = new Libzstd.Decoder()) {
            for (long e = 0; e < executions; e++) {
                byte[] in = input(r, cubes, dictionaries);
                int level = r.nextInt(ZstdEncoder.MIN_LEVEL, ZstdEncoder.MAX_LEVEL + 1);
                int d = r.nextInt(3) - 1;
                ZstdDictionary dict = d < 0 ? null : parsed.get(d);
                byte[] dictBytes = d < 0 ? null : dictionaries.get(d);
                byte[] frame = encoders[level].encode(in, 0, in.length, dict);
                String what = "execution " + e + " (seed " + seed + "), level " + level + ", dictionary " + d + ", "
                        + in.length + " bytes";
                assertTrue(frame.length <= ZstdEncoder.maxFrameLength(in.length), what);
                ZstdEncoderTest.checkProfile(frame, in.length, dict);
                byte[] ours = decoder.decode(frame, 0, frame.length, in.length, dict, 32 << 20);
                if (!Arrays.equals(in, ours)) Assertions.fail("our decoder differs: " + what);
                byte[] back = new byte[in.length + 1];
                int n = lib.decode(frame, frame.length, back, back.length, dictBytes);
                if (n != in.length || !Arrays.equals(in, 0, n, back, 0, n)) Assertions.fail("libzstd differs: " + what);
                bytes += in.length;
            }
        }
        System.out.printf("encoder fuzz: %d executions, %d input bytes, seed %d%n", executions, bytes, seed);
    }

    private static byte[] input(SplittableRandom r, List<byte[]> cubes, List<byte[]> dictionaries) {
        return switch (r.nextInt(8)) {
            case 0 -> mutate(r, cubes.get(r.nextInt(cubes.size())).clone());
            case 1 -> cubes.get(r.nextInt(cubes.size()));
            case 2 -> TestData.noise(r, r.nextInt(0, 80));
            case 3 -> {
                // Pieces of the dictionaries, so matches reach into them at every offset.
                byte[] d = dictionaries.get(r.nextInt(dictionaries.size()));
                int n = r.nextInt(1, 6000);
                byte[] out = new byte[n];
                int p = 0;
                while (p < n) {
                    int from = r.nextInt(8, d.length - 1);
                    int len = Math.min(n - p, r.nextInt(1, Math.min(300, d.length - from)));
                    System.arraycopy(d, from, out, p, len);
                    p += len;
                    if (p < n && r.nextInt(3) == 0) out[p++] = (byte) r.nextInt();
                }
                yield out;
            }
            case 4 -> {
                byte[] out = new byte[r.nextInt(0, 300_000)];
                Arrays.fill(out, (byte) r.nextInt());
                if (out.length > 0 && r.nextBoolean()) out[r.nextInt(out.length)] ^= 1;
                yield out;
            }
            case 5 -> splice(r, cubes);
            case 6 -> TestData.skewed(r, r.nextInt(0, 20_000));
            default -> TestData.runs(r, r.nextInt(0, 40_000));
        };
    }

    private static byte[] mutate(SplittableRandom r, byte[] b) {
        int edits = r.nextInt(1, 40);
        for (int i = 0; i < edits && b.length > 0; i++) {
            int p = r.nextInt(b.length);
            switch (r.nextInt(3)) {
                case 0 -> b[p] = (byte) r.nextInt();
                case 1 -> {
                    int len = Math.min(b.length - p, r.nextInt(1, 64));
                    int to = r.nextInt(b.length - len + 1);
                    System.arraycopy(b, p, b, to, len);
                }
                default -> Arrays.fill(b, p, Math.min(b.length, p + r.nextInt(1, 200)), (byte) 0);
            }
        }
        return r.nextInt(4) == 0 ? Arrays.copyOf(b, r.nextInt(b.length + 1)) : b;
    }

    private static byte[] splice(SplittableRandom r, List<byte[]> cubes) {
        int parts = r.nextInt(2, 60);
        byte[] out = new byte[0];
        for (int i = 0; i < parts; i++) {
            byte[] c = cubes.get(r.nextInt(cubes.size()));
            byte[] piece = switch (r.nextInt(3)) {
                case 0 -> c;
                case 1 -> TestData.noise(r, r.nextInt(1, 3000));
                default -> TestData.text(r, r.nextInt(1, 3000));
            };
            out = Arrays.copyOf(out, out.length + piece.length);
            System.arraycopy(piece, 0, out, out.length - piece.length, piece.length);
        }
        return out;
    }
}
