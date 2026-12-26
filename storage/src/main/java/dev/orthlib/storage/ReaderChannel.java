package dev.orthlib.storage;

import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * A region file's read-only channel, shared by readers through positional reads (docs/region-storage-format.md,
 * section 9.3). An interrupt during a read closes it for every reader: the interrupted reader gets a
 * {@link StorageInterruptedException}, and the others reopen it and retry. One reopen happens per closed channel,
 * through a generation counter. A read follows at most 64 closes (another thread's interrupt, or the open-file budget
 * closing an idle channel) before it gives up with a {@link StorageException}.
 */
final class ReaderChannel {
    /** Closes that one read follows before it gives up. */
    private static final int REOPENS = 64;

    private record Open(Io.File file, long generation) {
    }

    private final Io io;
    private final Path path;
    private final Runnable onOpen;
    private final Object lock = new Object();
    private volatile @Nullable Open current;
    private long generation;
    private boolean closed;

    ReaderChannel(Io io, Path path, Runnable onOpen) {
        this.io = io;
        this.path = path;
        this.onOpen = onOpen;
    }

    private Open open(@Nullable Open stale) throws IOException {
        boolean opened = false;
        synchronized (lock) {
            Open c = current;
            if (c != null && c != stale && c.file().isOpen()) {
                return c;
            }
            if (closed) {
                throw new ClosedChannelException();
            }
            if (c != null) {
                c.file().close();
            }
            Open o = new Open(io.open(0, path, StorageIo.OpenMode.READ), ++generation);
            current = o;
            opened = true;
        }
        // Outside the lock: the group may close other files' reader channels to stay within its budget.
        if (opened) {
            onOpen.run();
        }
        return current();
    }

    private Open current() throws IOException {
        Open c = current;
        if (c == null) {
            throw new ClosedChannelException();
        }
        return c;
    }

    /** Reads {@code length} bytes at {@code position}; returns fewer only at the end of the file. */
    byte[] read(long position, int length, long round) throws IOException {
        IOException last = null;
        Open o = current;
        for (int attempt = 0; attempt <= REOPENS; attempt++) {
            try {
                if (o == null || !o.file().isOpen()) {
                    o = open(o);
                }
                ByteBuffer dst = ByteBuffer.allocate(length);
                int n = o.file().readFully(round, dst, position);
                byte[] b = dst.array();
                return n == length ? b : java.util.Arrays.copyOf(b, n);
            } catch (ClosedByInterruptException e) {
                throw interrupted(e);
            } catch (ClosedChannelException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw interrupted(e);
                }
                last = e;
                o = null;
            }
        }
        throw new StorageException("the reader channel of " + path + " closed " + (REOPENS + 1) + " times under one "
                + "read", last);
    }

    /** Whether a channel is open now. */
    boolean isOpen() {
        Open c = current;
        return c != null && c.file().isOpen();
    }

    /** The file's size, through the channel (reopened as a read would be). */
    long size() throws IOException {
        Open o = current;
        IOException last = null;
        for (int attempt = 0; attempt <= REOPENS; attempt++) {
            try {
                if (o == null || !o.file().isOpen()) {
                    o = open(o);
                }
                return o.file().size();
            } catch (ClosedByInterruptException e) {
                throw interrupted(e);
            } catch (ClosedChannelException e) {
                if (Thread.currentThread().isInterrupted()) {
                    throw interrupted(e);
                }
                last = e;
                o = null;
            }
        }
        throw new StorageException("the reader channel of " + path + " kept closing", last);
    }

    private StorageInterruptedException interrupted(IOException e) {
        Thread.currentThread().interrupt();
        return new StorageInterruptedException("interrupted while reading " + path, e);
    }

    /** Closes the channel; the next read reopens it, unless {@link #shut} was called. */
    void closeChannel() {
        synchronized (lock) {
            Open c = current;
            current = null;
            if (c != null) {
                c.file().close();
            }
        }
    }

    /** Closes the channel for good: the group is closing. */
    void shut() {
        synchronized (lock) {
            closed = true;
        }
        closeChannel();
    }

    long generation() {
        synchronized (lock) {
            return generation;
        }
    }
}
