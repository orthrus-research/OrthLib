package dev.orthlib.storage.zstd;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * A differential mutation fuzzer: it mutates seed frames (and sometimes their dictionary, the raw length or the
 * limit), decodes each input with our decoder and with libzstd, and checks that every input gives the same bytes as
 * libzstd or a typed refusal. It also measures what each decode allocates. A run is reproducible from its seed and
 * thread count.
 *
 * <p>What counts as a failure:
 *
 * <ul>
 *   <li><b>divergence</b>: we return bytes, and libzstd refuses the input or returns other bytes;
 *   <li><b>crash</b>: our decoder throws anything other than {@link ZstdException};
 *   <li><b>allocation</b>: a decode allocates more than {@link #ALLOCATION_SLACK} bytes beyond its output array.
 * </ul>
 *
 * Inputs that libzstd decodes but we refuse are counted by reason and are not failures: the v1 profile refuses valid
 * zstd features on purpose, and a refusal is always allowed.
 */
final class ZstdFuzzer {
    /** What a decode may allocate beyond its output array: the refusal exception and its message. */
    static final long ALLOCATION_SLACK = 16 << 10;
    /** The output starts at a random offset below this, so that a write before it can be seen. */
    static final int MAX_DST_OFFSET = 100;
    /**
     * Bytes after the raw length that hold a canary through each decode. The decoder's wide copies may run ahead of
     * their position by less than {@link ZstdDecoder#PADDING} bytes, and only while that much room is left before
     * the raw length; this window is eight times wider.
     */
    static final int GUARD = 8 * ZstdDecoder.PADDING;
    private static final int MAX_RAW = 32 << 20;

    record Seed(byte[] frame, byte[] raw, byte @Nullable [] dictionary, @Nullable ZstdDictionary parsed) {
    }

    /** A failing input, kept so that it can be replayed. */
    record Failure(String kind, String detail, byte[] frame, int rawLength, int maxRaw, byte @Nullable [] dictionary) {
    }

    static final class Result {
        final AtomicLong executions = new AtomicLong();
        final AtomicLong bothDecoded = new AtomicLong();
        final AtomicLong bothRefused = new AtomicLong();
        final AtomicLong dictionaryMutations = new AtomicLong();
        final AtomicLong maxAllocation = new AtomicLong();
        final Map<ZstdException.Reason, AtomicLong> weRefusedTheyDecoded = new EnumMap<>(ZstdException.Reason.class);
        final ConcurrentLinkedQueue<Failure> failures = new ConcurrentLinkedQueue<>();
        final ConcurrentLinkedQueue<Failure> stricterSamples = new ConcurrentLinkedQueue<>();
        /** Refusals of inputs that libzstd decoded, by reason and message (digits dropped). */
        final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.LongAdder> stricterKinds =
            new java.util.concurrent.ConcurrentHashMap<>();
        final AtomicLong failureCount = new AtomicLong();

        Result() {
            for (ZstdException.Reason r : ZstdException.Reason.values()) weRefusedTheyDecoded.put(r, new AtomicLong());
        }

        @Override
        public String toString() {
            StringBuilder b = new StringBuilder();
            b.append(String.format("executions %,d: both decoded (same bytes) %,d, both refused %,d, dictionary mutations %,d%n",
                executions.get(), bothDecoded.get(), bothRefused.get(), dictionaryMutations.get()));
            b.append("  libzstd decoded, we refused:");
            weRefusedTheyDecoded.forEach((k, v) -> b.append(String.format(" %s %,d", k, v.get())));
            b.append(String.format("%n  failures (divergence, crash, stray write, allocation) %,d; largest allocation of one decode beyond its output %,d bytes",
                failureCount.get(), maxAllocation.get()));
            stricterKinds.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue().sum(), x.getValue().sum()))
                .forEach(e -> b.append(String.format("%n    %,12d  %s", e.getValue().sum(), e.getKey())));
            return b.toString();
        }
    }

    /** Seeds made from generated data only, so that a run needs nothing outside the repository. */
    static List<Seed> generatedSeeds() throws ZstdException {
        List<Seed> seeds = new ArrayList<>();
        SplittableRandom r = new SplittableRandom(11);
        List<byte[]> training = TestData.cubes(12, 1500);
        byte[] small = Libzstd.train(training, 8 << 10);
        byte[] large = Libzstd.train(training, 48 << 10);
        ZstdDictionary smallParsed = ZstdDictionary.parse(small);
        ZstdDictionary largeParsed = ZstdDictionary.parse(large);
        List<byte[]> cubes = TestData.cubes(13, 40);
        int[] levels = {-5, 1, 3, 7, 12, 19};
        for (int i = 0; i < cubes.size(); i++) {
            byte[] c = cubes.get(i);
            int level = levels[i % levels.length];
            seeds.add(new Seed(Libzstd.compress(c, level, null), c, null, null));
            seeds.add(new Seed(Libzstd.compress(c, level, small), c, small, smallParsed));
            seeds.add(new Seed(Libzstd.compress(c, level, large), c, large, largeParsed));
        }
        for (int size : new int[] {1, 20, 200, 2000, 9000, 40_000}) {
            for (byte[] raw : List.of(TestData.text(r, size), TestData.runs(r, size), TestData.skewed(r, size),
                    TestData.noise(r, Math.min(size, 3000)))) {
                for (int level : new int[] {1, 9, 19}) seeds.add(new Seed(Libzstd.compress(raw, level, null), raw, null, null));
            }
        }
        byte[] multi = TestData.runs(r, 300_000);
        seeds.add(new Seed(Libzstd.compress(multi, 3, null, 12), multi, null, null));
        byte[] multiText = TestData.text(r, 200_000);
        seeds.add(new Seed(Libzstd.compress(multiText, 19, null), multiText, null, null));
        // Matches that reach back to the first bytes of the dictionary's content.
        for (byte[] d : List.of(small, large)) {
            ZstdDictionary parsed = d == small ? smallParsed : largeParsed;
            byte[] raw = dictionaryStart(d, parsed, cubes.get(0));
            for (int level : new int[] {1, 7, 19}) seeds.add(new Seed(Libzstd.compress(raw, level, d), raw, d, parsed));
        }
        return seeds;
    }

    /** The first 300 bytes of a dictionary's content, then {@code tail}: frames of it copy from the content's start. */
    static byte[] dictionaryStart(byte[] dictionary, ZstdDictionary parsed, byte[] tail) {
        int start = dictionary.length - parsed.contentSize();
        byte[] raw = Arrays.copyOfRange(dictionary, start, start + 300 + tail.length);
        System.arraycopy(tail, 0, raw, 300, tail.length);
        return raw;
    }

    /**
     * The committed seeds: 300 frames that zstd 1.6.0's decodecorpus wrote (its random plain frames and frames
     * against its 8 KiB random dictionary), chosen because they reach the decoder's rarer paths: treeless literals,
     * RLE and repeat-mode sequence tables, the long-offset bit reload, copies out of the dictionary, multi-block
     * frames. Their checksums are removed. Their raw bytes come from libzstd.
     */
    static List<Seed> committedSeeds() throws IOException, ZstdException {
        byte[] pack;
        byte[] dict;
        try (var in = ZstdFuzzer.class.getResourceAsStream("decodecorpus-seeds.bin");
                var d = ZstdFuzzer.class.getResourceAsStream("decodecorpus-seeds.dict")) {
            if (in == null || d == null) throw new IOException("the committed decodecorpus seeds are missing");
            pack = in.readAllBytes();
            dict = d.readAllBytes();
        }
        ZstdDictionary parsed = ZstdDictionary.parse(dict);
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(pack).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if (b.getInt() != 0x3144535A) throw new IOException("decodecorpus-seeds.bin has the wrong magic");
        int count = b.getInt();
        List<Seed> seeds = new ArrayList<>(count);
        byte[] out = new byte[4 << 20];
        try (Libzstd.Decoder libzstd = new Libzstd.Decoder()) {
            for (int i = 0; i < count; i++) {
                boolean withDictionary = b.get() != 0;
                byte[] frame = new byte[b.getInt()];
                b.get(frame);
                byte[] d = withDictionary ? dict : null;
                int n = libzstd.decode(frame, frame.length, out, out.length, d);
                if (n < 0) throw new IOException("libzstd refuses committed seed " + i);
                seeds.add(new Seed(frame, Arrays.copyOf(out, n), d, withDictionary ? parsed : null));
            }
        }
        return seeds;
    }

    /** Up to {@code max} decodecorpus frames of at most 64 KiB of content, in the v1 profile (see LocalCorpora). */
    static List<Seed> decodecorpusSeeds(Path root, int max) throws IOException, ZstdException {
        List<Seed> seeds = new ArrayList<>();
        List<Path> sets;
        try (Stream<Path> s = Files.list(root)) {
            sets = s.filter(p -> Files.isDirectory(p.resolve("z"))).sorted().toList();
        }
        for (Path set : sets) {
            Path dictFile = set.resolve("z").resolve("dictionary");
            byte[] dict = Files.isRegularFile(dictFile) ? Files.readAllBytes(dictFile) : null;
            ZstdDictionary parsed = dict == null ? null : ZstdDictionary.parse(dict);
            List<Path> files;
            try (Stream<Path> s = Files.list(set.resolve("o"))) {
                files = s.filter(p -> {
                    try {
                        return Files.size(p) <= 64 << 10;
                    } catch (IOException e) {
                        return false;
                    }
                }).sorted().limit(max / Math.max(1, sets.size())).toList();
            }
            for (Path o : files) {
                byte[] raw = Files.readAllBytes(o);
                byte[] frame = LocalCorpora.withoutChecksum(Files.readAllBytes(set.resolve("z").resolve(o.getFileName() + ".zst")));
                seeds.add(new Seed(frame, raw, dict, parsed));
            }
        }
        return seeds;
    }

    static Result run(List<Seed> seeds, long executions, int threads, long seed) throws InterruptedException {
        Result result = new Result();
        int maxRaw = 0;
        for (Seed s : seeds) maxRaw = Math.max(maxRaw, s.raw.length);
        int bufferSize = maxRaw + 4096 + MAX_DST_OFFSET + GUARD;
        List<Thread> workers = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            long share = executions / threads + (t < executions % threads ? 1 : 0);
            SplittableRandom random = new SplittableRandom(seed * 1_000_003L + t);
            Thread w = Thread.ofPlatform().name("zstd-fuzz-" + t).daemon(true).unstarted(() -> work(seeds, share, random, bufferSize, result));
            workers.add(w);
            w.start();
        }
        for (Thread w : workers) w.join();
        return result;
    }

    private static final byte[] INTERESTING = {0, 1, 2, 3, 4, 7, 8, 0x0F, 0x10, 0x1F, 0x20, 0x3F, 0x40, 0x7F,
        (byte) 0x80, (byte) 0x81, (byte) 0xC0, (byte) 0xFE, (byte) 0xFF};

    private static void work(List<Seed> seeds, long executions, SplittableRandom r, int bufferSize, Result result) {
        var mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        ZstdDecoder ours = new ZstdDecoder();
        byte[] ourOut = new byte[bufferSize];
        byte[] theirOut = new byte[bufferSize];
        long localMaxAlloc = 0;
        try (Libzstd.Decoder theirs = new Libzstd.Decoder()) {
            for (long i = 0; i < executions; i++) {
                Seed s = seeds.get(r.nextInt(seeds.size()));
                byte[] frame = mutate(s.frame, seeds, r);
                int rawLength = s.raw.length;
                if (r.nextInt(20) == 0) {
                    rawLength = Math.max(0, Math.min(bufferSize - MAX_DST_OFFSET - GUARD - 1, rawLength + r.nextInt(-3, 4)));
                }
                int maxRaw = r.nextInt(20) == 0 ? r.nextInt(Math.max(1, rawLength * 2 + 1)) : MAX_RAW;
                byte[] dict = s.dictionary;
                ZstdDictionary parsed = s.parsed;
                boolean mutatedDictionary = false;
                int pick = r.nextInt(200);
                if (pick < 5 && dict != null) {
                    // A damaged dictionary, one execution in 40: ours must refuse it with a typed error or agree with
                    // libzstd.
                    dict = mutate(dict, List.of(), r);
                    mutatedDictionary = true;
                    result.dictionaryMutations.incrementAndGet();
                    try {
                        parsed = ZstdDictionary.parse(dict);
                    } catch (ZstdException e) {
                        parsed = null;
                    } catch (Throwable e) {
                        fail(result, "crash", "dictionary parse: " + e, frame, rawLength, maxRaw, dict);
                        continue;
                    }
                    if (parsed == null) {
                        result.executions.incrementAndGet();
                        continue;
                    }
                } else if (pick < 8) {
                    Seed other = seeds.get(r.nextInt(seeds.size()));
                    dict = other.dictionary;
                    parsed = other.parsed;
                }

                boolean allocating = r.nextInt(10) == 0;
                byte[] decoded = ourOut;
                // Everything before the output and a guard window after it holds a canary that the decode must leave.
                int dstOffset = r.nextInt(MAX_DST_OFFSET);
                int outputOffset = allocating ? 0 : dstOffset;
                byte canary = (byte) r.nextInt();
                int guardEnd = dstOffset + rawLength + GUARD;
                if (!allocating) {
                    Arrays.fill(ourOut, 0, dstOffset, canary);
                    Arrays.fill(ourOut, dstOffset + rawLength, guardEnd, canary);
                }
                ZstdException refusal = null;
                long beyond = 0;
                Throwable crash = null;
                // A decode is measured twice when it allocates too much, so that first-use costs (class
                // initialisation, string concatenation bootstraps) are not counted.
                for (int attempt = 0; attempt < 2; attempt++) {
                    refusal = null;
                    long before = mx.getCurrentThreadAllocatedBytes();
                    try {
                        if (allocating) decoded = ours.decode(frame, 0, frame.length, rawLength, parsed, maxRaw);
                        else ours.decode(frame, 0, frame.length, ourOut, dstOffset, rawLength, parsed, maxRaw);
                    } catch (ZstdException e) {
                        refusal = e;
                    } catch (Throwable e) {
                        crash = e;
                        break;
                    }
                    long allocated = mx.getCurrentThreadAllocatedBytes() - before;
                    // The allocating form makes its output array once the frame header passes, even if a block fails.
                    long output = allocating ? (16 + (long) rawLength + 7) & ~7L : 0;
                    beyond = allocated >= output ? allocated - output : allocated;
                    if (beyond <= ALLOCATION_SLACK) break;
                }
                if (crash != null) {
                    fail(result, "crash", crash.toString(), frame, rawLength, maxRaw, dict);
                    continue;
                }
                if (!allocating) {
                    int stray = stray(ourOut, 0, dstOffset, canary);
                    if (stray < 0) stray = stray(ourOut, dstOffset + rawLength, guardEnd, canary);
                    if (stray >= 0) {
                        fail(result, "stray write", "byte " + (stray - dstOffset) + " relative to the output, raw length "
                            + rawLength + (refusal == null ? "" : ", refused: " + refusal.getMessage()),
                            frame, rawLength, maxRaw, dict);
                        continue;
                    }
                }
                if (beyond > localMaxAlloc) {
                    localMaxAlloc = beyond;
                    result.maxAllocation.accumulateAndGet(beyond, Math::max);
                }
                if (beyond > ALLOCATION_SLACK) {
                    fail(result, "allocation", beyond + " bytes beyond the output for raw length " + rawLength, frame, rawLength, maxRaw, dict);
                    continue;
                }

                int n = mutatedDictionary
                    ? Libzstd.Decoder.decodeOnce(frame, frame.length, theirOut, rawLength, dict)
                    : theirs.decode(frame, frame.length, theirOut, rawLength, dict);
                if (refusal == null) {
                    if (n != rawLength || !Arrays.equals(decoded, outputOffset, outputOffset + rawLength, theirOut, 0, rawLength)) {
                        fail(result, "divergence", n < 0 ? "libzstd refused it" : "libzstd gave " + n + " other bytes",
                            frame, rawLength, maxRaw, dict);
                        continue;
                    }
                    result.bothDecoded.incrementAndGet();
                } else if (n == rawLength) {
                    result.weRefusedTheyDecoded.get(refusal.reason()).incrementAndGet();
                    String kind = refusal.reason() + ": " + String.valueOf(refusal.getMessage()).replaceAll("[0-9]+", "#");
                    var seen = result.stricterKinds.computeIfAbsent(kind, k -> new java.util.concurrent.atomic.LongAdder());
                    // A few samples of every kind, so that rare kinds can be replayed too.
                    if (seen.sum() < 5) {
                        result.stricterSamples.add(new Failure("stricter", kind, frame, rawLength, maxRaw, dict));
                    }
                    seen.increment();
                } else {
                    result.bothRefused.incrementAndGet();
                }
                result.executions.incrementAndGet();
            }
        }
    }

    /** The index of the first byte in {@code a[from, to)} that is not the canary, or -1. */
    private static int stray(byte[] a, int from, int to, byte canary) {
        for (int i = from; i < to; i++) if (a[i] != canary) return i;
        return -1;
    }

    private static void fail(Result result, String kind, String detail, byte[] frame, int rawLength, int maxRaw,
            byte @Nullable [] dict) {
        result.executions.incrementAndGet();
        result.failureCount.incrementAndGet();
        if (result.failures.size() < 20) result.failures.add(new Failure(kind, detail, frame, rawLength, maxRaw, dict));
    }

    /** One to four mutations, biased toward the headers and tables at the start. */
    static byte[] mutate(byte[] in, List<Seed> seeds, SplittableRandom r) {
        byte[] b = in.clone();
        int count = 1 + Integer.numberOfTrailingZeros(r.nextInt() | 8);
        for (int m = 0; m < count; m++) {
            if (b.length == 0) b = new byte[] {(byte) r.nextInt(256)};
            int pos = r.nextInt(3) == 0 ? r.nextInt(Math.min(b.length, 40)) : r.nextInt(b.length);
            switch (r.nextInt(11)) {
                case 0, 1 -> b[pos] ^= (byte) (1 << r.nextInt(8));
                case 2 -> b[pos] = (byte) r.nextInt(256);
                case 3 -> b[pos] = INTERESTING[r.nextInt(INTERESTING.length)];
                case 4 -> b[pos] += (byte) r.nextInt(-4, 5);
                case 5 -> {
                    int n = r.nextInt(1, 9);
                    byte[] o = new byte[b.length + n];
                    System.arraycopy(b, 0, o, 0, pos);
                    for (int k = 0; k < n; k++) o[pos + k] = (byte) r.nextInt(256);
                    System.arraycopy(b, pos, o, pos + n, b.length - pos);
                    b = o;
                }
                case 6 -> {
                    int n = Math.min(b.length - pos, r.nextInt(1, 17));
                    byte[] o = new byte[b.length - n];
                    System.arraycopy(b, 0, o, 0, pos);
                    System.arraycopy(b, pos + n, o, pos, b.length - pos - n);
                    b = o;
                }
                case 7 -> {
                    int n = Math.min(b.length - pos, r.nextInt(1, 33));
                    int to = r.nextInt(b.length);
                    byte[] o = new byte[b.length + n];
                    System.arraycopy(b, 0, o, 0, to);
                    System.arraycopy(b, pos, o, to, n);
                    System.arraycopy(b, to, o, to + n, b.length - to);
                    b = o;
                }
                case 8 -> {
                    if (!seeds.isEmpty()) {
                        byte[] other = seeds.get(r.nextInt(seeds.size())).frame;
                        int from = r.nextInt(other.length);
                        int n = Math.min(Math.min(other.length - from, b.length - pos), r.nextInt(1, 64));
                        System.arraycopy(other, from, b, pos, n);
                    }
                }
                case 9 -> b = Arrays.copyOf(b, pos + (r.nextInt(4) == 0 ? 0 : 1));
                default -> {
                    int k = r.nextInt(Math.min(b.length, 8));
                    LittleEndianSet.put(b, pos, k, r.nextLong());
                }
            }
        }
        return b;
    }

    private static final class LittleEndianSet {
        static void put(byte[] b, int pos, int bytes, long v) {
            for (int i = 0; i < bytes && pos + i < b.length; i++) b[pos + i] = (byte) (v >>> (8 * i));
        }
    }

    /** Writes failures and stricter samples into a folder, for replay. */
    static void save(Result result, Path folder) throws IOException {
        Files.createDirectories(folder);
        int i = 0;
        for (Failure f : result.failures) write(folder, "failure-" + i++, f);
        i = 0;
        for (Failure f : result.stricterSamples) write(folder, "stricter-" + i++, f);
    }

    private static void write(Path folder, String name, Failure f) throws IOException {
        Files.write(folder.resolve(name + ".zst"), f.frame);
        if (f.dictionary != null) Files.write(folder.resolve(name + ".dict"), f.dictionary);
        Files.writeString(folder.resolve(name + ".txt"),
            f.kind + "\n" + f.detail + "\nrawLength " + f.rawLength + "\nmaxRaw " + f.maxRaw + "\n");
    }
}
