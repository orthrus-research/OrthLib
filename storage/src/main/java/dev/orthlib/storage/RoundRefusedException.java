package dev.orthlib.storage;

import org.jspecify.annotations.Nullable;

/**
 * A round refused before anything of it was written (docs/region-storage-format.md, section 6.4.3): it names a dead or
 * refused file, a value was refused by the size limits, it has more than 65,535 files, an earlier abort's note is not
 * yet durable, or the group refuses writing. The caller keeps every entry.
 */
public final class RoundRefusedException extends StorageException {
    private static final long serialVersionUID = 1L;

    public RoundRefusedException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
