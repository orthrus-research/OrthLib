package dev.orthlib.storage.zstd;

import java.io.Serial;

/**
 * A typed refusal: the input is not a frame this decoder accepts, or a dictionary is malformed. Every input the decoder
 * cannot decode ends in this exception and never in an unchecked one. The decoder writes nothing past the raw length
 * it was given, but the output it wrote before the refusal is unspecified and must not be used.
 */
public final class ZstdException extends Exception {
    @Serial
    private static final long serialVersionUID = 1L;

    /** Why the input was refused. */
    public enum Reason {
        /** The input ended inside a structure. */
        TRUNCATED,
        /** The input does not start with the zstd frame magic (a skippable frame is {@link #PROFILE}). */
        BAD_MAGIC,
        /**
         * A valid zstd feature that the v1 frame profile does not allow: a skippable frame, a content checksum, a missing
         * content size, a window larger than the caller's limit, or bytes after the frame.
         */
        PROFILE,
        /** The frame's content size differs from the expected raw length, or the output would pass it. */
        SIZE,
        /** The frame's dictionary id differs from the dictionary given, or a dictionary is malformed. */
        DICTIONARY,
        /** The frame breaks RFC 8878: a reserved value, an invalid table or bitstream, a bad offset. */
        CORRUPT
    }

    private final Reason reason;

    ZstdException(Reason reason, String message) {
        super(message, null, false, false);
        this.reason = reason;
    }

    /** Why the input was refused. */
    public Reason reason() {
        return reason;
    }

    static ZstdException corrupt(String message) {
        return new ZstdException(Reason.CORRUPT, message);
    }

    static ZstdException truncated(String message) {
        return new ZstdException(Reason.TRUNCATED, message);
    }
}
