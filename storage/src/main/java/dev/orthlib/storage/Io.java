package dev.orthlib.storage;

import dev.orthlib.storage.io.IoEvent;
import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.IoListener;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import org.jspecify.annotations.Nullable;

/** The seam as the library uses it: every operation is reported to the listeners, with its round id. */
final class Io {
    final StorageIo seam;
    private final List<IoListener> listeners;
    /**
     * The failures of operations that need space: writes, forces, creations and folder syncs, held weakly. Only these
     * can be a lack of space (docs/region-storage-format.md, section 9.2): a read that fails on a nearly full disk is
     * a failure of the medium, and counts. A failure is known by its identity, so the seam should throw a fresh
     * exception for each failure ({@link StorageIo} asks it to); when it throws one instance again, the last
     * operation that threw it decides, since every other operation's failure takes the mark off.
     */
    private final Set<Throwable> spaceFailures = Collections.synchronizedSet(Collections.newSetFromMap(
            new WeakHashMap<>()));

    Io(StorageIo seam, List<IoListener> listeners) {
        this.seam = seam;
        this.listeners = List.copyOf(listeners);
    }

    private void event(long round, Path path, IoEvent.Op op, long position, long length, @Nullable Throwable failure) {
        if (listeners.isEmpty()) {
            return;
        }
        IoEvent e = new IoEvent(round, path, op, position, length, failure);
        for (IoListener l : listeners) {
            l.onEvent(e);
        }
    }

    File open(long round, Path path, StorageIo.OpenMode mode) throws IOException {
        IoEvent.Op op = mode == StorageIo.OpenMode.CREATE_NEW || mode == StorageIo.OpenMode.CREATE
                ? IoEvent.Op.CREATE : IoEvent.Op.OPEN;
        try {
            IoFile f = seam.open(path, mode);
            event(round, path, op, 0, 0, null);
            return new File(path, f);
        } catch (IOException | RuntimeException e) {
            event(round, path, op, 0, 0, e);
            if (op == IoEvent.Op.CREATE) {
                spaceFailure(e);
            } else {
                otherFailure(e);
            }
            throw e;
        }
    }

    boolean exists(Path path) throws IOException {
        try {
            return seam.exists(path);
        } catch (IOException | RuntimeException e) {
            otherFailure(e);
            throw e;
        }
    }

    boolean isDirectory(Path path) throws IOException {
        try {
            return seam.isDirectory(path);
        } catch (IOException | RuntimeException e) {
            otherFailure(e);
            throw e;
        }
    }

    List<String> list(Path dir) throws IOException {
        try {
            return seam.list(dir);
        } catch (IOException | RuntimeException e) {
            otherFailure(e);
            throw e;
        }
    }

    boolean createDirectory(long round, Path dir) throws IOException {
        try {
            boolean made = seam.createDirectory(dir);
            event(round, dir, IoEvent.Op.CREATE_DIRECTORY, 0, made ? 1 : 0, null);
            return made;
        } catch (IOException | RuntimeException e) {
            event(round, dir, IoEvent.Op.CREATE_DIRECTORY, 0, 0, e);
            spaceFailure(e);
            throw e;
        }
    }

    void syncDirectory(long round, Path dir) throws IOException {
        try {
            seam.syncDirectory(dir);
            event(round, dir, IoEvent.Op.SYNC_DIRECTORY, 0, 0, null);
        } catch (IOException | RuntimeException e) {
            event(round, dir, IoEvent.Op.SYNC_DIRECTORY, 0, 0, e);
            spaceFailure(e);
            throw e;
        }
    }

    private void spaceFailure(Throwable t) {
        if (t instanceof IOException) {
            spaceFailures.add(t);
        }
    }

    /** A failure of an operation that needs no space: never a lack of space, even when the seam threw it before. */
    private void otherFailure(Throwable t) {
        spaceFailures.remove(t);
    }

    /** Whether {@code cause}, or one of its first 16 causes, is the failure of an operation that needs space. */
    boolean neededSpace(@Nullable Throwable cause) {
        Throwable t = cause;
        for (int i = 0; t != null && i < 16; i++) {
            if (spaceFailures.contains(t)) {
                return true;
            }
            t = t.getCause() == t ? null : t.getCause();
        }
        return false;
    }

    /** An open file, reporting its operations. */
    final class File implements AutoCloseable {
        final Path path;
        final IoFile file;

        File(Path path, IoFile file) {
            this.path = path;
            this.file = file;
        }

        /** Reads until {@code dst} is full or the file ends; returns the bytes read. */
        int readFully(long round, ByteBuffer dst, long position) throws IOException {
            int start = dst.position();
            try {
                while (dst.hasRemaining()) {
                    int n = file.read(dst, position + dst.position() - start);
                    if (n < 0) {
                        break;
                    }
                }
                event(round, path, IoEvent.Op.READ, position, dst.position() - start, null);
                return dst.position() - start;
            } catch (IOException | RuntimeException e) {
                event(round, path, IoEvent.Op.READ, position, dst.position() - start, e);
                otherFailure(e);
                throw e;
            }
        }

        void writeFully(long round, byte[] b, int off, int len, long position) throws IOException {
            ByteBuffer src = ByteBuffer.wrap(b, off, len);
            try {
                while (src.hasRemaining()) {
                    file.write(src, position + src.position() - off);
                }
                event(round, path, IoEvent.Op.WRITE, position, len, null);
            } catch (IOException | RuntimeException e) {
                event(round, path, IoEvent.Op.WRITE, position, src.position() - off, e);
                spaceFailure(e);
                throw e;
            }
        }

        void force(long round) throws IOException {
            try {
                file.force();
                event(round, path, IoEvent.Op.FORCE, 0, 0, null);
            } catch (IOException | RuntimeException e) {
                event(round, path, IoEvent.Op.FORCE, 0, 0, e);
                spaceFailure(e);
                throw e;
            }
        }

        void truncate(long round, long size) throws IOException {
            try {
                file.truncate(size);
                event(round, path, IoEvent.Op.TRUNCATE, size, 0, null);
            } catch (IOException | RuntimeException e) {
                event(round, path, IoEvent.Op.TRUNCATE, size, 0, e);
                otherFailure(e);
                throw e;
            }
        }

        long size() throws IOException {
            try {
                return file.size();
            } catch (IOException | RuntimeException e) {
                otherFailure(e);
                throw e;
            }
        }

        boolean tryLock(boolean shared) throws IOException {
            try {
                boolean ok = file.tryLock(shared);
                event(0, path, IoEvent.Op.LOCK, 0, ok ? 1 : 0, null);
                return ok;
            } catch (IOException | RuntimeException e) {
                event(0, path, IoEvent.Op.LOCK, 0, 0, e);
                otherFailure(e);
                throw e;
            }
        }

        boolean isOpen() {
            return file.isOpen();
        }

        @Override
        public void close() {
            try {
                file.close();
                event(0, path, IoEvent.Op.CLOSE, 0, 0, null);
            } catch (IOException | RuntimeException e) {
                event(0, path, IoEvent.Op.CLOSE, 0, 0, e);
            }
        }
    }
}
