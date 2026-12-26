package dev.orthlib.storage.zstd;

import dev.orthlib.storage.Dictionary;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Codec 2's writer for a storage group: {@link ZstdEncoder} on the library's {@link Dictionary} type. A storage
 * configuration that writes codec 2 uses one shared instance.
 *
 * <p>Safe for concurrent use. Each thread that encodes gets its own {@link ZstdEncoder}, kept while the thread and
 * this object live. Each dictionary is parsed once, by its SHA-256, with its encoder tables, and shared by every
 * thread. The storage engine decodes every frame this writes before it commits it, so a frame this gets wrong falls
 * back to codec 1 instead of reaching a file.
 */
public final class PureJavaZstdFrameEncoder {
    private final int level;
    private final ThreadLocal<ZstdEncoder> encoders;
    private final ConcurrentHashMap<Dictionary, ZstdDictionary> dictionaries = new ConcurrentHashMap<>();

    /** An encoder at {@link ZstdEncoder#DEFAULT_LEVEL}. */
    public PureJavaZstdFrameEncoder() {
        this(ZstdEncoder.DEFAULT_LEVEL);
    }

    /** An encoder at a level from {@link ZstdEncoder#MIN_LEVEL} to {@link ZstdEncoder#MAX_LEVEL}. */
    public PureJavaZstdFrameEncoder(int level) {
        if (level < ZstdEncoder.MIN_LEVEL || level > ZstdEncoder.MAX_LEVEL) {
            throw new IllegalArgumentException("zstd encoder level " + level);
        }
        this.level = level;
        this.encoders = ThreadLocal.withInitial(() -> new ZstdEncoder(level));
    }

    public int level() {
        return level;
    }

    /**
     * One frame of {@code raw}, against the dictionary when there is one.
     *
     * @throws IllegalArgumentException when the dictionary is not a valid zstd dictionary (a group refuses to add such
     *     a dictionary, so a store never has one)
     */
    public byte[] encode(byte[] raw, @Nullable Dictionary dictionary) {
        ZstdDictionary d = dictionary == null ? null : parsed(dictionary);
        return encoders.get().encode(raw, 0, raw.length, d);
    }

    private ZstdDictionary parsed(Dictionary dictionary) {
        return dictionaries.computeIfAbsent(dictionary, k -> {
            try {
                return ZstdDictionary.parse(k.bytes());
            } catch (ZstdException e) {
                throw new IllegalArgumentException("dictionary " + k.sha256Hex() + " is not a valid zstd dictionary: "
                        + e.getMessage(), e);
            }
        });
    }
}
