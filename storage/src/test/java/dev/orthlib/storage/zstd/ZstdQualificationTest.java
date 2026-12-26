package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdDictCompress;
import com.github.luben.zstd.ZstdDictDecompress;
import dev.orthlib.storage.Dictionary;
import dev.orthlib.storage.EngineCodecs;
import dev.orthlib.storage.Key;
import dev.orthlib.storage.ReadResult;
import dev.orthlib.storage.StorageConfig;
import dev.orthlib.storage.StorageGroup;
import dev.orthlib.storage.Store;
import dev.orthlib.storage.StoreSpec;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.stream.Stream;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The codec 2 qualification bench (phase 4): our encoder against codec 1 (raw deflate level 6 with the store's
 * dictionary as its preset, exactly as the engine writes it) and against libzstd, on the cube and column records of
 * several worlds, with Cubature's shipped dictionaries. For each world, kind and codec it reports the stored bytes a
 * record, the encode and decode time a record in the thread's CPU time ({@code ThreadMXBean}; the median of five
 * passes after one to warm up, the codecs in a new order each pass), and the bytes allocated a record. Every frame is
 * decoded by our decoder and compared with its input, and by libzstd (ours) or our decoder (libzstd's).
 *
 * <p>Opt-in: {@code -Pzstd.qualify=<folder>}, a folder with {@code dicts/cubes.dict}, {@code dicts/columns.dict}, and
 * {@code regions/<world>/} copies of storage groups (a {@code regions.manifest} with {@code cubes/} and
 * {@code columns/}); with {@code -Pzstd.corpus=<folder>}, worlds in the OpenCubicChunks layout join them. Only copies
 * are read. The tables go to standard output and to {@code storage/build/zstd-qualify/}.
 */
class ZstdQualificationTest {
    private static final int MAX_CUBES = 8000;
    private static final int MAX_COLUMNS = 2000;
    private static final int PASSES = 5;
    private static final int[] OUR_LEVELS = {1, 2, 3, 4, 5, 6, 7, 8, 9};
    private static final int[] LIB_LEVELS = {3, 5, 7, 9, 12, 19};
    /** The engine's own paths: 0 for codec 1, else codec 2 at that level. */
    private static final int[] ENGINE_LEVELS = {0, 3, 4, 5};
    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    /** One codec's figures on one sample: average stored bytes and on-disk record bytes, µs and bytes a record. */
    record Row(String world, String kind, String codec, int records, double rawBytes, double stored, double onDisk,
            double encodeMicros, double decodeMicros, double encodeAlloc, double decodeAlloc) {
    }

    @Test
    void qualify() throws Exception {
        String q = System.getProperty("zstd.qualify");
        Assumptions.assumeTrue(q != null, "set -Pzstd.qualify to run the qualification bench");
        Assumptions.assumeTrue(System.getProperty("zstd.qualify.sizes") == null, "sizes only");
        Path folder = Path.of(q);
        byte[] cubeDict = Files.readAllBytes(folder.resolve("dicts/cubes.dict"));
        byte[] columnDict = Files.readAllBytes(folder.resolve("dicts/columns.dict"));
        Map<String, List<byte[]>[]> worlds = worlds(folder, cubeDict, columnDict);
        Path out = Path.of("build/zstd-qualify");
        Files.createDirectories(out);
        bench(worlds, cubeDict, columnDict, out);
    }

    /**
     * Each record's stored bytes with codec 1 and with our encoder at levels 3 and 5, untimed, for studying the
     * per-record choice: {@code -Pzstd.qualify.sizes=1}.
     */
    @Test
    void sizes() throws Exception {
        String q = System.getProperty("zstd.qualify");
        Assumptions.assumeTrue(q != null && System.getProperty("zstd.qualify.sizes") != null, "sizes run only");
        Path folder = Path.of(q);
        byte[] cubeDict = Files.readAllBytes(folder.resolve("dicts/cubes.dict"));
        byte[] columnDict = Files.readAllBytes(folder.resolve("dicts/columns.dict"));
        Map<String, List<byte[]>[]> worlds = worlds(folder, cubeDict, columnDict);
        Path out = Path.of("build/zstd-qualify");
        Files.createDirectories(out);
        try (PrintStream log = new PrintStream(Files.newOutputStream(out.resolve("sizes.tsv")))) {
            log.println("world\tkind\traw\tdeflate\tours3\tours5");
            for (var e : worlds.entrySet()) {
                for (int k = 0; k < 2; k++) {
                    byte[] dict = k == 0 ? cubeDict : columnDict;
                    ZstdDictionary parsed = ZstdDictionary.parse(dict);
                    byte[] preset = Arrays.copyOfRange(dict, Math.max(0, dict.length - 32768), dict.length);
                    Deflater deflater = new Deflater(6, true);
                    ZstdEncoder l3 = new ZstdEncoder(3);
                    ZstdEncoder l5 = new ZstdEncoder(5);
                    for (byte[] in : e.getValue()[k]) {
                        deflater.reset();
                        deflater.setDictionary(preset);
                        deflater.setInput(in);
                        deflater.finish();
                        byte[] dst = new byte[ZstdEncoder.maxFrameLength(in.length) + 64];
                        int n = 0;
                        while (!deflater.finished()) n += deflater.deflate(dst, n, dst.length - n);
                        log.printf("%s\t%s\t%d\t%d\t%d\t%d%n", e.getKey(), k == 0 ? "cubes" : "columns", in.length, n,
                                l3.encode(in, 0, in.length, parsed).length, l5.encode(in, 0, in.length, parsed).length);
                    }
                    deflater.end();
                }
            }
        }
    }

    private static Map<String, List<byte[]>[]> worlds(Path folder, byte[] cubeDict, byte[] columnDict)
            throws IOException {
        Map<String, List<byte[]>[]> worlds = new LinkedHashMap<>();
        String corpus = System.getProperty("zstd.corpus");
        if (corpus != null) {
            for (Path w : LocalCorpora.worlds(Path.of(corpus))) {
                long[] total = new long[1];
                @SuppressWarnings({"unchecked", "rawtypes"})
                List<byte[]>[] kinds = new List[] {LocalCorpora.entries(w, true, MAX_CUBES, total),
                    LocalCorpora.entries(w, false, MAX_COLUMNS, total)};
                worlds.put(w.getFileName().toString(), kinds);
            }
        }
        try (Stream<Path> s = Files.list(folder.resolve("regions"))) {
            for (Path w : s.filter(p -> Files.isRegularFile(p.resolve("regions.manifest"))).sorted().toList()) {
                worlds.put(w.getFileName().toString(), readGroup(w, cubeDict, columnDict));
            }
        }
        return worlds;
    }

    private static void bench(Map<String, List<byte[]>[]> worlds, byte[] cubeDict, byte[] columnDict, Path out)
            throws Exception {
        List<Row> rows = new ArrayList<>();
        try (PrintStream log = new PrintStream(Files.newOutputStream(out.resolve("rows.tsv")))) {
            log.println("world\tkind\tcodec\trecords\traw\tstored\tonDisk\tencodeUs\tdecodeUs\tencodeAllocB\tdecodeAllocB");
            for (var e : worlds.entrySet()) {
                for (int k = 0; k < 2; k++) {
                    List<byte[]> sample = e.getValue()[k];
                    if (sample.isEmpty()) continue;
                    String kind = k == 0 ? "cubes" : "columns";
                    for (Row r : bench(e.getKey(), kind, sample, k == 0 ? cubeDict : columnDict)) {
                        rows.add(r);
                        String line = String.format(Locale.ROOT, "%s\t%s\t%s\t%d\t%.1f\t%.2f\t%.2f\t%.2f\t%.2f\t%.0f\t%.0f",
                                r.world, r.kind, r.codec, r.records, r.rawBytes, r.stored, r.onDisk, r.encodeMicros,
                                r.decodeMicros, r.encodeAlloc, r.decodeAlloc);
                        log.println(line);
                        log.flush();
                        System.out.println(line);
                    }
                }
            }
        }
    }

    /** Every record of a storage group copy (codec 1 today), through the library's own read path. */
    private static List<byte[]>[] readGroup(Path w, byte[] cubeDict, byte[] columnDict) throws IOException {
        StoreSpec cubeSpec = StoreSpec.threeAxis("cubes", "cube");
        StoreSpec columnSpec = StoreSpec.twoAxis("columns", "colm");
        List<byte[]> cubes;
        List<byte[]> columns;
        StorageConfig config = StorageConfig.builder("cubature:regions").store(cubeSpec, Dictionary.of(cubeDict))
                .store(columnSpec, Dictionary.of(columnDict)).readOnly(true).build();
        try (StorageGroup g = StorageGroup.open(w, config)) {
            cubes = readStore(g.store("cubes"), w.resolve("cubes"), 3, 16, MAX_CUBES);
            columns = readStore(g.store("columns"), w.resolve("columns"), 2, 32, MAX_COLUMNS);
        }
        @SuppressWarnings({"unchecked", "rawtypes"})
        List<byte[]>[] kinds = new List[] {cubes, columns};
        return kinds;
    }

    /** Up to {@code max} records of a store, spread evenly over all of its keys in file and key order. */
    private static List<byte[]> readStore(Store store, Path dir, int axes, int edge, int max) throws IOException {
        List<Key> present = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = s.filter(p -> p.toString().endsWith(".region")).sorted().toList();
        }
        for (Path f : files) {
            String[] parts = f.getFileName().toString().split("\\.");
            int rx = Integer.parseInt(parts[0]);
            int ry = axes == 3 ? Integer.parseInt(parts[1]) : 0;
            int rz = Integer.parseInt(parts[axes == 3 ? 2 : 1]);
            for (int a = 0; a < edge; a++) {
                for (int b = 0; b < (axes == 3 ? edge : 1); b++) {
                    for (int c = 0; c < edge; c++) {
                        Key key = axes == 3 ? Key.of(rx * edge + a, ry * edge + b, rz * edge + c)
                            : Key.of(rx * edge + a, rz * edge + c);
                        if (store.read(key) instanceof ReadResult.Present) present.add(key);
                    }
                }
            }
        }
        List<byte[]> out = new ArrayList<>();
        int n = Math.min(max, present.size());
        for (int k = 0; k < n; k++) {
            Key key = present.get((int) ((long) k * present.size() / n));
            if (store.read(key) instanceof ReadResult.Present p) out.add(p.value());
        }
        System.out.println(dir + ": " + present.size() + " records, " + out.size() + " sampled");
        return out;
    }

    private interface Codec {
        int encode(byte[] raw, byte[] dst) throws Exception;

        void decode(byte[] frame, int length, byte[] raw, byte[] dst) throws Exception;

        /** Bytes before the payload in what {@link #encode} writes (the engine rows' codec id). */
        default int prefix() {
            return 0;
        }

        /** A second decoder's check of every frame, untimed: ours for libzstd's frames, libzstd for ours. */
        default void check(byte[] frame, byte[] raw) throws Exception {
        }
    }

    /** A codec under test on one sample: its frames, sizes and timings. */
    private static final class Entry {
        final String name;
        final Codec codec;
        byte[][] frames = new byte[0][];
        long stored;
        long onDisk;
        final double[] encode = new double[PASSES];
        final double[] decode = new double[PASSES];
        long encodeAlloc;
        long decodeAlloc;

        Entry(String name, Codec codec) {
            this.name = name;
            this.codec = codec;
        }
    }

    private static List<Row> bench(String world, String kind, List<byte[]> sample, byte[] dict) throws Exception {
        int maxRaw = 0;
        long raw = 0;
        for (byte[] b : sample) {
            maxRaw = Math.max(maxRaw, b.length);
            raw += b.length;
        }
        double rawAverage = (double) raw / sample.size();
        ZstdDictionary parsed = ZstdDictionary.parse(dict);
        byte[] preset = Arrays.copyOfRange(dict, Math.max(0, dict.length - 32768), dict.length);
        List<Entry> entries = new ArrayList<>();
        List<AutoCloseable> open = new ArrayList<>();
        Deflater deflater = new Deflater(6, true);
        Inflater inflater = new Inflater(true);
        open.add(deflater::end);
        open.add(inflater::end);
        entries.add(new Entry("codec1-deflate6", new Codec() {
            @Override
            public int encode(byte[] in, byte[] dst) {
                deflater.reset();
                deflater.setDictionary(preset);
                deflater.setInput(in);
                deflater.finish();
                int n = 0;
                while (!deflater.finished()) n += deflater.deflate(dst, n, dst.length - n);
                return n;
            }

            @Override
            public void decode(byte[] frame, int length, byte[] in, byte[] dst) throws DataFormatException {
                inflater.reset();
                inflater.setDictionary(preset);
                inflater.setInput(frame, 0, length);
                int n = 0;
                while (n < in.length) n += inflater.inflate(dst, n, in.length - n);
            }
        }));
        Dictionary storeDict = Dictionary.of(dict);
        Map<String, EngineCodecs> engines = new LinkedHashMap<>();
        for (int level : ENGINE_LEVELS) {
            EngineCodecs engine = new EngineCodecs(level);
            open.add(engine);
            String name = level == 0 ? "engine-codec1" : "engine-zstd-L" + level;
            engines.put(name, engine);
            entries.add(new Entry(name, new Codec() {
                @Override
                public int encode(byte[] in, byte[] dst) {
                    return engine.encode(in, storeDict, dst);
                }

                @Override
                public void decode(byte[] frame, int length, byte[] in, byte[] dst) throws Exception {
                    byte[] out = EngineCodecs.decode(frame, length, in.length, storeDict);
                    System.arraycopy(out, 0, dst, 0, out.length);
                }

                @Override
                public int prefix() {
                    return 1;
                }
            }));
        }
        ZstdDecoder decoder = new ZstdDecoder();
        Libzstd.Decoder lib = new Libzstd.Decoder();
        open.add(lib);
        for (int level : OUR_LEVELS) {
            ZstdEncoder encoder = new ZstdEncoder(level);
            entries.add(new Entry("ours-L" + level, new Codec() {
                @Override
                public int encode(byte[] in, byte[] dst) {
                    return encoder.encode(in, 0, in.length, dst, 0, parsed);
                }

                @Override
                public void decode(byte[] frame, int length, byte[] in, byte[] dst) throws ZstdException {
                    decoder.decode(frame, 0, length, dst, 0, in.length, parsed, maxRawLimit(in));
                }

                @Override
                public void check(byte[] frame, byte[] in) {
                    byte[] back = new byte[in.length + 1];
                    int n = lib.decode(frame, frame.length, back, back.length, dict);
                    assertArrayEquals(in, Arrays.copyOf(back, Math.max(n, 0)), "libzstd reads our frame");
                }
            }));
        }
        ZstdDictDecompress dd = new ZstdDictDecompress(dict);
        ZstdDecompressCtx dctx = new ZstdDecompressCtx();
        open.add(dd);
        open.add(dctx);
        dctx.loadDict(dd);
        for (int level : LIB_LEVELS) {
            ZstdDictCompress cd = new ZstdDictCompress(dict, level);
            ZstdCompressCtx ctx = new ZstdCompressCtx();
            open.add(cd);
            open.add(ctx);
            ctx.setLevel(level);
            ctx.setChecksum(false);
            ctx.setContentSize(true);
            ctx.setDictID(true);
            ctx.loadDict(cd);
            entries.add(new Entry("libzstd-L" + level, new Codec() {
                @Override
                public int encode(byte[] in, byte[] dst) {
                    return ctx.compressByteArray(dst, 0, dst.length, in, 0, in.length);
                }

                @Override
                public void decode(byte[] frame, int length, byte[] in, byte[] dst) {
                    dctx.decompressByteArray(dst, 0, in.length, frame, 0, length);
                }

                @Override
                public void check(byte[] frame, byte[] in) throws ZstdException {
                    assertArrayEquals(in, decoder.decode(frame, 0, frame.length, in.length, parsed, in.length),
                            "our decoder reads libzstd's frame");
                }
            }));
        }
        try {
            byte[] dst = new byte[ZstdEncoder.maxFrameLength(maxRaw) + 1024];
            byte[] back = new byte[maxRaw + 64];
            for (Entry e : entries) prepare(e, sample, dst, back);
            // Pass 0 warms every codec up. Then each pass times every codec once, in an order of its own, so a change
            // in the host's speed (another process, the clock) falls on all codecs alike rather than on a few.
            SplittableRandom order = new SplittableRandom(world.hashCode() * 31L + kind.hashCode());
            int[] idx = new int[entries.size()];
            for (int pass = 0; pass < PASSES + 1; pass++) {
                for (int i = 0; i < idx.length; i++) idx[i] = i;
                for (int i = idx.length - 1; i > 0; i--) {
                    int j = order.nextInt(i + 1);
                    int t = idx[i];
                    idx[i] = idx[j];
                    idx[j] = t;
                }
                for (int i : idx) time(entries.get(i), sample, dst, back, pass);
            }
            for (var e : engines.entrySet()) {
                long[] c = e.getValue().counters();
                System.out.printf(Locale.ROOT, "%s %s %s: codec 2 %d, failed %d, small frames to codec 1 %d%n",
                        world, kind, e.getKey(), c[0], c[1], c[2]);
            }
        } finally {
            for (int i = open.size() - 1; i >= 0; i--) open.get(i).close();
        }
        List<Row> rows = new ArrayList<>();
        int n = sample.size();
        for (Entry e : entries) {
            Arrays.sort(e.encode);
            Arrays.sort(e.decode);
            rows.add(new Row(world, kind, e.name, n, rawAverage, (double) e.stored / n, (double) e.onDisk / n,
                    e.encode[PASSES / 2], e.decode[PASSES / 2], (double) e.encodeAlloc / PASSES / n,
                    (double) e.decodeAlloc / PASSES / n));
        }
        return rows;
    }

    private static int maxRawLimit(byte[] in) {
        return Math.max(in.length, 1);
    }

    /** Makes and keeps an entry's frames, each checked by a round trip and by the second decoder; counts sizes. */
    private static void prepare(Entry e, List<byte[]> sample, byte[] dst, byte[] back) throws Exception {
        int n = sample.size();
        e.frames = new byte[n][];
        int prefix = e.codec.prefix();
        for (int i = 0; i < n; i++) {
            byte[] in = sample.get(i);
            int len = e.codec.encode(in, dst);
            e.frames[i] = Arrays.copyOf(dst, prefix + len);
            e.stored += len;
            // A v1 record: the 32-byte header and the payload, in 64-byte units.
            e.onDisk += (32L + len + 63) / 64 * 64;
            e.codec.decode(e.frames[i], len, in, back);
            assertArrayEquals(in, Arrays.copyOf(back, in.length), e.name + " round trip, record " + i);
            if (prefix == 0) e.codec.check(e.frames[i], in);
        }
    }

    /** One pass of an entry: every record encoded, then every frame decoded, in this thread's CPU time. */
    private static void time(Entry e, List<byte[]> sample, byte[] dst, byte[] back, int pass) throws Exception {
        int n = sample.size();
        int prefix = e.codec.prefix();
        byte[][] frames = e.frames;
        Codec codec = e.codec;
        long a0 = THREADS.getCurrentThreadAllocatedBytes();
        long t0 = THREADS.getCurrentThreadCpuTime();
        for (int i = 0; i < n; i++) codec.encode(sample.get(i), dst);
        long t1 = THREADS.getCurrentThreadCpuTime();
        long a1 = THREADS.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < n; i++) codec.decode(frames[i], frames[i].length - prefix, sample.get(i), back);
        long t2 = THREADS.getCurrentThreadCpuTime();
        long a2 = THREADS.getCurrentThreadAllocatedBytes();
        if (pass == 0) return;
        e.encode[pass - 1] = (t1 - t0) / 1e3 / n;
        e.decode[pass - 1] = (t2 - t1) / 1e3 / n;
        e.encodeAlloc += a1 - a0;
        e.decodeAlloc += a2 - a1;
    }
}
