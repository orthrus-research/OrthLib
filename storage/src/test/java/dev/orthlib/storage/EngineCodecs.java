package dev.orthlib.storage;

import dev.orthlib.storage.zstd.PureJavaZstdFrameDecoder;
import dev.orthlib.storage.zstd.PureJavaZstdFrameEncoder;
import org.jspecify.annotations.Nullable;

/**
 * The engine's record codecs for benches outside the package: what a round does to a value before it is placed
 * (codec 1, or codec 2 with the decode check and the small-frame rule), and what a read does to a payload. Tests only.
 */
public final class EngineCodecs implements AutoCloseable {
    private static final ZstdFrameDecoder DECODER = new PureJavaZstdFrameDecoder();
    private final Codecs.Encoder encoder;

    /** Codec 1 (deflate level 6) when {@code zstdLevel} is 0, else codec 2 at that level. */
    public EngineCodecs(int zstdLevel) {
        if (zstdLevel == 0) {
            encoder = new Codecs.Encoder(true, 6);
        } else {
            PureJavaZstdFrameEncoder z = new PureJavaZstdFrameEncoder(zstdLevel);
            encoder = new Codecs.Encoder(true, 6, z::encode, new Codecs.ZstdStats(), DECODER);
        }
    }

    /** Encodes a value into {@code dst}: one byte of codec id, then the payload. Returns the payload's length. */
    public int encode(byte[] raw, @Nullable Dictionary dictionary, byte[] dst) {
        Codecs.Encoded e = encoder.encode(raw, dictionary);
        dst[0] = (byte) e.codec();
        System.arraycopy(e.payload(), 0, dst, 1, e.payloadLength());
        return e.payloadLength();
    }

    /** Decodes what {@link #encode} wrote, as a read does. */
    public static byte[] decode(byte[] src, int payloadLength, int rawLength, @Nullable Dictionary dictionary)
            throws Exception {
        int codec = src[0];
        return Codecs.decode(codec, src, 1, payloadLength, codec == Codecs.STORED ? null : dictionary,
                new DecodeLimits(rawLength, rawLength), DECODER);
    }

    /** Codec 2 records written, frames that failed the check, and small frames that gave way to codec 1. */
    public long[] counters() {
        return new long[] {encoder.zstdWritten, encoder.zstdFailed, encoder.zstdSmaller1};
    }

    @Override
    public void close() {
        encoder.close();
    }
}
