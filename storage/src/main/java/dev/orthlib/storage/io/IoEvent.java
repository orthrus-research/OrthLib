package dev.orthlib.storage.io;

import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * One file operation the storage library made through its I/O seam, delivered synchronously to every
 * {@link IoListener} on the thread that made it, after the operation returned or failed.
 *
 * @param round the id of the round the operation belongs to, or 0 outside a round (reads, opening the group)
 * @param path the file or directory
 * @param op the operation
 * @param position the file offset of a read or write, the new size of a truncate, otherwise 0
 * @param length the bytes read or written, otherwise 0
 * @param failure the exception the operation threw, or null when it succeeded
 */
public record IoEvent(long round, Path path, Op op, long position, long length, @Nullable Throwable failure) {
    /** The operations of the seam. */
    public enum Op { OPEN, CREATE, READ, WRITE, FORCE, TRUNCATE, SYNC_DIRECTORY, CREATE_DIRECTORY, LOCK, CLOSE }
}
