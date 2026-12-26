package dev.orthlib.storage;

import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * A seam that wraps another, runs a hook before each file operation and before a channel's close (which may interrupt
 * the thread, throw, or do other work), and counts the channels open per path.
 */
final class HookIo implements StorageIo {
    enum Op {
        READ,
        WRITE,
        FORCE,
        TRUNCATE,
        /** Before the channel's first close. */
        CLOSE
    }

    @FunctionalInterface
    interface Hook {
        void before(Path path, Op op, boolean writable) throws IOException;
    }

    private final StorageIo inner;
    private volatile Hook hook = (p, o, w) -> {
    };
    private final Map<Path, Integer> open = new HashMap<>();

    HookIo(StorageIo inner) {
        this.inner = inner;
    }

    void hook(Hook h) {
        hook = h;
    }

    void clearHook() {
        hook = (p, o, w) -> {
        };
    }

    /** The paths with at least one open channel, and how many. */
    synchronized Map<Path, Integer> openChannels() {
        return new HashMap<>(open);
    }

    private synchronized void opened(Path p) {
        open.merge(p, 1, Integer::sum);
    }

    private synchronized void closed(Path p) {
        open.computeIfPresent(p, (k, n) -> n > 1 ? n - 1 : null);
    }

    @Override
    public IoFile open(Path path, OpenMode mode) throws IOException {
        IoFile f = inner.open(path, mode);
        opened(path);
        boolean writable = mode != OpenMode.READ;
        return new IoFile() {
            private boolean done;

            @Override
            public int read(ByteBuffer dst, long position) throws IOException {
                hook.before(path, Op.READ, writable);
                return f.read(dst, position);
            }

            @Override
            public int write(ByteBuffer src, long position) throws IOException {
                hook.before(path, Op.WRITE, writable);
                return f.write(src, position);
            }

            @Override
            public void force() throws IOException {
                hook.before(path, Op.FORCE, writable);
                f.force();
            }

            @Override
            public void truncate(long size) throws IOException {
                hook.before(path, Op.TRUNCATE, writable);
                f.truncate(size);
            }

            @Override
            public long size() throws IOException {
                return f.size();
            }

            @Override
            public boolean tryLock(boolean shared) throws IOException {
                return f.tryLock(shared);
            }

            @Override
            public boolean isOpen() {
                return f.isOpen();
            }

            @Override
            public void close() throws IOException {
                synchronized (this) {
                    if (done) {
                        return;
                    }
                    done = true;
                }
                hook.before(path, Op.CLOSE, writable);
                closed(path);
                f.close();
            }
        };
    }

    @Override
    public boolean exists(Path path) throws IOException {
        return inner.exists(path);
    }

    @Override
    public boolean isDirectory(Path path) throws IOException {
        return inner.isDirectory(path);
    }

    @Override
    public boolean createDirectory(Path directory) throws IOException {
        return inner.createDirectory(directory);
    }

    @Override
    public void syncDirectory(Path directory) throws IOException {
        inner.syncDirectory(directory);
    }

    @Override
    public long usableSpace(Path path) throws IOException {
        return inner.usableSpace(path);
    }

    @Override
    public java.util.List<String> list(Path directory) throws IOException {
        return inner.list(directory);
    }
}
