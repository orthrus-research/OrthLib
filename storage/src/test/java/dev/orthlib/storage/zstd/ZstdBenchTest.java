package dev.orthlib.storage.zstd;

import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdDictDecompress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Decode time of our decoder against libzstd (through zstd-jni) on one thread, per record, for cube records at the
 * v1 candidate setting (level 7, 64 KiB dictionary) and a few others. Runs only with {@code zstd.bench}; with {@code
 * zstd.corpus} it uses world copies (dictionaries trained on the other worlds), otherwise generated cubes.
 */
@EnabledIfSystemProperty(named = "zstd.bench", matches = ".+")
class ZstdBenchTest {
    private static final int ROUNDS = 15;

    @Test
    void decodeTime() throws Exception {
        String corpus = System.getProperty("zstd.corpus");
        List<String> names = new ArrayList<>();
        List<List<byte[]>> tests = new ArrayList<>();
        List<byte[]> dictionaries = new ArrayList<>();
        if (corpus != null) {
            List<Path> worlds = LocalCorpora.worlds(Path.of(corpus));
            List<List<byte[]>> all = new ArrayList<>();
            for (Path w : worlds) all.add(LocalCorpora.entries(w, true, 8000, new long[1]));
            for (int i = 0; i < worlds.size(); i++) {
                List<byte[]> pool = new ArrayList<>();
                for (int j = 0; j < worlds.size(); j++) if (j != i) pool.addAll(all.get(j));
                dictionaries.add(Libzstd.train(LocalCorpora.stride(pool, 18_000), 64 << 10));
                List<byte[]> odd = new ArrayList<>();
                for (int k = 1; k < all.get(i).size(); k += 2) odd.add(all.get(i).get(k));
                tests.add(odd);
                names.add(worlds.get(i).getFileName().toString());
            }
        } else {
            dictionaries.add(Libzstd.train(TestData.cubes(21, 3000), 64 << 10));
            tests.add(TestData.cubes(22, 4000));
            names.add("generated");
        }
        System.out.printf("%-10s %-22s %8s %8s %10s %10s %6s%n", "world", "setting", "cubes", "avg B", "ours µs", "libzstd µs", "ratio");
        for (int w = 0; w < tests.size(); w++) {
            for (int[] setting : new int[][] {{7, 1}, {3, 1}, {19, 1}, {3, 0}, {7, 0}}) {
                bench(names.get(w), tests.get(w), setting[0], setting[1] == 1 ? dictionaries.get(w) : null);
            }
        }
    }

    private static void bench(String world, List<byte[]> raws, int level, byte[] dict) throws Exception {
        int n = raws.size();
        byte[][] frames = new byte[n][];
        long stored = 0;
        int max = 0;
        for (int i = 0; i < n; i++) {
            frames[i] = Libzstd.compress(raws.get(i), level, dict);
            stored += frames[i].length;
            max = Math.max(max, raws.get(i).length);
        }
        ZstdDictionary parsed = dict == null ? null : ZstdDictionary.parse(dict);
        ZstdDecoder ours = new ZstdDecoder();
        byte[] out = new byte[max];
        long[] oursTimes = new long[ROUNDS];
        long[] theirsTimes = new long[ROUNDS];
        try (ZstdDictDecompress ddict = dict == null ? null : new ZstdDictDecompress(dict);
                ZstdDecompressCtx ctx = new ZstdDecompressCtx()) {
            if (ddict != null) ctx.loadDict(ddict);
            // Warm-up, and a check that both agree on every record.
            for (int k = 0; k < 3; k++) {
                for (int i = 0; i < n; i++) {
                    int len = raws.get(i).length;
                    ours.decode(frames[i], 0, frames[i].length, out, 0, len, parsed, 32 << 20);
                    if (!Arrays.equals(out, 0, len, raws.get(i), 0, len)) throw new AssertionError("record " + i + " differs");
                    if (ctx.decompressByteArray(out, 0, len, frames[i], 0, frames[i].length) != len) throw new AssertionError();
                }
            }
            long sink = 0;
            for (int round = 0; round < ROUNDS; round++) {
                long t0 = System.nanoTime();
                for (int i = 0; i < n; i++) sink += ours.decode(frames[i], 0, frames[i].length, out, 0, raws.get(i).length, parsed, 32 << 20);
                long t1 = System.nanoTime();
                for (int i = 0; i < n; i++) sink += ctx.decompressByteArray(out, 0, raws.get(i).length, frames[i], 0, frames[i].length);
                long t2 = System.nanoTime();
                oursTimes[round] = t1 - t0;
                theirsTimes[round] = t2 - t1;
            }
            if (sink == 42) System.out.print("");
        }
        Arrays.sort(oursTimes);
        Arrays.sort(theirsTimes);
        double o = oursTimes[ROUNDS / 2] / 1e3 / n;
        double t = theirsTimes[ROUNDS / 2] / 1e3 / n;
        System.out.printf("%-10s %-22s %,8d %8.1f %10.2f %10.2f %6.2f%n", world,
            "L" + level + (dict == null ? ", no dictionary" : ", 64 KiB dictionary"), n, (double) stored / n, o, t, o / t);
    }
}
