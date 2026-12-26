package dev.orthlib.storage;

/** A group, store or file this library cannot open as asked: an unknown version or feature flag, or a mismatch. */
public final class IncompatibleFormatException extends StorageException {
    private static final long serialVersionUID = 1L;

    public IncompatibleFormatException(String message) {
        super(message);
    }
}
