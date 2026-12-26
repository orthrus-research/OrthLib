package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdDictTrainer;
import dev.orthlib.storage.zstd.PureJavaZstdFrameDecoder;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Codec 2 end to end: records written as zstd frames through a store (with libzstd behind the package's test encoder
 * seam, so that the decoder reads frames our encoder did not write), read back through
 * {@link PureJavaZstdFrameDecoder} after the group reopens, by many threads at once, and how a group treats a
 * dictionary that is not a zstd dictionary. {@link ZstdWriteTest} covers the library's own encoder.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ZstdCodecTest {
    private static Dictionary dictionary = TestDictionaries.small();
    private static final Map<Key, byte[]> CUBES = new LinkedHashMap<>();
    private static final Map<Key, byte[]> COLUMNS = new LinkedHashMap<>();

    @BeforeAll
    static void data() {
        SplittableRandom r = new SplittableRandom(21);
        List<byte[]> samples = new ArrayList<>();
        for (int i = 0; i < 1500; i++) samples.add(cube(r));
        ZstdDictTrainer trainer = new ZstdDictTrainer(64 << 20, 16 << 10);
        for (byte[] s : samples) trainer.addSample(s);
        byte[] trained = trainer.trainSamples();
        // A private-range id, as the format's training tool gives one.
        Le.i32(trained, 4, Dictionary.deriveId(trained));
        dictionary = Dictionary.of(trained);
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                for (int y = 0; y < 4; y++) CUBES.put(Key.of(x - 4, y, z - 4), cube(r));
                COLUMNS.put(Key.of(x - 4, z - 4), cube(r));
            }
        }
    }

    /** A cube-like record: a small header and names, then sections of mostly repeated palette indices. */
    private static byte[] cube(SplittableRandom r) {
        byte[] b = new byte[3000 + r.nextInt(3000)];
        String names = "minecraft:stone minecraft:dirt minecraft:grass_block minecraft:air Sections Palette ";
        for (int i = 0; i < 200; i++) b[i] = (byte) names.charAt((i + r.nextInt(3)) % names.length());
        int run = 0;
        byte v = 0;
        for (int i = 200; i < b.length; i++) {
            if (run-- <= 0) {
                v = (byte) r.nextInt(6);
                run = r.nextInt(40);
            }
            b[i] = v;
        }
        return b;
    }

    private static byte[] zstd(byte[] raw, @Nullable Dictionary d) {
        try (ZstdCompressCtx c = new ZstdCompressCtx()) {
            c.setLevel(7);
            c.setChecksum(false);
            c.setContentSize(true);
            c.setDictID(true);
            if (d != null) c.loadDict(d.bytes());
            return c.compress(raw);
        }
    }

    private static StorageConfig.Builder config(@Nullable ZstdFrameDecoder decoder) {
        return StorageConfig.builder("test:regions").store(Fx.CUBES, dictionary).store(Fx.COLUMNS, null)
                .zstdDecoder(decoder);
    }

    private static void write(Path dir) throws IOException {
        try (StorageGroup g = StorageGroup.open(dir,
                config(new PureJavaZstdFrameDecoder()).zstdEncoderForTests(ZstdCodecTest::zstd).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), CUBES));
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), COLUMNS));
            // Read in the same process, from the writer's group.
            Fx.assertValue(g.store("cubes"), CUBES.keySet().iterator().next(), CUBES.values().iterator().next());
        }
    }

    @Test
    void codec2RecordsThroughAStore(@TempDir Path dir) throws IOException {
        write(dir);
        try (StorageGroup g = StorageGroup.open(dir, config(new PureJavaZstdFrameDecoder()).build())) {
            for (var e : CUBES.entrySet()) Fx.assertValue(g.store("cubes"), e.getKey(), e.getValue());
            for (var e : COLUMNS.entrySet()) Fx.assertValue(g.store("columns"), e.getKey(), e.getValue());
            assertEquals(0, g.counters().corruptReads());
        }
        // A configuration that names no decoder reads them with the library's own.
        try (StorageGroup g = StorageGroup.open(dir, StorageConfig.builder("test:regions").store(Fx.CUBES, dictionary)
                .store(Fx.COLUMNS, null).readOnly(true).build())) {
            for (var e : CUBES.entrySet()) Fx.assertValue(g.store("cubes"), e.getKey(), e.getValue());
            for (var e : COLUMNS.entrySet()) Fx.assertValue(g.store("columns"), e.getKey(), e.getValue());
        }
        // The records are codec 2: without a decoder they verify but cannot be read.
        try (StorageGroup g = StorageGroup.open(dir, config(null).readOnly(true).build())) {
            for (Key k : CUBES.keySet()) {
                assertEquals(ReadResult.Reason.CODEC_UNAVAILABLE, Fx.assertCorrupt(g.store("cubes"), k).reason());
            }
            for (Key k : COLUMNS.keySet()) {
                assertEquals(ReadResult.Reason.CODEC_UNAVAILABLE, Fx.assertCorrupt(g.store("columns"), k).reason());
            }
        }
    }

    @Test
    void concurrentReadersShareOneDecoderAndDictionary(@TempDir Path dir) throws Exception {
        write(dir);
        PureJavaZstdFrameDecoder decoder = new PureJavaZstdFrameDecoder();
        try (StorageGroup g = StorageGroup.open(dir, config(decoder).readOnly(true).build())) {
            Store cubes = g.store("cubes");
            List<Key> keys = new ArrayList<>(CUBES.keySet());
            ExecutorService pool = Executors.newFixedThreadPool(8);
            try {
                List<Future<Integer>> reads = new ArrayList<>();
                for (int t = 0; t < 8; t++) {
                    long seed = t;
                    reads.add(pool.submit(() -> {
                        SplittableRandom r = new SplittableRandom(seed);
                        int n = 0;
                        for (int i = 0; i < 2000; i++) {
                            Key k = keys.get(r.nextInt(keys.size()));
                            ReadResult.Present p = assertInstanceOf(ReadResult.Present.class, cubes.read(k));
                            assertArrayEquals(CUBES.get(k), p.value());
                            n++;
                        }
                        return n;
                    }));
                }
                for (Future<Integer> f : reads) assertEquals(2000, f.get());
            } finally {
                pool.shutdownNow();
            }
            assertEquals(0, g.counters().corruptReads());
        }
    }

    /**
     * The test encoder seam, and the switch that skips the writer's decode check, stay out of reach of callers outside
     * the package.
     */
    @Test
    void theTestEncoderStaysPackagePrivate() throws NoSuchMethodException {
        assertFalse(Modifier.isPublic(Codecs.class.getModifiers()));
        assertFalse(Modifier.isPublic(Codecs.ZstdEncoder.class.getModifiers()));
        int m = StorageConfig.Builder.class.getDeclaredMethod("zstdEncoderForTests", Codecs.ZstdEncoder.class)
                .getModifiers();
        assertFalse(Modifier.isPublic(m) || Modifier.isProtected(m));
        m = StorageConfig.Builder.class.getDeclaredMethod("skipZstdCheckForTests").getModifiers();
        assertFalse(Modifier.isPublic(m) || Modifier.isProtected(m));
        for (Method p : StorageConfig.Builder.class.getMethods()) {
            for (Class<?> t : p.getParameterTypes()) assertFalse(t == Codecs.ZstdEncoder.class, p.toString());
        }
    }

    /** Magic and a private-range id, so {@link Dictionary#of} takes it, but plain text where the tables belong. */
    private static Dictionary notZstd(int id) {
        byte[] b = Fx.value("not entropy tables ", 4096);
        Le.i32(b, 0, Dictionary.MAGIC);
        Le.i32(b, 4, id);
        return Dictionary.of(b);
    }

    @Test
    void aRefusedNewDictionaryLeavesNoDictionaryFile(@TempDir Path dir) throws IOException {
        Dictionary bad = notZstd(40_002);
        assertThrows(IncompatibleFormatException.class, () -> StorageGroup.open(dir,
                StorageConfig.builder("test:regions").store(Fx.CUBES, dictionary).store(Fx.COLUMNS, bad)
                        .zstdDecoder(new PureJavaZstdFrameDecoder()).build()));
        // The good dictionary was checked first, but neither was written.
        Path dicts = dir.resolve(StorageGroup.DICTS);
        assertFalse(Files.exists(dicts.resolve(dictionary.sha256Hex() + ".dict")));
        assertFalse(Files.exists(dicts.resolve(bad.sha256Hex() + ".dict")));
    }

    @Test
    void aNewDictionaryThatIsNotZstdIsRefusedWithOrWithoutADecoder(@TempDir Path dir) throws IOException {
        Dictionary bad = notZstd(40_002);
        int n = 0;
        for (ZstdFrameDecoder decoder : new ZstdFrameDecoder[] {null, new PureJavaZstdFrameDecoder()}) {
            Path fresh = dir.resolve("fresh" + n++);
            var e = assertThrows(IncompatibleFormatException.class, () -> StorageGroup.open(fresh,
                    StorageConfig.builder("test:regions").store(Fx.CUBES, bad).zstdDecoder(decoder).build()));
            assertTrue(e.getMessage().contains(bad.sha256Hex()), e.getMessage());
            assertFalse(Files.exists(fresh.resolve(StorageGroup.DICTS).resolve(bad.sha256Hex() + ".dict")));
            // An existing group is refused the same dictionary too, and stays as it was.
            Path existing = dir.resolve("existing" + n);
            StorageConfig.Builder plain = StorageConfig.builder("test:regions").store(Fx.CUBES, null)
                    .zstdDecoder(decoder);
            try (StorageGroup g = StorageGroup.open(existing, plain.build())) {
                Fx.assertCommitted(Fx.commit(g, g.store("cubes"), Map.of(Key.of(0, 0, 0), Fx.value("a ", 3000))));
            }
            assertThrows(IncompatibleFormatException.class, () -> StorageGroup.open(existing,
                    StorageConfig.builder("test:regions").store(Fx.CUBES, bad).zstdDecoder(decoder).build()));
            try (StorageGroup g = StorageGroup.open(existing, plain.build())) {
                Fx.assertValue(g.store("cubes"), Key.of(0, 0, 0), Fx.value("a ", 3000));
            }
        }
    }

    /**
     * A group that an earlier build let list a dictionary codec 2 cannot use still opens, for writing and read-only:
     * only the codec 2 records against that dictionary fail, and its codec 1 records and the other stores read.
     */
    @Test
    void aListedDictionaryThatIsNotZstdFailsOnlyItsCodec2Records(@TempDir Path dir) throws Exception {
        // The bad dictionary shares the trained one's id, so frames made with the trained one name it.
        Dictionary bad = notZstd(dictionary.id());
        StorageGroup.open(dir, StorageConfig.builder("test:regions").store(Fx.CUBES, null).store(Fx.COLUMNS, null)
                .build()).close();
        list(dir, bad);
        List<Key> keys = new ArrayList<>(CUBES.keySet());
        Map<Key, byte[]> codec1 = new LinkedHashMap<>();
        Map<Key, byte[]> codec2 = new LinkedHashMap<>();
        for (int i = 0; i < keys.size(); i++) (i % 2 == 0 ? codec1 : codec2).put(keys.get(i), CUBES.get(keys.get(i)));
        StorageConfig.Builder withBad = StorageConfig.builder("test:regions").store(Fx.CUBES, bad)
                .store(Fx.COLUMNS, null).zstdDecoder(new PureJavaZstdFrameDecoder());
        try (StorageGroup g = StorageGroup.open(dir, withBad.build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), codec1));
        }
        // No decoder can check these frames against the bad dictionary, so the write skips the check.
        try (StorageGroup g = StorageGroup.open(dir, withBad.skipZstdCheckForTests()
                .zstdEncoderForTests((raw, d) -> zstd(raw, d == null ? null : dictionary)).build())) {
            Fx.assertCommitted(Fx.commit(g, g.store("cubes"), codec2));
            Fx.assertCommitted(Fx.commit(g, g.store("columns"), COLUMNS));
        }
        for (boolean readOnly : new boolean[] {false, true}) {
            try (StorageGroup g = StorageGroup.open(dir, StorageConfig.builder("test:regions").store(Fx.CUBES, bad)
                    .store(Fx.COLUMNS, null).zstdDecoder(new PureJavaZstdFrameDecoder()).readOnly(readOnly).build())) {
                for (var e : codec1.entrySet()) Fx.assertValue(g.store("cubes"), e.getKey(), e.getValue());
                for (Key k : codec2.keySet()) {
                    ReadResult.Corrupt c = Fx.assertCorrupt(g.store("cubes"), k);
                    assertEquals(ReadResult.Reason.DECODE_FAILED, c.reason());
                    assertTrue(c.detail().contains(bad.sha256Hex()), c.detail());
                }
                for (var e : COLUMNS.entrySet()) Fx.assertValue(g.store("columns"), e.getKey(), e.getValue());
            }
        }
    }

    /** Lists a dictionary in the group's manifest, as a build that did not check dictionaries could have. */
    private static void list(Path dir, Dictionary d) throws Exception {
        Path dicts = Files.createDirectories(dir.resolve(StorageGroup.DICTS));
        Files.write(dicts.resolve(d.sha256Hex() + ".dict"), d.bytes());
        Path m = dir.resolve(StorageGroup.MANIFEST);
        byte[] b = Files.readAllBytes(m);
        ManifestBlock newest = null;
        for (int s = 0; s < 2; s++) {
            try {
                ManifestBlock x = ManifestBlock.decode(java.util.Arrays.copyOfRange(b, s * Format.SLOT_BYTES,
                        (s + 1) * Format.SLOT_BYTES), Format.SLOT_BYTES);
                if (newest == null || x.sequence() > newest.sequence()) newest = x;
            } catch (FormatException e) {
                // an empty or older slot
            }
        }
        if (newest == null) throw new IllegalStateException("no manifest");
        List<DictEntry> listed = new ArrayList<>(newest.dictionaries());
        listed.add(DictEntry.of(0, d));
        ManifestBlock next = new ManifestBlock(newest.sequence() + 1, newest.group(), newest.incompat(),
                newest.roCompat(), newest.compat(), newest.epochReservation(), newest.decidedEpoch(),
                newest.ownerFormat(), newest.stores(), listed);
        byte[] slot = next.encode();
        try (FileChannel f = FileChannel.open(m, StandardOpenOption.WRITE)) {
            f.write(ByteBuffer.wrap(slot), (long) next.slot() * Format.SLOT_BYTES);
        }
    }
}
