package dev.orthlib.storage.io;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * One open file of the I/O seam. Reads and writes are positional and may be used by several threads at once. The
 * channel semantics are those of {@link java.nio.channels.FileChannel}: an interrupt during an operation closes the
 * file for every thread and throws {@link java.nio.channels.ClosedByInterruptException} in the interrupted one, and
 * other threads see {@link java.nio.channels.AsynchronousCloseException} or
 * {@link java.nio.channels.ClosedChannelException}.
 */
public interface IoFile extends AutoCloseable {
    /** Reads into {@code dst} from {@code position}; returns the bytes read, or -1 at the end of the file. */
    int read(ByteBuffer dst, long position) throws IOException;

    /** Writes {@code src} at {@code position}; returns the bytes written. */
    int write(ByteBuffer src, long position) throws IOException;

    /** Makes the file's data and its size durable ({@code fdatasync} on Linux). */
    void force() throws IOException;

    /** Cuts the file to {@code size} bytes, if it is longer. */
    void truncate(long size) throws IOException;

    /** The file's current size in bytes. */
    long size() throws IOException;

    /**
     * Tries to take a lock on the whole file, held until this file is closed. A shared lock needs a readable file, an
     * exclusive lock a writable one.
     *
     * @return false when another holder (another process, or another open file in this one) has a conflicting lock
     */
    boolean tryLock(boolean shared) throws IOException;

    boolean isOpen();

    @Override
    void close() throws IOException;
}
