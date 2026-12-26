package dev.orthlib.storage;

/** A value over the store's maximum raw bytes, or whose record would be over its maximum record bytes (section 4.6). */
public final class RecordTooLargeException extends StorageException {
    private static final long serialVersionUID = 1L;

    public RecordTooLargeException(String message) {
        super(message);
    }
}
