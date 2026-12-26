package dev.orthlib.storage;

import org.jspecify.annotations.Nullable;

/**
 * A file that failed with the rest of its round: another file of the round failed before the commit point, so nothing
 * of the round was published (docs/region-storage-format.md, section 6.4.4). The caller keeps the file's entries and
 * commits them again; the cause is the other file's failure.
 */
public final class RoundAbortedException extends StorageException {
    private static final long serialVersionUID = 1L;

    public RoundAbortedException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
