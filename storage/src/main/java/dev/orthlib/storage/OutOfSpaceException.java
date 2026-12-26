package dev.orthlib.storage;

import java.nio.file.Path;

/**
 * A write, force, creation or folder sync that failed because its file system ran out of space: ENOSPC (data or
 * metadata), EDQUOT, or Windows' disk full (docs/region-storage-format.md, section 9.2). It fails the round as any
 * failure does, and the caller keeps every entry, but it does not count towards the three failures that make a file
 * dead. The cause is the system's own failure.
 *
 * <p>How the library tells it apart is a heuristic, because Java gives a failed write neither an errno nor an
 * exception type of its own (section 9.2 lists what is recognised and what is not). A failure for lack of space that
 * is not recognised counts as any other, and {@link StorageGroup#reviveFiles} takes the file back once there is room.
 */
public final class OutOfSpaceException extends StorageException {
    private static final long serialVersionUID = 1L;

    private final transient Path file;
    private final long usableBytes;

    public OutOfSpaceException(Path file, String how, long usableBytes, Throwable cause) {
        super(file + " ran out of space (" + how + ")", cause);
        this.file = file;
        this.usableBytes = usableBytes;
    }

    /** The file whose operation failed: a region file, or the group's manifest. */
    public Path file() {
        return file;
    }

    /**
     * The usable bytes its file system reported just after the failure, when that is how the failure was recognised;
     * -1 when its message said so, or the seam cannot tell.
     */
    public long usableBytes() {
        return usableBytes;
    }
}
