package dev.orthlib.storage;

import org.jspecify.annotations.Nullable;

/**
 * A round's executor refused a task (it threw from {@code execute}, or was shut down when the round began). The file
 * fails for that round only: a refusal is not a failure of the disk, so it does not count towards the three failures
 * that fail a file (section 9.2).
 */
final class ExecutorRefusedException extends StorageException {
    private static final long serialVersionUID = 1L;

    ExecutorRefusedException(String message, @Nullable Throwable cause) {
        super(message, cause);
    }
}
