package dev.orthlib.storage;

import java.io.IOException;
import org.jspecify.annotations.Nullable;

/** The base of the storage library's typed errors. */
public class StorageException extends IOException {
    private static final long serialVersionUID = 1L;

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
