package dev.orthlib.storage;

import java.nio.file.Path;

/**
 * A region file whose commits failed three times in a row: it takes no more commits in this process (section 9.2).
 * Reads keep working from its durable root.
 */
public final class FileFailedException extends StorageException {
    private static final long serialVersionUID = 1L;

    public FileFailedException(Path file, Throwable last) {
        super(file + " failed three commits in a row and takes no more commits in this process", last);
    }
}
