package dev.orthlib.storage.zstd;

import com.github.luben.zstd.Zstd;
import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdDecompressCtx;
import com.github.luben.zstd.ZstdDictContentType;
import com.github.luben.zstd.ZstdDictDecompress;
import com.github.luben.zstd.ZstdDictTrainer;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** libzstd through zstd-jni: the test oracle, and the encoder of the frames the tests decode. Test scope only. */
final class Libzstd {
    private Libzstd() {
    }

    static String version() {
        return "zstd-jni " + Zstd.class.getPackage().getImplementationVersion();
    }

    /** A frame in the v1 profile: content size, no checksum, the dictionary's id when there is one. */
    static byte[] compress(byte[] data, int level, byte @Nullable [] dictionary) {
        return compress(data, level, dictionary, 0);
    }

    /** As {@link #compress(byte[], int, byte[])}, with a window log (0 for the level's own). */
    static byte[] compress(byte[] data, int level, byte @Nullable [] dictionary, int windowLog) {
        try (ZstdCompressCtx ctx = new ZstdCompressCtx()) {
            ctx.setLevel(level);
            ctx.setChecksum(false);
            ctx.setContentSize(true);
            ctx.setDictID(true);
            if (windowLog != 0) ctx.setWindowLog(windowLog);
            if (dictionary != null) ctx.loadDict(dictionary);
            return ctx.compress(data);
        }
    }

    static byte[] train(List<byte[]> samples, int size) {
        long total = 0;
        for (byte[] s : samples) total += s.length;
        ZstdDictTrainer trainer = new ZstdDictTrainer((int) Math.min(Integer.MAX_VALUE - 16, total + 16), size);
        for (byte[] s : samples) trainer.addSample(s);
        return trainer.trainSamples();
    }

    /** A reusable libzstd decoding context; not thread-safe. */
    static final class Decoder implements AutoCloseable {
        // Two contexts: zstd-jni's reset() keeps a loaded dictionary, so the plain one never gets one.
        private final ZstdDecompressCtx plain = new ZstdDecompressCtx();
        private final ZstdDecompressCtx withDictionary = new ZstdDecompressCtx();
        private final Map<byte[], ZstdDictDecompress> dictionaries = new IdentityHashMap<>();
        private byte @Nullable [] loaded;

        /**
         * Decodes {@code src} into {@code dst[0, capacity)} and returns the decoded size, or -1 if libzstd refuses
         * the input. A dictionary is taken as a standard zstd dictionary only.
         */
        int decode(byte[] src, int srcLength, byte[] dst, int capacity, byte @Nullable [] dictionary) {
            ZstdDecompressCtx ctx = plain;
            if (dictionary != null) {
                ctx = withDictionary;
                if (dictionary != loaded) {
                    ZstdDictDecompress d = dictionaries.get(dictionary);
                    if (d == null) {
                        try {
                            d = new ZstdDictDecompress(dictionary, 0, dictionary.length, ZstdDictContentType.FULL_DICT);
                        } catch (RuntimeException e) {
                            return -1;
                        }
                        dictionaries.put(dictionary, d);
                    }
                    ctx.loadDict(d);
                    loaded = dictionary;
                }
            }
            try {
                return ctx.decompressByteArray(dst, 0, capacity, src, 0, srcLength);
            } catch (com.github.luben.zstd.ZstdException e) {
                return -1;
            }
        }

        /** Decodes as {@link #decode} with a one-off dictionary, freeing its libzstd copy afterwards. */
        static int decodeOnce(byte[] src, int srcLength, byte[] dst, int capacity, byte[] dictionary) {
            ZstdDictDecompress d;
            try {
                d = new ZstdDictDecompress(dictionary, 0, dictionary.length, ZstdDictContentType.FULL_DICT);
            } catch (RuntimeException e) {
                return -1;
            }
            try (ZstdDecompressCtx once = new ZstdDecompressCtx()) {
                once.loadDict(d);
                return once.decompressByteArray(dst, 0, capacity, src, 0, srcLength);
            } catch (com.github.luben.zstd.ZstdException e) {
                return -1;
            } finally {
                d.close();
            }
        }

        @Override
        public void close() {
            plain.close();
            withDictionary.close();
            dictionaries.values().forEach(ZstdDictDecompress::close);
        }
    }
}
