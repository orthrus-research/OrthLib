package dev.orthlib.storage.io;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The I/O seam: every file operation of the storage library goes through one implementation of this interface
 * (docs/region-storage-format.md, section 11). {@link FileChannelIo} is the default; tests use an in-memory power-loss
 * double, fault injection and tracing through the same seam.
 *
 * <p>Implementations must be safe for concurrent use.
 *
 * <p>Each failure should be a fresh exception. The library tells a failure for lack of space by the operation that
 * threw it (section 9.2): only a write, force, creation or folder sync can lack space. It knows a failure by its
 * identity, so an implementation that throws one cached instance for several operations gets each instance judged by
 * the last operation that threw it.
 */
public interface StorageIo {
    /**
     * Opens a file.
     *
     * @throws java.nio.file.NoSuchFileException when the file is missing and the mode does not create it
     * @throws java.nio.file.FileAlreadyExistsException when the mode is {@link OpenMode#CREATE_NEW} and the file exists
     */
    IoFile open(Path path, OpenMode mode) throws IOException;

    /** Whether a regular file exists at the path. */
    boolean exists(Path path) throws IOException;

    /** Whether a directory exists at the path. */
    boolean isDirectory(Path path) throws IOException;

    /**
     * Creates a directory if it is missing (its parent must exist).
     *
     * @return true when this call created it
     */
    boolean createDirectory(Path directory) throws IOException;

    /**
     * Makes the directory's entries durable (an fsync of the directory on POSIX). An implementation for a platform
     * that cannot open a directory (Windows) may do nothing.
     */
    void syncDirectory(Path directory) throws IOException;

    /**
     * The names of the regular files in a directory, in no particular order. The library lists the store folders only
     * after an unclean stop (docs/region-storage-format.md, section 6.4.6), so a seam that cannot list leaves the
     * default, and such an open is refused.
     *
     * @throws java.nio.file.NoSuchFileException when the directory does not exist
     */
    default java.util.List<String> list(Path directory) throws IOException {
        throw new IOException("this I/O seam cannot list " + directory);
    }

    /**
     * The usable bytes of the file system that holds {@code path} (which need not exist: its nearest existing folder
     * counts), or -1 when the seam cannot tell. The library asks only after an operation failed, to tell a failure for
     * lack of space apart from others (docs/region-storage-format.md, section 9.2), so it may be slow.
     */
    default long usableSpace(Path path) throws IOException {
        return -1;
    }

    /** How a file is opened. */
    enum OpenMode {
        /** Read only; the file must exist. */
        READ,
        /** Read and write; the file must exist. */
        READ_WRITE,
        /** Read and write; the file must not exist, and is created empty. */
        CREATE_NEW,
        /** Read and write; the file is created empty when it is missing. */
        CREATE
    }
}
