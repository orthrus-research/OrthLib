package dev.orthlib.storage;

import java.nio.file.Path;

/** A region file or manifest with no root that verifies (docs/region-storage-format.md, section 5.2, step 5). */
public final class CorruptFileException extends StorageException {
    private static final long serialVersionUID = 1L;
    private final transient Path file;

    public CorruptFileException(Path file, String reason) {
        super(file + " is corrupt: " + reason);
        this.file = file;
    }

    public Path file() {
        return file;
    }
}
