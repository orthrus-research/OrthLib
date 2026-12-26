package dev.orthlib.storage;

import java.nio.file.Path;

/**
 * A region file holds a root this manifest never issued: its epoch is at or above the manifest's epoch reservation, or
 * it carries the tag of a writer session the manifest does not list for its epoch. The manifest is then older than
 * the files, or from another copy of the group (a manifest restored alone, or a folder copied from another moment).
 * The group refuses writing; reads go on file by file (docs/region-storage-format.md, section 6.4.7, rule 6).
 */
public final class ForeignEpochException extends StorageException {
    private static final long serialVersionUID = 1L;
    private final transient Path file;

    public ForeignEpochException(Path file, long epoch, long reservation) {
        super(file + " holds a root of epoch " + Long.toUnsignedString(epoch) + ", at or above the manifest's"
                + " reservation " + Long.toUnsignedString(reservation) + ": the manifest is older than the files, so"
                + " the group refuses writing");
        this.file = file;
    }

    /** A root whose session tag is not the one the manifest lists for its epoch. */
    ForeignEpochException(Path file, long epoch, long tag, long expected) {
        super(file + " holds a root of epoch " + Long.toUnsignedString(epoch) + " written by session "
                + Long.toHexString(tag) + ", but the manifest lists session " + Long.toHexString(expected) + " for that"
                + " epoch: the manifest is older than the files or from another copy, so the group refuses writing");
        this.file = file;
    }

    public Path file() {
        return file;
    }
}
