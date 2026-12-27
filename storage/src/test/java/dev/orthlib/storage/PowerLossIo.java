package dev.orthlib.storage;

import dev.orthlib.storage.io.IoFile;
import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.ClosedChannelException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/**
 * The in-memory power-loss double: a file system with a volatile state (the page cache, what reads
 * see) and a durable state (the disk). Writes go to the cache and are queued per 512-byte sector until a force. A
 * crash is either a process kill, which keeps the cache and its dirty sectors, or a power loss, which applies any
 * subset of the dirty sectors (a torn write at 512 bytes) and forgets the rest. A new file's directory entry is
 * durable only after a sync of its folder.
 *
 * <p>A failed force can drop its dirty sectors without writing them, while the cache still shows them, as Linux does
 * after an fsync error. Every mutating operation is numbered; {@link #crashAt} stops the process before one of them by
 * throwing {@link Crash}, and {@link #failOps} and the force faults make chosen ones fail.
 *
 * <p>The double is one process. Locks are POSIX record locks: closing any channel on a file drops every lock on it.
 * A thread whose interrupt status is set finds the channel it uses closed, as {@code FileChannel} does: the operation
 * throws {@link ClosedByInterruptException}, and the channel's close drops the file's locks. {@link #interruptAt} sets
 * the status just before a chosen operation. {@link IoBug} breaks one of the promises the engine relies on, so that the
 * checker can show it would notice.
 */
final class PowerLossIo implements StorageIo {
    /** The simulated process died. Thrown from the mutating operation it died before, and from every later call. */
    static final class Crash extends Error {
        private static final long serialVersionUID = 1L;

        Crash() {
            super("simulated crash", null, false, false);
        }
    }

    private record Dirty(Path file, long sector, byte @Nullable [] data, long sizeAfter) {
        // data null: a truncate to sizeAfter
    }

    /**
     * One file's bytes. Copies of a node share the two arrays, so nothing writes into {@code disk} or {@code cache}
     * directly: a writer takes {@link #ownDisk} or {@link #ownCache}, which copies an array that may be shared.
     */
    private static final class Node {
        byte[] disk = new byte[0];
        long diskSize;
        byte[] cache = new byte[0];
        long cacheSize;
        boolean entryDurable;
        /** Whether another node, or this node's other field, may hold the same array. */
        private boolean diskShared;
        private boolean cacheShared;

        Node copy() {
            Node n = new Node();
            diskShared = true;
            cacheShared = true;
            n.diskShared = true;
            n.cacheShared = true;
            n.disk = disk;
            n.diskSize = diskSize;
            n.cache = cache;
            n.cacheSize = cacheSize;
            n.entryDurable = entryDurable;
            return n;
        }

        /** The cache becomes what is on the disk, as after a power loss. */
        void cacheFromDisk() {
            cache = disk;
            diskShared = true;
            cacheShared = true;
            cacheSize = diskSize;
        }

        /** The disk bytes to write into: at least {@code size} long, and no one else's. */
        byte[] ownDisk(long size) {
            byte[] b = ensure(disk, size);
            disk = b == disk && diskShared ? b.clone() : b;
            diskShared = false;
            return disk;
        }

        /** The cache bytes to write into: at least {@code size} long, and no one else's. */
        byte[] ownCache(long size) {
            byte[] b = ensure(cache, size);
            cache = b == cache && cacheShared ? b.clone() : b;
            cacheShared = false;
            return cache;
        }
    }

    /** A planned failure of a force (by its number among forces), and what reaches the disk before it fails. */
    record ForceFault(int force, Drop drop) {
    }

    enum Drop {
        /** No dirty sector reaches the disk; the cache keeps them, clean: they never will. */
        NONE,
        /** Every other dirty sector of the file reaches the disk (the first, the third, ...); the rest are dropped. */
        SOME,
        /** Every dirty sector reaches the disk, but the force still reports a failure. */
        ALL
    }

    /** {@code count} forces of one file in a row fail, from its force number {@code from} (0-based, per file). */
    record FileForceFault(Path file, int from, int count, Drop drop) {
    }

    /** I/O that breaks a promise the engine relies on. */
    enum IoBug {
        NONE,
        /**
         * The first force of a region file opened for read and write (the force that makes a recovered root durable)
         * returns at once and writes nothing, as a device that acknowledges a flush it did not do.
         */
        FORCE_AFTER_REOPEN_DOES_NOTHING,
        /** A write of bytes that the page cache already shows is skipped, so it never dirties them. */
        IDENTICAL_WRITES_SKIPPED,
        /** A directory sync returns but makes no entry durable. */
        DIRECTORY_SYNC_DOES_NOTHING
    }

    private final Map<Path, Node> files;
    private final Map<Path, Boolean> dirs; // value: entry durable
    private final List<Dirty> dirty;
    private final Set<LockedFile> locks = new HashSet<>();
    private int mutations;
    private int forces;
    private int crashAt = Integer.MAX_VALUE;
    private final Map<Integer, Drop> forceFaults = new HashMap<>();
    private final List<FileForceFault> fileForceFaults = new ArrayList<>();
    private final Map<Path, Integer> fileForces = new HashMap<>();
    private final Set<Integer> failingOps = new HashSet<>();
    private int failWriteAt = -1;
    private int interruptAt = -1;
    private IoBug bug = IoBug.NONE;
    private final List<String> ops = new ArrayList<>();
    private final Set<Path> failingForces = new HashSet<>();
    private final Set<Path> failingWrites = new HashSet<>();
    private boolean dead;
    private Full full = Full.NO;
    private boolean fullManifest;
    private Set<String> fullOps = Set.of("write");
    /** The usable space {@link #usableSpace} reports when set (not -2). */
    private long usable = -2;
    private final Set<Path> failingReads = new HashSet<>();

    /** How a full disk shows ({@link #fill}): what its writes throw, and the usable space the double reports. */
    enum Full {
        /** There is room: writes go through, and the usable space is 1 TiB. */
        NO,
        /** ENOSPC in English; the usable space is 1 TiB, as with a quota or btrfs out of metadata room. */
        TEXT,
        /** A text no JVM knows ({@link #UNKNOWN_TEXT}), and no usable space: recognised by the free space alone. */
        FREE_SPACE,
        /** A text no JVM knows, and 1 TiB usable: not recognised, so each failure counts (section 9.2). */
        UNRECOGNISED
    }

    /**
     * What a full disk says when the library cannot know it: made up, so that no JVM's own ENOSPC text matches it,
     * whatever the language of its messages.
     */
    static final String UNKNOWN_TEXT = "injected: the medium refused the bytes (in words this library has never seen)";

    PowerLossIo() {
        files = new LinkedHashMap<>();
        dirs = new LinkedHashMap<>();
        dirty = new ArrayList<>();
    }

    private PowerLossIo(Map<Path, Node> files, Map<Path, Boolean> dirs, List<Dirty> dirty) {
        this.files = files;
        this.dirs = dirs;
        this.dirty = dirty;
    }

    /** Adds a directory that already exists durably (the world folder). */
    synchronized PowerLossIo withDirectory(Path dir) {
        dirs.put(dir, true);
        return this;
    }

    /** The process dies before mutating operation {@code n} (0-based). */
    synchronized void crashAt(int n) {
        crashAt = n;
    }

    /** Adds a failing force, by its number among all forces. */
    synchronized void failForce(ForceFault fault) {
        forceFaults.put(fault.force(), fault.drop());
    }

    synchronized void failForces(FileForceFault fault) {
        fileForceFaults.add(fault);
    }

    /** The mutating operations {@code ops} fail with an I/O error; a failing force drops its sectors. */
    synchronized void failOps(Set<Integer> ops) {
        failingOps.addAll(ops);
    }

    /** The thread's interrupt status is set just before mutating operation {@code n}. */
    synchronized void interruptAt(int n) {
        interruptAt = n;
    }

    synchronized void plant(IoBug b) {
        bug = b;
    }

    /** Each mutating operation so far, by number: its kind and path ("write /mem/world/regions.manifest"). */
    synchronized List<String> ops() {
        return new ArrayList<>(ops);
    }

    /** Whether some channel holds a lock on the file. One process: another would find it locked. */
    synchronized boolean locked(Path p) {
        for (LockedFile l : locks) {
            if (l.path().equals(p)) {
                return true;
            }
        }
        return false;
    }

    /** The files and folders whose directory entries are not yet durable. */
    synchronized List<Path> unsyncedEntries() {
        List<Path> out = new ArrayList<>();
        dirs.forEach((d, durable) -> {
            if (!durable) {
                out.add(d);
            }
        });
        files.forEach((f, n) -> {
            if (!n.entryDurable) {
                out.add(f);
            }
        });
        return out;
    }

    /** The write that is mutating operation {@code n} fails with an I/O error that does not say why. */
    synchronized void failWriteAt(int n) {
        failWriteAt = n;
    }

    /** Every force of the file fails, dropping its dirty sectors, until {@link #healForces}. */
    synchronized void failForcesOf(Path file) {
        failingForces.add(file);
    }

    synchronized void healForces(Path file) {
        failingForces.remove(file);
    }

    /** Every write to the file fails with an I/O error that does not say why, until {@link #healWrites}. */
    synchronized void failWritesOf(Path file) {
        failingWrites.add(file);
    }

    synchronized void healWrites(Path file) {
        failingWrites.remove(file);
    }

    /**
     * From now on, every write to a region file fails as {@code f} says (and to the manifest too, when {@code
     * manifest}), until {@code fill(Full.NO, false)}. A copy after a crash has room again.
     */
    synchronized void fill(Full f, boolean manifest) {
        fill(f, manifest, Set.of("write"));
    }

    /**
     * As {@link #fill(Full, boolean)}, failing the operations {@code ops} names: "write", "force" (whose dirty sectors
     * are then lost, as a failed fsync drops them), "create" (a region file or a folder, with a {@link
     * java.nio.file.FileSystemException} whose reason says why) and "sync" (a folder sync).
     */
    synchronized void fill(Full f, boolean manifest, Set<String> ops) {
        full = f;
        fullManifest = manifest && f != Full.NO;
        fullOps = Set.copyOf(ops);
    }

    /** From now on {@link #usableSpace} reports {@code bytes}, whatever the disk is filled with. */
    synchronized void usable(long bytes) {
        usable = bytes;
    }

    /** Every read of the file fails with an I/O error (a damaged medium), until {@link #healReads}. */
    synchronized void failReadsOf(Path file) {
        failingReads.add(file);
    }

    synchronized void healReads(Path file) {
        failingReads.remove(file);
    }

    @Override
    public synchronized long usableSpace(Path path) {
        if (usable != -2) {
            return usable;
        }
        return full == Full.FREE_SPACE ? 0 : 1L << 40;
    }

    /** Whether the full disk fails operation {@code op} on {@code path}: a region file, a folder, or the manifest. */
    private boolean fullFor(String op, Path path, boolean folder) {
        if (full == Full.NO || !fullOps.contains(op)) {
            return false;
        }
        return folder || path.toString().endsWith(".region")
                || fullManifest && path.getFileName().toString().equals(StorageGroup.MANIFEST);
    }

    private String fullText() {
        return full == Full.TEXT ? "No space left on device" : UNKNOWN_TEXT;
    }

    synchronized int mutations() {
        return mutations;
    }

    synchronized int forces() {
        return forces;
    }

    synchronized int dirtySectors() {
        return dirty.size();
    }

    synchronized boolean dead() {
        return dead;
    }

    private void alive() {
        if (dead) {
            throw new Crash();
        }
    }

    /**
     * Counts a mutating operation, dying first when it is the planned crash point; sets the interrupt status when it
     * is the planned interrupt.
     */
    private int mutate(String kind, Path path) {
        alive();
        int n = mutations;
        if (n >= crashAt) {
            dead = true;
            throw new Crash();
        }
        mutations++;
        ops.add(kind + " " + path);
        if (n == interruptAt) {
            Thread.currentThread().interrupt();
        }
        return n;
    }

    private void failIf(int op) throws IOException {
        if (failingOps.contains(op)) {
            throw new IOException("injected I/O failure at operation " + op);
        }
    }

    private void dropLocks(Path p) {
        locks.removeIf(l -> l.path().equals(p));
    }

    // ---------------------------------------------------------------- crash outcomes

    /** A new process after a kill: the cache, the disk and the dirty sectors are as they were. */
    synchronized PowerLossIo afterKill() {
        return carry(new PowerLossIo(copyFiles(), new LinkedHashMap<>(dirs), new ArrayList<>(dirty)));
    }

    /** A new process keeps the planted I/O bug: it is the device's, not the process's. */
    private PowerLossIo carry(PowerLossIo o) {
        o.bug = bug;
        return o;
    }

    /**
     * A new process after a power loss in which exactly the dirty sectors {@code applied} (indexes into the dirty
     * list, in write order) reached the disk. Directory entries that were not synced survive when {@code keepEntries}.
     */
    synchronized PowerLossIo afterPowerLoss(BitSet applied, boolean keepEntries) {
        return afterPowerLoss(applied, p -> keepEntries);
    }

    /** As {@link #afterPowerLoss(BitSet, boolean)}, keeping exactly the unsynced entries {@code kept} accepts. */
    synchronized PowerLossIo afterPowerLoss(BitSet applied, Predicate<Path> kept) {
        Map<Path, Node> f = copyFiles();
        for (int i = 0; i < dirty.size(); i++) {
            if (applied.get(i)) {
                Dirty d = dirty.get(i);
                Node n = f.get(d.file());
                if (n != null) {
                    applyToDisk(n, d);
                }
            }
        }
        Map<Path, Boolean> d = new LinkedHashMap<>();
        for (Map.Entry<Path, Boolean> e : dirs.entrySet()) {
            Path parent = e.getKey().getParent();
            boolean parentKept = parent == null || d.containsKey(parent) || !dirs.containsKey(parent);
            if ((e.getValue() || kept.test(e.getKey())) && parentKept) {
                d.put(e.getKey(), true);
            }
        }
        Map<Path, Node> out = new LinkedHashMap<>();
        for (Map.Entry<Path, Node> e : f.entrySet()) {
            Node n = e.getValue();
            if (!n.entryDurable && !kept.test(e.getKey()) || !d.containsKey(e.getKey().getParent())) {
                continue;
            }
            n.entryDurable = true;
            n.cacheFromDisk();
            out.put(e.getKey(), n);
        }
        return carry(new PowerLossIo(out, d, new ArrayList<>()));
    }

    /** A copy of this state as a fresh, live process (for replaying from a post-crash state). */
    synchronized PowerLossIo copy() {
        return carry(new PowerLossIo(copyFiles(), new LinkedHashMap<>(dirs), new ArrayList<>(dirty)));
    }

    private Map<Path, Node> copyFiles() {
        Map<Path, Node> m = new LinkedHashMap<>();
        for (Map.Entry<Path, Node> e : files.entrySet()) {
            m.put(e.getKey(), e.getValue().copy());
        }
        return m;
    }

    private static void applyToDisk(Node n, Dirty d) {
        if (d.data() == null) {
            n.diskSize = Math.min(n.diskSize, d.sizeAfter());
            if (n.disk.length > n.diskSize) {
                Arrays.fill(n.ownDisk(0), (int) n.diskSize, n.disk.length, (byte) 0);
            }
            return;
        }
        long at = d.sector() * Format.SECTOR;
        System.arraycopy(d.data(), 0, n.ownDisk(at + Format.SECTOR), (int) at, Format.SECTOR);
        long end = Math.min(at + Format.SECTOR, d.sizeAfter());
        n.diskSize = Math.max(n.diskSize, end);
    }

    private static byte[] ensure(byte[] b, long size) {
        if (b.length >= size) {
            return b;
        }
        return Arrays.copyOf(b, (int) Math.max(size, b.length * 2L));
    }

    // ---------------------------------------------------------------- the seam

    @Override
    public synchronized IoFile open(Path path, OpenMode mode) throws IOException {
        alive();
        Node n = files.get(path);
        switch (mode) {
            case READ, READ_WRITE -> {
                if (n == null) {
                    throw new NoSuchFileException(path.toString());
                }
            }
            case CREATE_NEW, CREATE -> {
                if (n != null && mode == OpenMode.CREATE_NEW) {
                    throw new FileAlreadyExistsException(path.toString());
                }
                if (n == null) {
                    failIf(mutate("create", path));
                    if (fullFor("create", path, false)) {
                        throw new java.nio.file.FileSystemException(path.toString(), null, fullText());
                    }
                    if (!dirs.containsKey(path.getParent())) {
                        throw new NoSuchFileException(path.getParent().toString());
                    }
                    n = new Node();
                    files.put(path, n);
                }
            }
        }
        return new MemFile(path, mode != OpenMode.READ, mode == OpenMode.READ_WRITE);
    }

    @Override
    public synchronized boolean exists(Path path) {
        alive();
        return files.containsKey(path);
    }

    @Override
    public synchronized boolean isDirectory(Path path) {
        alive();
        return dirs.containsKey(path);
    }

    @Override
    public synchronized List<String> list(Path directory) throws IOException {
        alive();
        if (!dirs.containsKey(directory)) {
            throw new NoSuchFileException(directory.toString());
        }
        List<String> out = new ArrayList<>();
        for (Path f : files.keySet()) {
            if (directory.equals(f.getParent())) {
                out.add(f.getFileName().toString());
            }
        }
        return out;
    }

    @Override
    public synchronized boolean createDirectory(Path directory) throws IOException {
        alive();
        if (dirs.containsKey(directory)) {
            return false;
        }
        failIf(mutate("mkdir", directory));
        if (fullFor("create", directory, true)) {
            throw new java.nio.file.FileSystemException(directory.toString(), null, fullText());
        }
        if (!dirs.containsKey(directory.getParent())) {
            throw new NoSuchFileException(directory.getParent().toString());
        }
        dirs.put(directory, false);
        return true;
    }

    @Override
    public synchronized void syncDirectory(Path directory) throws IOException {
        failIf(mutate("sync", directory));
        if (fullFor("sync", directory, true)) {
            throw new IOException(fullText());
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new ClosedByInterruptException();
        }
        if (bug == IoBug.DIRECTORY_SYNC_DOES_NOTHING) {
            return;
        }
        for (Map.Entry<Path, Node> e : files.entrySet()) {
            if (directory.equals(e.getKey().getParent())) {
                e.getValue().entryDurable = true;
            }
        }
        for (Map.Entry<Path, Boolean> e : dirs.entrySet()) {
            if (directory.equals(e.getKey().getParent())) {
                e.setValue(true);
            }
        }
    }

    private record LockedFile(Path path, boolean shared, MemFile owner) {
    }

    private final class MemFile implements IoFile {
        private final Path path;
        private final boolean writable;
        private final boolean reopened;
        private boolean forced;
        private boolean open = true;

        MemFile(Path path, boolean writable, boolean reopened) {
            this.path = path;
            this.writable = writable;
            this.reopened = reopened;
        }

        /** An interrupted thread closes the channel, as {@code FileChannel} does; the close drops the file's locks. */
        private void interrupted() throws IOException {
            if (Thread.currentThread().isInterrupted()) {
                open = false;
                dropLocks(path);
                throw new ClosedByInterruptException();
            }
        }

        private Node node() throws IOException {
            alive();
            if (!open) {
                throw new ClosedChannelException();
            }
            interrupted();
            Node n = files.get(path);
            if (n == null) {
                throw new NoSuchFileException(path.toString());
            }
            return n;
        }

        @Override
        public int read(ByteBuffer dst, long position) throws IOException {
            synchronized (PowerLossIo.this) {
                Node n = node();
                if (failingReads.contains(path)) {
                    throw new IOException("Input/output error");
                }
                if (position >= n.cacheSize) {
                    return -1;
                }
                int len = (int) Math.min(dst.remaining(), n.cacheSize - position);
                // A file longer than its array (setLength) grows it; otherwise the array is only read, and stays shared.
                byte[] c = n.cache.length >= n.cacheSize ? n.cache : n.ownCache(n.cacheSize);
                dst.put(c, (int) position, len);
                return len;
            }
        }

        @Override
        public int write(ByteBuffer src, long position) throws IOException {
            synchronized (PowerLossIo.this) {
                Node n = node();
                if (!writable) {
                    throw new IOException("read-only");
                }
                int op = mutate("write", path);
                interrupted();
                if (op == failWriteAt || failingWrites.contains(path) || failingOps.contains(op)) {
                    throw new IOException("injected write failure");
                }
                if (fullFor("write", path, false)) {
                    throw new IOException(fullText());
                }
                int len = src.remaining();
                long end = position + len;
                if (bug == IoBug.IDENTICAL_WRITES_SKIPPED && end <= n.cacheSize
                        && ByteBuffer.wrap(n.cache, (int) position, len).equals(src)) {
                    src.position(src.limit());
                    return len;
                }
                src.get(n.ownCache(end + Format.SECTOR), (int) position, len);
                n.cacheSize = Math.max(n.cacheSize, end);
                for (long s = position / Format.SECTOR; s * Format.SECTOR < end; s++) {
                    byte[] data = Arrays.copyOfRange(n.cache, (int) (s * Format.SECTOR),
                            (int) ((s + 1) * Format.SECTOR));
                    dirty.add(new Dirty(path, s, data, n.cacheSize));
                }
                return len;
            }
        }

        @Override
        public void force() throws IOException {
            synchronized (PowerLossIo.this) {
                node();
                int op = mutate("force", path);
                interrupted();
                int number = forces++;
                int ofFile = fileForces.merge(path, 1, Integer::sum) - 1;
                if (bug == IoBug.FORCE_AFTER_REOPEN_DOES_NOTHING && reopened && !forced
                        && path.toString().endsWith(".region")) {
                    forced = true;
                    return;
                }
                forced = true;
                Drop drop = forceFaults.get(number);
                for (FileForceFault f : fileForceFaults) {
                    if (f.file().equals(path) && ofFile >= f.from() && ofFile < f.from() + f.count()) {
                        drop = f.drop();
                    }
                }
                if (drop == null && (failingForces.contains(path) || failingOps.contains(op))) {
                    drop = Drop.NONE;
                }
                boolean noRoom = drop == null && fullFor("force", path, false);
                if (noRoom) {
                    drop = Drop.NONE;
                }
                List<Dirty> mine = new ArrayList<>();
                for (Dirty d : dirty) {
                    if (d.file().equals(path)) {
                        mine.add(d);
                    }
                }
                dirty.removeAll(mine);
                Node n = files.get(path);
                for (int i = 0; i < mine.size(); i++) {
                    if (drop == null || drop == Drop.ALL || drop == Drop.SOME && i % 2 == 0) {
                        applyToDisk(n, mine.get(i));
                    }
                }
                if (noRoom) {
                    throw new IOException(fullText());
                }
                if (drop != null) {
                    throw new IOException("injected fsync failure");
                }
            }
        }

        @Override
        public void truncate(long size) throws IOException {
            synchronized (PowerLossIo.this) {
                Node n = node();
                if (size >= n.cacheSize) {
                    return;
                }
                failIf(mutate("truncate", path));
                interrupted();
                n.cacheSize = size;
                Arrays.fill(n.ownCache(0), (int) size, n.cache.length, (byte) 0);
                dirty.add(new Dirty(path, -1, null, size));
            }
        }

        @Override
        public long size() throws IOException {
            synchronized (PowerLossIo.this) {
                return node().cacheSize;
            }
        }

        @Override
        public boolean tryLock(boolean shared) throws IOException {
            synchronized (PowerLossIo.this) {
                node();
                for (LockedFile l : locks) {
                    if (l.path().equals(path) && l.owner() != this && (!shared || !l.shared())) {
                        return false;
                    }
                }
                locks.add(new LockedFile(path, shared, this));
                return true;
            }
        }

        @Override
        public boolean isOpen() {
            synchronized (PowerLossIo.this) {
                return open && !dead;
            }
        }

        @Override
        public void close() {
            synchronized (PowerLossIo.this) {
                open = false;
                dropLocks(path); // POSIX: closing any channel on a file drops the process's locks on it
            }
        }
    }

    /** The bytes the cache holds for a file, for tests. */
    synchronized byte @Nullable [] cacheBytes(Path p) {
        Node n = files.get(p);
        return n == null ? null : Arrays.copyOf(n.cache, (int) n.cacheSize);
    }

    synchronized Set<Path> filePaths() {
        return new HashSet<>(files.keySet());
    }

    /** Overwrites bytes in both the cache and the disk, as media corruption would. */
    synchronized void corrupt(Path p, long at, byte[] bytes) {
        Node n = files.get(p);
        System.arraycopy(bytes, 0, n.ownCache(at + bytes.length), (int) at, bytes.length);
        System.arraycopy(bytes, 0, n.ownDisk(at + bytes.length), (int) at, bytes.length);
    }

    /** Adds a file that is already durable with {@code bytes}, its directory entry too (a group copied in). */
    synchronized PowerLossIo withFile(Path p, byte[] bytes) {
        Node n = new Node();
        n.disk = bytes.clone();
        n.diskSize = bytes.length;
        n.cache = bytes.clone();
        n.cacheSize = bytes.length;
        n.entryDurable = true;
        files.put(p, n);
        return this;
    }

    /** Replaces a file in both states with its state in {@code other}, as copying one file in from another moment. */
    synchronized void transplant(PowerLossIo other, Path p) {
        Node n;
        synchronized (other) {
            n = other.files.get(p).copy();
        }
        files.put(p, n);
    }

    /** Removes a file from both states, as a user deleting it would. */
    synchronized void delete(Path p) {
        files.remove(p);
    }

    /** Sets a file's length in both states, as an aborted creation leaves it. */
    synchronized void setLength(Path p, long size) {
        Node n = files.get(p);
        n.cacheSize = size;
        n.diskSize = size;
    }
}
