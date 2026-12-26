package dev.orthlib.storage;

import java.nio.file.Path;

/** Another writer (another process, or another open group in this one) holds the group (section 9.4). */
public final class GroupLockedException extends StorageException {
    private static final long serialVersionUID = 1L;

    public GroupLockedException(Path manifest) {
        super(manifest + " is locked by another writer");
    }
}
