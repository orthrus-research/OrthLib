package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import io.airlift.compress.v3.zstd.ZstdJavaCompressor;
import io.airlift.compress.v3.zstd.ZstdJavaDecompressor;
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
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The encoder on a fixed general corpus, Silesia, beside libzstd (zstd-jni) at the same levels and aircompressor's
 * pure-Java zstd encoder (one level, 3): each file is one frame with no dictionary. For each file and codec it reports
 * the frame size, the ratio, and encode and decode speed on one thread in MB of input per CPU second (the median of
 * three runs; the total row sums the medians). Every frame is
 * decoded and compared with its input: ours by our decoder and by libzstd, the others by their own decoder and by
 * libzstd.
 *
 * <p>Our encoder is tuned for region records, kilobytes each: its hash table has 2^15 heads and its chains reach back
 * 128 KiB at most, where libzstd's levels grow both with the input. On files of megabytes that costs it ratio; the
 * report says so beside the figures.
 *
 * <p>Opt-in: {@code -Pzstd.silesia=<folder>}, a folder with the corpus's twelve files. Only reads them. The table goes
 * to standard output and to {@code storage/build/zstd-qualify/silesia.tsv}.
 */
class ZstdSilesiaBenchTest {
    private static final int[] LEVELS = {1, 2, 3, 4, 5, 6, 7, 8, 9};
    private static final int RUNS = 3;
    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    interface Codec {
        byte[] encode(byte[] in);

        /** Decodes with the codec's own decoder. */
        byte[] decode(byte[] frame, int rawLength) throws Exception;
    }

    record Row(String file, String codec, long raw, long size, double encodeMBps, double decodeMBps) {}

    @Test
    void silesia() throws Exception {
        String folder = System.getProperty("zstd.silesia");
        Assumptions.assumeTrue(folder != null, "set -Pzstd.silesia=<folder> to run the Silesia bench");
        List<Path> files;
        try (Stream<Path> s = Files.list(Path.of(folder))) {
            files = s.filter(Files::isRegularFile).sorted().toList();
        }
        Map<String, Codec> codecs = new LinkedHashMap<>();
        for (int level : LEVELS) {
            ZstdEncoder e = new ZstdEncoder(level);
            codecs.put("ours-L" + level, new Codec() {
                @Override
                public byte[] encode(byte[] in) {
                    return e.encode(in, 0, in.length, null);
                }

                @Override
                public byte[] decode(byte[] frame, int rawLength) throws ZstdException {
                    return new ZstdDecoder().decode(frame, 0, frame.length, rawLength, null, rawLength);
                }
            });
        }
        Libzstd.Decoder lib = new Libzstd.Decoder();
        for (int level : LEVELS) {
            codecs.put("libzstd-L" + level, new Codec() {
                @Override
                public byte[] encode(byte[] in) {
                    return Libzstd.compress(in, level, null);
                }

                @Override
                public byte[] decode(byte[] frame, int rawLength) {
                    return libDecode(lib, frame, rawLength);
                }
            });
        }
        ZstdJavaCompressor air = new ZstdJavaCompressor();
        ZstdJavaDecompressor airDecoder = new ZstdJavaDecompressor();
        codecs.put("aircompressor-L3", new Codec() {
            @Override
            public byte[] encode(byte[] in) {
                byte[] out = new byte[air.maxCompressedLength(in.length)];
                return Arrays.copyOf(out, air.compress(in, 0, in.length, out, 0, out.length));
            }

            @Override
            public byte[] decode(byte[] frame, int rawLength) {
                byte[] out = new byte[rawLength];
                assertEquals(rawLength, airDecoder.decompress(frame, 0, frame.length, out, 0, rawLength));
                return out;
            }
        });

        // Warm every codec on the smallest file first, so the figures are of compiled code.
        Path smallest = files.stream().min((a, b) -> Long.compare(a.toFile().length(), b.toFile().length()))
                .orElseThrow();
        byte[] warm = Files.readAllBytes(smallest);
        for (Codec c : codecs.values()) c.decode(c.encode(warm), warm.length);

        List<Row> rows = new ArrayList<>();
        Map<String, long[]> totals = new LinkedHashMap<>();
        for (Path f : files) {
            byte[] in = Files.readAllBytes(f);
            for (Map.Entry<String, Codec> e : codecs.entrySet()) {
                Codec c = e.getValue();
                // The median of three encodes and of three decodes.
                long[] enc = new long[RUNS];
                long[] dec = new long[RUNS];
                byte[] frame = new byte[0];
                for (int run = 0; run < RUNS; run++) {
                    long t0 = THREADS.getCurrentThreadCpuTime();
                    frame = c.encode(in);
                    long t1 = THREADS.getCurrentThreadCpuTime();
                    byte[] out = c.decode(frame, in.length);
                    long t2 = THREADS.getCurrentThreadCpuTime();
                    assertArrayEquals(in, out, e.getKey() + " on " + f.getFileName());
                    enc[run] = t1 - t0;
                    dec[run] = t2 - t1;
                }
                Arrays.sort(enc);
                Arrays.sort(dec);
                // libzstd, the reference decoder, reads every frame as well.
                assertArrayEquals(in, libDecode(lib, frame, in.length), "libzstd reads " + e.getKey());
                rows.add(new Row(f.getFileName().toString(), e.getKey(), in.length, frame.length,
                        mbps(in.length, enc[RUNS / 2]), mbps(in.length, dec[RUNS / 2])));
                long[] t = totals.computeIfAbsent(e.getKey(), k -> new long[4]);
                t[0] += in.length;
                t[1] += frame.length;
                t[2] += enc[RUNS / 2];
                t[3] += dec[RUNS / 2];
            }
        }
        lib.close();
        for (Map.Entry<String, long[]> e : totals.entrySet()) {
            long[] t = e.getValue();
            rows.add(new Row("total", e.getKey(), t[0], t[1], mbps(t[0], t[2]), mbps(t[0], t[3])));
        }
        Path out = Path.of("build", "zstd-qualify");
        Files.createDirectories(out);
        try (PrintStream p = new PrintStream(Files.newOutputStream(out.resolve("silesia.tsv")), true, "UTF-8")) {
            print(p, rows);
        }
        print(System.out, rows);
    }

    private static byte[] libDecode(Libzstd.Decoder lib, byte[] frame, int rawLength) {
        byte[] out = new byte[rawLength + 1];
        assertEquals(rawLength, lib.decode(frame, frame.length, out, out.length, null), "libzstd decodes");
        return Arrays.copyOf(out, rawLength);
    }

    private static double mbps(long bytes, long nanos) {
        return nanos <= 0 ? Double.NaN : bytes / 1e6 / (nanos / 1e9);
    }

    private static void print(PrintStream p, List<Row> rows) throws IOException {
        p.println("file\tcodec\traw\tsize\tratio\tencode_MBps\tdecode_MBps");
        for (Row r : rows) {
            p.printf(Locale.ROOT, "%s\t%s\t%d\t%d\t%.3f\t%.1f\t%.1f%n", r.file(), r.codec(), r.raw(), r.size(),
                    (double) r.raw() / r.size(), r.encodeMBps(), r.decodeMBps());
        }
    }
}
