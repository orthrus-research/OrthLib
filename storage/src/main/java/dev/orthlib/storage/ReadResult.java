package dev.orthlib.storage;

import java.nio.file.Path;

/**
 * The result of {@link Store#read}: present with the decoded bytes, absent, or corrupt with a reason. Never null, and
 * never a silent fallback to an older version (docs/region-storage-format.md, section 9.6).
 */
public sealed interface ReadResult {
    /** The key holds a value. */
    record Present(byte[] value) implements ReadResult {
    }

    /** The key holds no value. */
    record Absent() implements ReadResult {
    }

    /**
     * The key's record, or its whole file, fails its checks. The read returns no bytes.
     *
     * @param file the region file
     * @param slot the key's slot index in its region, or -1 when the whole file is refused
     * @param reason why
     * @param detail a human-readable account
     */
    record Corrupt(Path file, int slot, Reason reason, String detail) implements ReadResult {
    }

    Absent ABSENT = new Absent();

    /** Why a read is corrupt. */
    enum Reason {
        /** The record's lengths disagree with the index entry or with each other, or the read came back short. */
        BAD_LENGTH,
        BAD_MAGIC,
        /** The record is over the root's maximum record bytes or maximum raw bytes. */
        TOO_LARGE,
        BAD_CHECKSUM,
        /** The record's flags are not zero. */
        BAD_FLAGS,
        /** The record belongs to another slot. */
        WRONG_SLOT,
        /** The record's sequence differs from its index entry's. */
        WRONG_SEQUENCE,
        /** The record's epoch differs from its commit's (checked by recovery). */
        WRONG_EPOCH,
        UNKNOWN_CODEC,
        /** The record names a dictionary slot its file's root does not list. */
        UNKNOWN_DICTIONARY,
        /** The record passed its checks, but its codec refused the payload. */
        DECODE_FAILED,
        /** The record is codec 2, and this build has no zstd decoder. Its bytes are intact. */
        CODEC_UNAVAILABLE,
        /** The whole file failed recovery (section 5.2) and is refused; the salvage tool is the way out. */
        FILE_CORRUPT
    }
}
