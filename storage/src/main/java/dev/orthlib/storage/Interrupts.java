package dev.orthlib.storage;

import java.io.InterruptedIOException;
import java.nio.channels.ClosedByInterruptException;

/** Tells interrupts apart from I/O failures (docs/region-storage-format.md, section 9.3). */
final class Interrupts {
    private Interrupts() {
    }

    /** Whether {@code t}, or a cause of it, is an interrupt rather than a failure of the disk. */
    static boolean caused(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof ClosedByInterruptException || c instanceof InterruptedException
                    || c instanceof InterruptedIOException || c instanceof StorageInterruptedException) {
                return true;
            }
        }
        return false;
    }
}
