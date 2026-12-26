package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * The optional local runs over corpora that are not in the repository (README.md in this folder says how to make
 * them):
 *
 * <ul>
 *   <li>{@code zstd.decodecorpus}: a folder of decodecorpus sets, each with {@code z/} (frames, and {@code dictionary}
 *       when the set uses one) and {@code o/} (their decoded content). Every frame must decode to its content, and
 *       libzstd must agree.
 *   <li>{@code zstd.corpus}: a folder of world copies. Their cube and column records are compressed by libzstd at
 *       every level from 1 to 19, with no dictionary and with a 64 KiB dictionary trained on the other worlds, and
 *       every frame must decode to its record.
 * </ul>
 */
class ZstdCorpusTest {
    private static final int MAX_RAW = 32 << 20;

    @Test
    @EnabledIfSystemProperty(named = "zstd.decodecorpus", matches = ".+")
    void decodecorpusFrames() throws IOException, ZstdException {
        Path root = Path.of(System.getProperty("zstd.decodecorpus"));
        List<Path> sets;
        try (Stream<Path> s = Files.list(root)) {
            sets = s.filter(p -> Files.isDirectory(p.resolve("z"))).sorted().toList();
        }
        assertTrue(!sets.isEmpty(), "no decodecorpus sets in " + root);
        ZstdDecoder decoder = new ZstdDecoder();
        long frames = 0;
        long bytes = 0;
        long singleSegment = 0;
        try (Libzstd.Decoder oracle = new Libzstd.Decoder()) {
            for (Path set : sets) {
                Path dictFile = set.resolve("z").resolve("dictionary");
                byte[] dictBytes = Files.isRegularFile(dictFile) ? Files.readAllBytes(dictFile) : null;
                ZstdDictionary dictionary = dictBytes == null ? null : ZstdDictionary.parse(dictBytes);
                List<Path> files;
                try (Stream<Path> s = Files.list(set.resolve("z"))) {
                    files = s.filter(p -> p.getFileName().toString().endsWith(".zst")).sorted().toList();
                }
                for (Path f : files) {
                    byte[] frame = LocalCorpora.withoutChecksum(Files.readAllBytes(f));
                    String name = f.getFileName().toString();
                    byte[] raw = Files.readAllBytes(set.resolve("o").resolve(name.substring(0, name.length() - 4)));
                    byte[] ours;
                    try {
                        ours = decoder.decode(frame, 0, frame.length, raw.length, dictionary, Integer.MAX_VALUE);
                    } catch (ZstdException e) {
                        throw new AssertionError(set.getFileName() + "/" + name + ": " + e.reason() + " " + e.getMessage(), e);
                    }
                    if (!Arrays.equals(raw, ours)) throw new AssertionError(set.getFileName() + "/" + name + " differs");
                    byte[] theirs = new byte[raw.length];
                    assertEquals(raw.length, oracle.decode(frame, frame.length, theirs, raw.length, dictBytes), name);
                    frames++;
                    bytes += raw.length;
                    if ((frame[4] & 0x20) != 0) singleSegment++;
                }
            }
        }
        System.out.printf("decodecorpus: %,d frames (%,d single-segment), %,d bytes, all equal%n", frames, singleSegment, bytes);
    }

    @Test
    @EnabledIfSystemProperty(named = "zstd.corpus", matches = ".+")
    void worldRecordsAtEveryLevel() throws IOException, ZstdException {
        Path root = Path.of(System.getProperty("zstd.corpus"));
        List<Path> worlds = LocalCorpora.worlds(root);
        assertTrue(worlds.size() >= 2, "need at least two worlds in " + root);
        int perWorld = Integer.getInteger("zstd.corpus.perWorld", 2000);
        ZstdDecoder decoder = new ZstdDecoder();
        for (boolean cubes : new boolean[] {true, false}) {
            List<List<byte[]>> all = new ArrayList<>();
            long[] counts = new long[worlds.size()];
            for (int w = 0; w < worlds.size(); w++) {
                long[] total = new long[1];
                all.add(LocalCorpora.entries(worlds.get(w), cubes, 6_000, total));
                counts[w] = total[0];
            }
            for (int i = 0; i < worlds.size(); i++) {
                // Cross-world dictionary: trained on the other worlds, never on the world under test.
                List<byte[]> pool = new ArrayList<>();
                for (int j = 0; j < worlds.size(); j++) if (j != i) pool.addAll(all.get(j));
                byte[] dictBytes = Libzstd.train(LocalCorpora.stride(pool, 18_000), 64 << 10);
                ZstdDictionary dictionary = ZstdDictionary.parse(dictBytes);
                // The test records are the odd half of the selection, the pool of the other worlds' all of theirs.
                List<byte[]> odd = new ArrayList<>();
                for (int k = 1; k < all.get(i).size(); k += 2) odd.add(all.get(i).get(k));
                List<byte[]> test = LocalCorpora.stride(odd, cubes ? perWorld : perWorld / 4);
                long frames = 0;
                for (int level = 1; level <= 19; level++) {
                    for (byte[] raw : test) {
                        check(decoder, raw, Libzstd.compress(raw, level, null), null);
                        check(decoder, raw, Libzstd.compress(raw, level, dictBytes), dictionary);
                        frames += 2;
                    }
                }
                System.out.printf("%s %s: %,d of %,d records, levels 1-19, no dictionary and 64 KiB dictionary %d: %,d frames equal%n",
                    worlds.get(i).getFileName(), cubes ? "cubes" : "columns", test.size(), counts[i],
                    Integer.toUnsignedLong(dictionary.id()), frames);
            }
        }
    }

    private static void check(ZstdDecoder decoder, byte[] raw, byte[] frame, ZstdDictionary dictionary) throws ZstdException {
        byte[] out = decoder.decode(frame, 0, frame.length, raw.length, dictionary, MAX_RAW);
        if (!Arrays.equals(raw, out)) throw new AssertionError("decoded record differs");
    }
}
