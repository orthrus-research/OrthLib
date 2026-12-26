package dev.orthlib.storage.io;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The default I/O seam: {@link FileChannel} on the default file system. {@link IoFile#force()} is
 * {@code force(false)}, which is {@code fdatasync} on Linux. A directory sync opens the directory read-only and forces
 * it; on Windows, where Java cannot open a directory, it does nothing (docs/region-storage-format.md, section 9.1).
 */
public final class FileChannelIo implements StorageIo {
    private static final FileChannelIo INSTANCE = new FileChannelIo(
            !System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));

    private final boolean syncDirectories;

    private FileChannelIo(boolean syncDirectories) {
        this.syncDirectories = syncDirectories;
    }

    /** The shared instance; it holds no state. */
    public static FileChannelIo instance() {
        return INSTANCE;
    }

    @Override
    public IoFile open(Path path, OpenMode mode) throws IOException {
        OpenOption[] options = switch (mode) {
            case READ -> new OpenOption[] {StandardOpenOption.READ};
            case READ_WRITE -> new OpenOption[] {StandardOpenOption.READ, StandardOpenOption.WRITE};
            case CREATE_NEW -> new OpenOption[] {StandardOpenOption.READ, StandardOpenOption.WRITE,
                StandardOpenOption.CREATE_NEW};
            case CREATE -> new OpenOption[] {StandardOpenOption.READ, StandardOpenOption.WRITE,
                StandardOpenOption.CREATE};
        };
        return new ChannelFile(FileChannel.open(path, options));
    }

    @Override
    public boolean exists(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public boolean isDirectory(Path path) {
        return Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
    }

    @Override
    public boolean createDirectory(Path directory) throws IOException {
        try {
            Files.createDirectory(directory);
            return true;
        } catch (FileAlreadyExistsException e) {
            if (Files.isDirectory(directory)) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public java.util.List<String> list(Path directory) throws IOException {
        java.util.List<String> out = new java.util.ArrayList<>();
        try (java.nio.file.DirectoryStream<Path> d = Files.newDirectoryStream(directory)) {
            for (Path p : d) {
                if (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) {
                    out.add(p.getFileName().toString());
                }
            }
        }
        return out;
    }

    @Override
    public long usableSpace(Path path) throws IOException {
        Path p = path.toAbsolutePath();
        while (p != null && !Files.exists(p)) {
            p = p.getParent();
        }
        return p == null ? -1 : Files.getFileStore(p).getUsableSpace();
    }

    @Override
    public void syncDirectory(Path directory) throws IOException {
        if (!syncDirectories) {
            return;
        }
        try (FileChannel channel = FileChannel.open(directory, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }

    private static final class ChannelFile implements IoFile {
        private final FileChannel channel;
        private @Nullable FileLock lock;

        ChannelFile(FileChannel channel) {
            this.channel = channel;
        }

        @Override
        public int read(ByteBuffer dst, long position) throws IOException {
            return channel.read(dst, position);
        }

        @Override
        public int write(ByteBuffer src, long position) throws IOException {
            return channel.write(src, position);
        }

        @Override
        public void force() throws IOException {
            channel.force(false);
        }

        @Override
        public void truncate(long size) throws IOException {
            channel.truncate(size);
        }

        @Override
        public long size() throws IOException {
            return channel.size();
        }

        @Override
        public synchronized boolean tryLock(boolean shared) throws IOException {
            if (lock != null) {
                return true;
            }
            try {
                lock = channel.tryLock(0, Long.MAX_VALUE, shared);
            } catch (OverlappingFileLockException e) {
                return false;
            }
            return lock != null;
        }

        @Override
        public boolean isOpen() {
            return channel.isOpen();
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }
}
