package dev.orthlib.storage;

import org.jspecify.annotations.Nullable;

/**
 * The decoder of codec 2: one zstd frame in the profile of docs/region-storage-format.md, section 8. The library's
 * codec layer calls it after the record has passed its checks (CRC included). The library's implementation,
 * {@code dev.orthlib.storage.zstd.PureJavaZstdFrameDecoder}, is the configuration's default, and
 * {@link StorageConfig.Builder#zstdDecoder} replaces it. Without a decoder, codec 2 is recognised but unavailable: its
 * records verify, and a read of one reports {@link ReadResult.Reason#CODEC_UNAVAILABLE}.
 *
 * <p>An implementation must be safe for concurrent use, must never allocate more output than
 * {@link DecodeLimits#rawLength()}, and must refuse every input outside the profile with a {@link CodecException}
 * rather than any other exception.
 */
@FunctionalInterface
public interface ZstdFrameDecoder {
    /**
     * Decodes the frame in {@code src[offset, offset + length)}.
     *
     * @param dictionary the dictionary the record's slot names, or null when it names none
     * @return exactly {@code limits.rawLength()} bytes
     * @throws CodecException when the frame is outside the profile, names another dictionary, or decodes to other
     *     than the raw length
     */
    byte[] decode(byte[] src, int offset, int length, @Nullable Dictionary dictionary, DecodeLimits limits)
            throws CodecException;

    /**
     * Called once for each of a group's dictionaries when the group opens, and for a store's new dictionary before
     * the group lists it, so that the decoder can parse it ahead of its records. When this refuses a new dictionary,
     * the group refuses to open with an {@link IncompatibleFormatException}. When it refuses a dictionary the group
     * already lists, the group opens, and {@link #decode} must refuse each record against that dictionary, which then
     * reads as {@link ReadResult.Reason#DECODE_FAILED}. Does nothing by default.
     *
     * @throws CodecException when the decoder cannot use the dictionary
     */
    default void prepare(Dictionary dictionary) throws CodecException {
    }
}
