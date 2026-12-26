package dev.orthlib.storage;

/**
 * The calling thread was interrupted during a file operation (section 9.3). Its interrupt status stays set. The
 * library never interrupts a thread itself.
 */
public final class StorageInterruptedException extends StorageException {
    private static final long serialVersionUID = 1L;

    public StorageInterruptedException(String message, Throwable cause) {
        super(message, cause);
    }
}
