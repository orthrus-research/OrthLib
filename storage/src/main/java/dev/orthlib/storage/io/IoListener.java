package dev.orthlib.storage.io;

/**
 * Receives the storage library's file operations, synchronously (see {@link IoEvent}), on the thread that did each one:
 * readers' threads, the committing thread, and the group's executor threads, several at once. A listener must be
 * thread-safe and fast, and must not call back into the library; an exception it throws fails the operation that
 * delivered the event.
 */
@FunctionalInterface
public interface IoListener {
    void onEvent(IoEvent event);
}
