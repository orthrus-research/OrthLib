package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.io.FileChannelIo;
import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * The default I/O seam with one durability step left out, for the simulation's control runs: with it, the workload
 * no longer keeps the format's rules, and the simulation must report violations where the kernel shows it.
 */
final class FaultIo implements StorageIo {
    enum Fault {
        /** Nothing is left out: the default seam, with the {@link #failNextRegionForce} switch. */
        NONE,
        /** Every file force does nothing: the data stays in the page cache until the kernel writes it back. */
        NO_FORCE,
        /** Every directory fsync does nothing: new files and folders rely on the file system alone. */
        NO_DIR_SYNC
    }

    /**
     * When set, the next force of a region file fails without forcing anything, as an fsync error would, and clears
     * it: the workload's {@code --aborts} sets it once a round has written every root, so that the round aborts.
     */
    static final java.util.concurrent.atomic.AtomicBoolean failNextRegionForce =
            new java.util.concurrent.atomic.AtomicBoolean();

    private final StorageIo io = FileChannelIo.instance();
    private final Fault fault;

    FaultIo(Fault fault) {
        this.fault = fault;
    }

    @Override
    public long usableSpace(Path path) throws IOException {
        return io.usableSpace(path);
    }

    @Override
    public IoFile open(Path path, OpenMode mode) throws IOException {
        IoFile f = io.open(path, mode);
        boolean region = path.getFileName().toString().endsWith(".region");
        return new IoFile() {
            @Override
            public int read(ByteBuffer dst, long position) throws IOException {
                return f.read(dst, position);
            }

            @Override
            public int write(ByteBuffer src, long position) throws IOException {
                return f.write(src, position);
            }

            @Override
            public void force() throws IOException {
                if (region && failNextRegionForce.getAndSet(false)) {
                    throw new IOException("injected force failure");
                }
                if (fault != Fault.NO_FORCE) {
                    f.force();
                }
            }

            @Override
            public void truncate(long size) throws IOException {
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
                f.close();
            }
        };
    }

    @Override
    public boolean exists(Path path) throws IOException {
        return io.exists(path);
    }

    @Override
    public boolean isDirectory(Path path) throws IOException {
        return io.isDirectory(path);
    }

    @Override
    public boolean createDirectory(Path directory) throws IOException {
        return io.createDirectory(directory);
    }

    @Override
    public void syncDirectory(Path directory) throws IOException {
        if (fault != Fault.NO_DIR_SYNC) {
            io.syncDirectory(directory);
        }
    }

    @Override
    public java.util.List<String> list(Path directory) throws IOException {
        return io.list(directory);
    }
}
