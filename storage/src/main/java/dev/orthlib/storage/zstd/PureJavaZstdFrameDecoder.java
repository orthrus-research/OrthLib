package dev.orthlib.storage.zstd;

import dev.orthlib.storage.CodecException;
import dev.orthlib.storage.DecodeLimits;
import dev.orthlib.storage.Dictionary;
import dev.orthlib.storage.ZstdFrameDecoder;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/**
 * Codec 2 for a storage group: {@link ZstdDecoder} behind the library's {@link ZstdFrameDecoder}. A storage
 * configuration uses one shared instance by default. A caller that supplies its own through
 * {@code StorageConfig.Builder.zstdDecoder} should share one instance across its groups too.
 *
 * <p>Safe for concurrent use. Each thread that decodes gets its own {@link ZstdDecoder} (about 150 KiB of workspace,
 * kept while the thread and this object live), so each instance costs that much again per thread. Each dictionary is
 * parsed once, by its SHA-256, and the parsed tables are shared by every thread and kept while this object lives;
 * {@link #prepare} parses it ahead, and refuses one that is not a valid zstd dictionary.
 * Every refusal is a {@link CodecException}, with the decoder's reason in its message; no other exception leaves
 * {@link #decode}.
 */
public final class PureJavaZstdFrameDecoder implements ZstdFrameDecoder {
    private final ThreadLocal<ZstdDecoder> decoders = ThreadLocal.withInitial(ZstdDecoder::new);
    /** Keyed by the dictionary, whose equality is its SHA-256, so a lookup allocates nothing. */
    private final ConcurrentHashMap<Dictionary, Parsed> dictionaries = new ConcurrentHashMap<>();

    /** A dictionary's parse: its tables, or why it has none. */
    private record Parsed(@Nullable ZstdDictionary dictionary, @Nullable String problem) {
    }

    public PureJavaZstdFrameDecoder() {
    }

    /**
     * Parses a dictionary now rather than at its first record, so that a group can refuse a dictionary codec 2 cannot
     * use when it opens.
     *
     * @throws CodecException when the bytes are not a valid zstd dictionary
     */
    @Override
    public void prepare(Dictionary dictionary) throws CodecException {
        parsed(dictionary);
    }

    @Override
    public byte[] decode(byte[] src, int offset, int length, @Nullable Dictionary dictionary, DecodeLimits limits)
            throws CodecException {
        ZstdDictionary d = dictionary == null ? null : parsed(dictionary);
        try {
            return decoders.get().decode(src, offset, length, limits.rawLength(), d, limits.maxRawBytes());
        } catch (ZstdException e) {
            throw new CodecException("zstd frame refused (" + e.reason() + "): " + e.getMessage());
        } catch (RuntimeException e) {
            // The decoder throws only ZstdException for any frame; this is for the caller's arguments.
            throw new CodecException("zstd decode failed: " + e);
        }
    }

    private ZstdDictionary parsed(Dictionary dictionary) throws CodecException {
        Parsed p = dictionaries.computeIfAbsent(dictionary, k -> {
            try {
                return new Parsed(ZstdDictionary.parse(dictionary.bytes()), null);
            } catch (ZstdException e) {
                return new Parsed(null, e.getMessage());
            }
        });
        ZstdDictionary d = p.dictionary();
        if (d == null) {
            throw new CodecException("dictionary " + dictionary.sha256Hex() + " is not a valid zstd dictionary: "
                + p.problem());
        }
        return d;
    }
}
