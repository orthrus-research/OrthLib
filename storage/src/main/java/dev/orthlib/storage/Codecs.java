package dev.orthlib.storage;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import org.jspecify.annotations.Nullable;

/**
 * The record codecs of docs/region-storage-format.md, section 8: 0 stored, 1 raw deflate with a preset dictionary,
 * 2 a zstd frame (decoded through a {@link ZstdFrameDecoder} when one is supplied).
 */
final class Codecs {
    static final int STORED = 0;
    static final int DEFLATE = 1;
    static final int ZSTD = 2;

    private static final ThreadLocal<Inflater> INFLATERS = ThreadLocal.withInitial(() -> new Inflater(true));

    private Codecs() {
    }

    static boolean known(int codec) {
        return codec >= STORED && codec <= ZSTD;
    }

    /** Thrown when codec 2 is read but no decoder is supplied. */
    static final class Unavailable extends Exception {
        private static final long serialVersionUID = 1L;

        Unavailable() {
            super("codec 2 (zstd) has no decoder in this build", null, false, false);
        }
    }

    /**
     * Decodes a payload. The caller has checked the record (section 4.5), so the codec is known and the dictionary is
     * the one its slot names.
     */
    static byte[] decode(int codec, byte[] src, int off, int len, @Nullable Dictionary dictionary, DecodeLimits limits,
            @Nullable ZstdFrameDecoder zstd) throws CodecException, Unavailable {
        return switch (codec) {
            case STORED -> {
                if (len != limits.rawLength()) {
                    throw new CodecException("a stored payload's length differs from its raw length");
                }
                yield java.util.Arrays.copyOfRange(src, off, off + len);
            }
            case DEFLATE -> inflate(src, off, len, dictionary, limits.rawLength());
            case ZSTD -> {
                if (zstd == null) {
                    throw new Unavailable();
                }
                byte[] out = zstd.decode(src, off, len, dictionary, limits);
                if (out.length != limits.rawLength()) {
                    throw new CodecException("the zstd frame decoded to " + out.length + " bytes, not "
                            + limits.rawLength());
                }
                yield out;
            }
            default -> throw new CodecException("unknown codec " + codec);
        };
    }

    /**
     * Raw inflate with the dictionary's preset set right after the reset: raw deflate never reports
     * {@code needsDictionary} (section 8). The payload decodes only when the inflater finishes on exactly its bytes
     * and yields exactly the raw length.
     */
    static byte[] inflate(byte[] src, int off, int len, @Nullable Dictionary dictionary, int rawLength)
            throws CodecException {
        Inflater inf = INFLATERS.get();
        inf.reset();
        try {
            if (dictionary != null) {
                inf.setDictionary(dictionary.deflatePreset());
            }
            inf.setInput(src, off, len);
            byte[] out = new byte[rawLength];
            int n = 0;
            while (n < rawLength) {
                int k = inf.inflate(out, n, rawLength - n);
                if (k == 0) {
                    if (inf.finished() || inf.needsInput() || inf.needsDictionary()) {
                        throw new CodecException("the deflate stream ends after " + n + " of " + rawLength
                                + " bytes");
                    }
                }
                n += k;
            }
            if (!inf.finished()) {
                // The output is full; the stream must end here, with no more output.
                byte[] one = new byte[1];
                if (inf.inflate(one) != 0 || !inf.finished()) {
                    throw new CodecException("the deflate stream yields more than " + rawLength + " bytes");
                }
            }
            if (inf.getRemaining() != 0) {
                throw new CodecException("bytes are left after the deflate stream");
            }
            return out;
        } catch (DataFormatException | IllegalArgumentException e) {
            throw new CodecException("bad deflate stream: " + e.getMessage());
        } finally {
            inf.reset();
        }
    }

    /** An encoded value, before it is placed in a file. */
    record Encoded(int codec, @Nullable Dictionary dictionary, byte[] payload, int payloadLength, int rawLength) {
    }

    /** Writes one zstd frame of a value, against its dictionary if any. */
    @FunctionalInterface
    interface ZstdEncoder {
        byte[] encode(byte[] raw, @Nullable Dictionary dictionary);
    }

    /**
     * The smallest and largest codec 2 frames for which codec 1 is tried as well: a frame of this size makes a record
     * of two allocation units, where the same value without the frame's fixed header (13 or 14 bytes) would take one.
     * Small records are common (an empty cube is one), and for them codec 1, which has no header, often saves a unit.
     */
    static final int SMALL_FRAME_MIN = Format.UNIT - Format.RECORD_HEADER + 1;
    static final int SMALL_FRAME_MAX = SMALL_FRAME_MIN + 15;

    /** The allocation units a record with a payload of {@code length} bytes takes. */
    static int units(int length) {
        return (Format.RECORD_HEADER + length + Format.UNIT - 1) / Format.UNIT;
    }

    /**
     * Encodes values with codec 1 (or 0 when deflate does not make them smaller), or with codec 2 when a zstd encoder
     * is given. Every codec 2 frame is decoded with the verifier and compared with the value before it is used;
     * a frame that fails, does not decode, or is not smaller than the value falls back to codec 1, then 0 (section
     * 8). A small frame ({@link #SMALL_FRAME_MIN} to {@link #SMALL_FRAME_MAX} bytes) gives way to codec 1 when that
     * takes fewer allocation units. One per thread.
     */
    /**
     * What became of the values a group's writers tried as codec 2, shared by its threads: one LongAdder increment a
     * value, and the reason for the first fallback.
     */
    static final class ZstdStats {
        final LongAdder frames = new LongAdder();
        final LongAdder fallbacks = new LongAdder();
        final LongAdder notSmaller = new LongAdder();
        final LongAdder smallFramesToCodec1 = new LongAdder();
        final AtomicReference<@Nullable String> firstFallback = new AtomicReference<>();

        void fallback(String why, byte[] raw, @Nullable Dictionary dictionary) {
            fallbacks.increment();
            if (firstFallback.get() == null) {
                firstFallback.compareAndSet(null, why + " (a value of " + raw.length + " bytes, dictionary "
                        + (dictionary == null ? "none" : dictionary.sha256Hex()) + ")");
            }
        }
    }

    static final class Encoder {
        private final Deflater deflater;
        private final boolean deflate;
        private final @Nullable ZstdEncoder zstd;
        private final ZstdStats stats;
        private final ZstdFrameDecoder[] verifiers;
        /**
         * This writer's codec 2 frames written; those that fell back because the encoder threw or a check failed; and
         * small frames that gave way to codec 1 because it takes fewer units.
         */
        long zstdWritten;
        long zstdFailed;
        long zstdSmaller1;

        Encoder(boolean deflate, int level) {
            this(deflate, level, null, new ZstdStats());
        }

        /**
         * @param stats the group's codec 2 counts, which this writer adds to
         * @param verifiers the decoders that check each codec 2 frame; none only for tests that write frames no
         *     decoder can read
         */
        Encoder(boolean deflate, int level, @Nullable ZstdEncoder zstd, ZstdStats stats,
                ZstdFrameDecoder... verifiers) {
            this.deflate = deflate;
            this.deflater = new Deflater(level, true);
            this.zstd = zstd;
            this.stats = stats;
            this.verifiers = verifiers.clone();
        }

        Encoded encode(byte[] raw, @Nullable Dictionary dictionary) {
            if (zstd != null && raw.length > 0) {
                byte[] frame = zstdFrame(raw, dictionary);
                if (frame != null) {
                    Encoded other = null;
                    if (frame.length >= SMALL_FRAME_MIN && frame.length <= SMALL_FRAME_MAX) {
                        other = deflateOrStore(raw, dictionary);
                        if (units(other.payloadLength()) < units(frame.length)) {
                            zstdSmaller1++;
                            stats.smallFramesToCodec1.increment();
                            return other;
                        }
                    }
                    String failure = check(frame, raw, dictionary);
                    if (failure == null) {
                        zstdWritten++;
                        stats.frames.increment();
                        return new Encoded(ZSTD, dictionary, frame, frame.length, raw.length);
                    }
                    zstdFailed++;
                    stats.fallback(failure, raw, dictionary);
                    if (other != null) {
                        return other;
                    }
                }
            }
            return deflateOrStore(raw, dictionary);
        }

        private Encoded deflateOrStore(byte[] raw, @Nullable Dictionary dictionary) {
            if (deflate && raw.length > 0) {
                deflater.reset();
                if (dictionary != null) {
                    deflater.setDictionary(dictionary.deflatePreset());
                }
                deflater.setInput(raw);
                deflater.finish();
                byte[] out = new byte[raw.length];
                int n = 0;
                while (!deflater.finished() && n < out.length) {
                    n += deflater.deflate(out, n, out.length - n);
                }
                if (deflater.finished() && n < raw.length) {
                    return new Encoded(DEFLATE, dictionary, out, n, raw.length);
                }
            }
            return new Encoded(STORED, null, raw, raw.length, raw.length);
        }

        /** A codec 2 frame of the value smaller than it, or null to fall back. */
        private byte @Nullable [] zstdFrame(byte[] raw, @Nullable Dictionary dictionary) {
            byte[] frame;
            try {
                frame = java.util.Objects.requireNonNull(zstd).encode(raw, dictionary);
            } catch (RuntimeException e) {
                zstdFailed++;
                stats.fallback("the encoder threw " + e, raw, dictionary);
                return null;
            }
            if (frame.length < raw.length) {
                return frame;
            }
            stats.notSmaller.increment();
            return null;
        }

        /** Null when every verifier decodes the frame to exactly the value, else what went wrong. */
        private @Nullable String check(byte[] frame, byte[] raw, @Nullable Dictionary dictionary) {
            for (ZstdFrameDecoder v : verifiers) {
                try {
                    byte[] back = v.decode(frame, 0, frame.length, dictionary, new DecodeLimits(raw.length,
                            raw.length));
                    if (!java.util.Arrays.equals(back, raw)) {
                        return "the decode check by " + v.getClass().getName() + " gave other bytes";
                    }
                } catch (CodecException | RuntimeException e) {
                    return "the decode check by " + v.getClass().getName() + " failed: " + e;
                }
            }
            return null;
        }

        void close() {
            deflater.end();
        }
    }
}
