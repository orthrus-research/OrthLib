package dev.orthlib.storage;

import dev.orthlib.storage.io.StorageIo;
import dev.orthlib.storage.zstd.ZstdDictionary;
import dev.orthlib.storage.zstd.ZstdException;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import org.jspecify.annotations.Nullable;

/**
 * A dimension's storage (docs/region-storage-format.md, section 6): the manifest, the dictionaries and the stores in one
 * folder. Open it with {@link #open}; write through {@link #round()}; read through {@link #store(String)}.
 *
 * <p>Reads are lock-free and may run on any thread. One round at a time may write (section 9.4). The library starts
 * no threads: compression runs on the configured executor, and a round's forces on the configured force executor.
 */
public final class StorageGroup implements AutoCloseable {
    static final String MANIFEST = "regions.manifest";
    /** The process lock (section 9.4): held on a channel that nothing ever writes, so no interrupt can close it. */
    static final String LOCK = "regions.lock";
    static final String DICTS = "region-dicts";
    /** Epochs reserved per manifest write (section 6.2). */
    static final long EPOCH_BLOCK = 65_536;

    final Io io;
    final boolean readOnly;
    final PlantedBug planted;
    final @Nullable ZstdFrameDecoder zstd;
    private final Path folder;
    private final Executor executor;
    /** Readies and forces a round's files (section 6.3): the configured force executor, or else {@link #executor}. */
    private final Executor forceExecutor;
    final StorageConfig config;
    private final Path manifestPath;
    /** The manifest's channel, reopened after a failure or an interrupt closed it; null while closed. */
    private Io.@Nullable File manifestFile;
    /** The channel that holds the process lock; null when a read-only open found no lock file. */
    private final Held held;
    private ManifestBlock manifest;
    /** The group's dictionaries by lowercase hex SHA-256. */
    private final Map<String, Dictionary> dictionaries = new HashMap<>();
    private final Map<String, Store> stores = new LinkedHashMap<>();
    private final Semaphore permit = new Semaphore(1);
    private final AtomicLong rounds = new AtomicLong();
    private final ThreadLocal<Codecs.Encoder> encoders;
    private long nextEpoch;
    private long epochLimit;
    private volatile boolean closed;
    private final AtomicLong corruptReads = new AtomicLong();
    /** Ticks at every read and commit of a file, for the open-file budget's least-recently-used order. */
    private final AtomicLong uses = new AtomicLong();
    /** Files that may hold a channel (section 9.4, open-file budget); stale entries are dropped as found. */
    private final Set<RegionFile> withChannels = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final AtomicLong refusedFiles = new AtomicLong();
    /** Reads, reads that found no value, and committed records by codec; one LongAdder increment each. */
    private final LongAdder reads = new LongAdder();
    private final LongAdder readMisses = new LongAdder();
    private final LongAdder readFailures = new LongAdder();
    private final LongAdder committedCodec0 = new LongAdder();
    private final LongAdder committedCodec1 = new LongAdder();
    private final LongAdder committedCodec2 = new LongAdder();
    /** What became of the values this group's writers tried as codec 2. */
    private final Codecs.ZstdStats zstdStats = new Codecs.ZstdStats();

    // ---- all-or-nothing rounds (section 6.4). Written only under the commit permit (or by the open); the ranges are
    // read by readers too, through the volatile list.
    /** Reads of the scan in flight at once (section 6.4.6, step 1). */
    static final int SCAN_IN_FLIGHT = 64;
    /** A writer open with more ranges than this compacts them (section 6.4.8). */
    static final int COMPACT_AT = 64;
    /** The aborted ranges in force: the manifest's, plus one whose note is not yet durable. Immutable, sorted. */
    private volatile List<ManifestBlock.Range> ranges = List.of();
    /** For each range, the files that held a root in it and have not committed since; absent while unknown. */
    private final Map<ManifestBlock.Range, Set<RegionFile>> holders = new HashMap<>();
    /** W in memory: what the next manifest write records as decided. */
    private long decided;
    /** The epoch reservation the manifest held at open: a root at or above it, not written here, is foreign. */
    private long foreignFrom;
    /** Rule 6: the first root from the future that recovery met; the group then refuses writing. */
    private volatile @Nullable ForeignEpochException foreign;
    /**
     * The writer sessions whose roots are checked by tag (section 6.4.1): the manifest's, plus this one's once its
     * open wrote the manifest. Immutable, by first epoch; read by readers too.
     */
    private volatile List<ManifestBlock.Session> sessions = List.of();
    /** This writer session's tag, which every root it writes carries; 0 in a read-only open. */
    private long sessionTag;
    /** An aborted round's range is in {@link #ranges} but not yet durable (section 6.4.4). */
    private volatile boolean abortPending;
    private @Nullable Throwable noteFailure;
    private final LongAdder abortedRounds = new LongAdder();
    private final LongAdder pendingAborts = new LongAdder();
    private final LongAdder scans = new LongAdder();
    private final LongAdder scanNanos = new LongAdder();
    private final LongAdder refusedRollbacks = new LongAdder();
    private final LongAdder foreignRefusals = new LongAdder();
    private final LongAdder closeFailures = new LongAdder();
    private final LongAdder compactionFailures = new LongAdder();
    private final LongAdder outOfSpaceFailures = new LongAdder();
    private final LongAdder revivedFiles = new LongAdder();
    /**
     * The usable-space probes of failures (section 9.2), by folder: the figure and when it was taken. Under the
     * permit; the folders are the group's and its stores', and the map keeps at most {@link #PROBED_FOLDERS}.
     */
    private final LinkedHashMap<Path, long[]> probes = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, long[]> eldest) {
            return size() > PROBED_FOLDERS;
        }
    };
    static final int PROBED_FOLDERS = 16;

    private StorageGroup(Path folder, StorageConfig config, Io io, Held held, Io.File manifestFile,
            ManifestBlock manifest) {
        this.folder = folder;
        this.manifestPath = folder.resolve(MANIFEST);
        this.held = held;
        this.config = config;
        this.io = io;
        this.readOnly = config.readOnly;
        this.planted = config.planted;
        this.zstd = config.zstd;
        this.executor = config.executor;
        this.forceExecutor = config.forceExecutor;
        this.manifestFile = manifestFile;
        this.manifest = manifest;
        boolean deflate = config.writeCodec != StorageConfig.WriteCodec.STORED;
        int level = config.deflateLevel;
        Codecs.ZstdEncoder zstdEncoder = config.zstdEncoder;
        // Each frame is checked with the library's decoder, and with the group's own when that is another.
        ZstdFrameDecoder[] verifiers = !config.verifyZstd ? new ZstdFrameDecoder[0]
                : config.zstd == null || config.zstd == StorageConfig.PURE_JAVA_ZSTD
                        ? new ZstdFrameDecoder[] {StorageConfig.PURE_JAVA_ZSTD}
                        : new ZstdFrameDecoder[] {StorageConfig.PURE_JAVA_ZSTD, config.zstd};
        Codecs.ZstdStats stats = zstdStats;
        this.encoders = ThreadLocal.withInitial(() -> new Codecs.Encoder(deflate, level, zstdEncoder, stats,
                verifiers));
    }

    /**
     * Opens the group in {@code folder}, creating it when the folder holds no manifest and the group is opened for
     * writing. Checks the manifest and the dictionaries, takes the process lock, and reserves an epoch block.
     *
     * @throws GroupLockedException when another writer holds the group
     * @throws MissingDictionaryException when a listed dictionary is missing and cannot be repaired
     * @throws IncompatibleFormatException when the manifest has a version, flag or store this library cannot use
     * @throws CorruptFileException when the manifest has no valid slot
     */
    public static StorageGroup open(Path folder, StorageConfig config) throws IOException {
        Io io = new Io(config.io, config.listeners);
        Path mpath = folder.resolve(MANIFEST);
        if (config.readOnly) {
            Held held = hold(io, folder, false);
            Io.File f = null;
            try {
                try {
                    f = io.open(0, mpath, StorageIo.OpenMode.READ);
                } catch (NoSuchFileException e) {
                    throw new StorageException("no storage group in " + folder + " (no " + MANIFEST + ")", e);
                }
                ManifestBlock m = readManifest(io, f, mpath, config);
                if (m == null) {
                    throw new CorruptFileException(mpath, "no valid manifest slot");
                }
                StorageGroup g = new StorageGroup(folder, config, io, held, f, m);
                g.openRead();
                return g;
            } catch (IOException | RuntimeException e) {
                closeAll(f);
                held.release();
                throw e;
            }
        }
        if (!io.isDirectory(folder)) {
            if (io.createDirectory(0, folder) && folder.getParent() != null) {
                io.syncDirectory(0, folder.getParent());
            }
        }
        Held held = hold(io, folder, true);
        Io.File f = null;
        try {
            // A manifest that is missing next to the group's data is refused before anything is created (section 9.1).
            if (!io.exists(mpath) && anyGroupFolder(io, folder, config)) {
                throw new CorruptFileException(mpath, "the manifest is missing, but the group's folders exist");
            }
            f = io.open(0, mpath, StorageIo.OpenMode.CREATE);
            ManifestBlock m = readManifest(io, f, mpath, config);
            boolean created = m == null;
            if (m == null) {
                m = createManifest(io, f, folder, config);
            }
            StorageGroup g = new StorageGroup(folder, config, io, held, f, m);
            g.openWrite(!created);
            return g;
        } catch (IOException | RuntimeException e) {
            closeAll(f);
            held.release();
            throw e;
        }
    }

    // ---------------------------------------------------------------- the process lock (section 9.4)

    /**
     * The groups this process holds. Closing any channel on a file drops every POSIX lock the process holds on it, so
     * a second open in the same process must never open the lock file and close it again: it is decided here instead.
     * A folder that exists in its path's file system is known by its real path, whatever the seam, so a symlinked
     * spelling or a wrapping seam finds the same hold. A folder that does not (a seam with its own name space, such as
     * an in-memory one) is known by seam and spelled path. Read-only opens of one folder share one channel and its
     * shared lock. The entries are weak, since a hold's channel refers to its seam: a group dropped without close
     * frees its entry.
     */
    private static final Map<Path, WeakReference<Held>> REAL = new HashMap<>();
    private static final Map<StorageIo, Map<Path, WeakReference<Held>>> BY_SEAM = new WeakHashMap<>();
    /**
     * Lock-file channels of refused opens, kept open while this process holds any group: the refused file may be one
     * of ours under a name the table does not know (a hard link, a bind mount), and closing it would drop our lock.
     */
    private static final List<Io.File> PARKED = new ArrayList<>();
    /** Live holds, for {@link #PARKED}. */
    private static int holds;

    /** One folder's hold on {@code regions.lock}: a writer's, or the read-only opens' shared one. */
    private static final class Held {
        final Map<Path, WeakReference<Held>> folders;
        final Path key;
        final boolean writer;
        final Io.@Nullable File lock;
        int count = 1;

        Held(Map<Path, WeakReference<Held>> folders, Path key, boolean writer, Io.@Nullable File lock) {
            this.folders = folders;
            this.key = key;
            this.writer = writer;
            this.lock = lock;
        }

        /** Drops one open's share. The last one closes the channel inside the table's lock, so no reopen overlaps. */
        void release() {
            synchronized (REAL) {
                if (--count > 0) {
                    return;
                }
                folders.remove(key);
                closeAll(lock);
                if (--holds == 0) {
                    PARKED.forEach(StorageGroup::closeAll);
                    PARKED.clear();
                }
            }
        }
    }

    /**
     * Takes the process lock: an exclusive lock on {@code regions.lock} for a writer, a shared one for a reader when
     * the file exists (a group no writer ever opened has none). Refuses a writer when this process already has the
     * group open, and a reader when this process holds it for writing.
     */
    private static Held hold(Io io, Path folder, boolean writer) throws IOException {
        Path lpath = folder.resolve(LOCK);
        synchronized (REAL) {
            Path key;
            Map<Path, WeakReference<Held>> m;
            try {
                key = folder.toRealPath();
                m = REAL;
            } catch (IOException e) {
                key = folder.toAbsolutePath().normalize();
                m = BY_SEAM.computeIfAbsent(io.seam, s -> new HashMap<>());
            }
            WeakReference<Held> r = m.get(key);
            Held h = r != null ? r.get() : null;
            if (h != null) {
                if (writer || h.writer) {
                    throw new GroupLockedException(lpath);
                }
                h.count++;
                return h;
            }
            Io.File lock = null;
            if (writer || io.exists(lpath)) {
                lock = io.open(0, lpath, writer ? StorageIo.OpenMode.CREATE : StorageIo.OpenMode.READ);
                boolean locked;
                try {
                    locked = lock.tryLock(!writer);
                } catch (IOException | RuntimeException e) {
                    refused(lock);
                    throw e;
                }
                if (!locked) {
                    refused(lock);
                    throw new GroupLockedException(lpath);
                }
            }
            h = new Held(m, key, writer, lock);
            m.put(key, new WeakReference<>(h));
            holds++;
            return h;
        }
    }

    /** A lock-file channel that did not get its lock: closed at once only when this process holds no group. */
    private static void refused(Io.File lock) {
        if (holds == 0) {
            lock.close();
        } else {
            PARKED.add(lock);
        }
    }

    private static void closeAll(Io.@Nullable File... files) {
        for (Io.File f : files) {
            if (f != null) {
                f.close();
            }
        }
    }

    /** The valid manifest slot with the higher sequence; null when the manifest was never written. */
    private static @Nullable ManifestBlock readManifest(Io io, Io.File f, Path mpath, StorageConfig config)
            throws IOException {
        long size = f.size();
        if (size == 0) {
            // Never written, or cut to nothing: refused when the group's folders show that data exists.
            Path folder = mpath.getParent();
            if (folder != null && anyGroupFolder(io, folder, config)) {
                throw new CorruptFileException(mpath, "the manifest is empty, but the group's folders exist");
            }
            return null;
        }
        ByteBuffer buf = ByteBuffer.allocate(2 * Format.SLOT_BYTES);
        int n = f.readFully(0, buf, 0);
        byte[] b = buf.array();
        ManifestBlock best = null;
        String[] why = new String[2];
        for (int s = 0; s < 2; s++) {
            int from = s * Format.SLOT_BYTES;
            int avail = Math.max(0, Math.min(Format.SLOT_BYTES, n - from));
            try {
                ManifestBlock m = ManifestBlock.decode(Arrays.copyOfRange(b, from, from + Format.SLOT_BYTES), avail);
                if (m.slot() != s) {
                    throw new FormatException("manifest " + m.sequence() + " is in the wrong slot");
                }
                if (best == null || m.sequence() > best.sequence()) {
                    best = m;
                }
            } catch (FormatException e) {
                why[s] = e.getMessage();
            }
        }
        if (best == null) {
            // Never written, or a creation that did not complete: the group's folders are made only after the
            // manifest is durable, so their absence shows that no data exists.
            Path folder = mpath.getParent();
            if (folder != null && anyGroupFolder(io, folder, config)) {
                throw new CorruptFileException(mpath, "no valid manifest slot (slot 0: " + why[0] + "; slot 1: "
                        + why[1] + ")");
            }
            return null;
        }
        return best;
    }

    /** Whether any folder the group makes after its manifest exists: then the group holds data. */
    private static boolean anyGroupFolder(Io io, Path folder, StorageConfig config) throws IOException {
        if (io.isDirectory(folder.resolve(DICTS))) {
            return true;
        }
        for (StorageConfig.StoreConfig s : config.stores) {
            if (io.isDirectory(folder.resolve(s.spec().name()))) {
                return true;
            }
        }
        return false;
    }

    private static ManifestBlock createManifest(Io io, Io.File f, Path folder, StorageConfig config)
            throws IOException {
        List<StoreSpec> specs = new ArrayList<>();
        for (StorageConfig.StoreConfig s : config.stores) {
            specs.add(s.spec());
        }
        ManifestBlock m = new ManifestBlock(1, UUID.randomUUID(), Format.GROUP_ATOMIC, 0, 0, 1, 1, config.ownerFormat,
                specs, List.of(), Format.MINOR, List.of());
        byte[] slots = new byte[2 * Format.SLOT_BYTES];
        byte[] e = m.encode();
        System.arraycopy(e, 0, slots, Format.SLOT_BYTES, e.length);
        f.writeFully(0, slots, 0, slots.length, 0);
        f.force(0);
        io.syncDirectory(0, folder);
        return m;
    }

    private void checkFlags(boolean writing) throws IncompatibleFormatException {
        if ((manifest.incompat() & ~Format.GROUP_ATOMIC) != 0) {
            throw new IncompatibleFormatException(folder.resolve(MANIFEST) + " has incompat flags "
                    + Long.toHexString(manifest.incompat()) + " that this library does not know");
        }
        if (writing && manifest.roCompat() != 0) {
            throw new IncompatibleFormatException(folder.resolve(MANIFEST) + " has read-only-compat flags "
                    + Long.toHexString(manifest.roCompat()) + ": open it read-only");
        }
    }

    private void openRead() throws IOException {
        checkFlags(false);
        loadDictionaries();
        int index = 0;
        for (StoreSpec spec : manifest.stores()) {
            stores.put(spec.name(), new Store(this, spec, configDictionary(spec.name()), folder.resolve(spec.name()),
                    index++));
        }
        for (StorageConfig.StoreConfig s : config.stores) {
            StoreSpec known = manifestStore(s.spec().name());
            if (known != null && !known.equals(s.spec())) {
                throw new IncompatibleFormatException("store " + s.spec().name() + " is " + known + ", not "
                        + s.spec());
            }
            if (!stores.containsKey(s.spec().name())) {
                stores.put(s.spec().name(), new Store(this, s.spec(), s.dictionary(), folder.resolve(s.spec().name()),
                        index++));
            }
        }
        startRanges();
        // An unclean stop: decide its last round in memory, writing nothing (section 6.4.6).
        if (manifest.atomic() && Long.compareUnsigned(manifest.decidedEpoch(), manifest.epochReservation()) < 0
                && planted != PlantedBug.DECIDE_PER_FILE) {
            Verdict v = decide(scan(), manifest.decidedEpoch(), manifest.epochReservation(), true);
            switch (v.kind()) {
                case ABORTED -> addRange(new ManifestBlock.Range(v.epoch(), manifest.epochReservation()),
                        new LinkedHashSet<>(v.found()));
                case REFUSED -> {
                    if (v.foreign() != null) {
                        refuseForeign(v.foreign());
                    } else {
                        refusedRollbacks.increment();
                    }
                }
                default -> {
                }
            }
        }
    }

    /** The ranges and rule 6's bound, as the manifest read at open has them. */
    private void startRanges() {
        ranges = manifest.atomic() ? manifest.ranges() : List.of();
        sessions = manifest.atomic() ? manifest.sessions() : List.of();
        decided = manifest.decidedEpoch();
        foreignFrom = Math.max(1, manifest.epochReservation());
    }

    /** {@code readBack}: the manifest was read, not created by this open, so it may not be durable yet. */
    private void openWrite(boolean readBack) throws IOException {
        checkFlags(true);
        List<StoreSpec> specs = new ArrayList<>(manifest.stores());
        for (StorageConfig.StoreConfig s : config.stores) {
            StoreSpec known = manifestStore(s.spec().name());
            if (known == null) {
                if (specs.size() >= Format.MAX_STORES) {
                    throw new IncompatibleFormatException("a group holds at most " + Format.MAX_STORES + " stores");
                }
                specs.add(s.spec());
            } else if (!known.equals(s.spec())) {
                throw new IncompatibleFormatException("store " + s.spec().name() + " is " + known + ", not "
                        + s.spec());
            }
        }
        // Dictionaries: check the listed ones, taking missing or damaged ones from supplied copies. A refusal writes
        // nothing; the copies are written back only once the manifest is durable.
        List<Dictionary> repairs = loadDictionaries();
        for (int i = 0; i < specs.size(); i++) {
            StoreSpec spec = specs.get(i);
            stores.put(spec.name(), new Store(this, spec, configDictionary(spec.name()), folder.resolve(spec.name()),
                    i));
        }
        startRanges();
        long reservation = Math.max(1, manifest.epochReservation());
        // An unclean stop of a 1.1 group: decide its last round before anything is written (section 6.4.6). A refusal
        // throws here, having written nothing.
        Verdict verdict = Verdict.NONE;
        Scan scanned = null;
        if (manifest.atomic() && Long.compareUnsigned(manifest.decidedEpoch(), reservation) < 0
                && planted != PlantedBug.DECIDE_PER_FILE) {
            scanned = scan();
            verdict = decide(scanned, manifest.decidedEpoch(), reservation, false);
            if (verdict.kind() == Verdict.Kind.REFUSED) {
                if (verdict.foreign() != null) {
                    foreignRefusals.increment();
                    throw verdict.foreign();
                }
                refusedRollbacks.increment();
                if (config.recoverPerFileEpoch != verdict.epoch()) {
                    throw new UnsafeRecoveryException(verdict.epoch(), verdict.problems());
                }
            }
        }
        // A full session list: one scan checks every root's tag, so that the list can start again (section 6.4.1).
        boolean compacting = manifest.ranges().size() > config.compactAt;
        if (scanned == null && manifest.atomic()
                && (manifest.sessions().size() >= config.maxSessions || compacting)) {
            scanned = scan();
            ForeignEpochException fx = foreignIn(scanned, reservation);
            if (fx != null) {
                foreignRefusals.increment();
                throw fx;
            }
        }
        if (readBack) {
            // What this process read may be only in the page cache: an earlier process can have stopped before its
            // force or its folder sync, or seen that force fail. Write the slot again, force it and sync the folder
            // before anything is built on it, as recovery does for a region file's root (section 9.1).
            Io.File f = manifestFile;
            if (f == null) {
                throw new IllegalStateException("no manifest channel");
            }
            byte[] b = manifest.encode();
            f.writeFully(0, b, 0, b.length, (long) manifest.slot() * Format.SLOT_BYTES);
            f.force(0);
            io.syncDirectory(0, folder);
        }
        for (Dictionary d : repairs) {
            writeDictionary(d);
        }
        List<DictEntry> dicts = new ArrayList<>(manifest.dictionaries());
        // Check every new store dictionary before writing any, so that a refused open leaves no file behind.
        Map<String, Dictionary> added = new LinkedHashMap<>();
        for (StorageConfig.StoreConfig s : config.stores) {
            Dictionary d = s.dictionary();
            if (d == null || dictionaries.containsKey(d.sha256Hex()) || added.containsKey(d.sha256Hex())) {
                continue;
            }
            List<Dictionary> known = new ArrayList<>(dictionaries.values());
            known.addAll(added.values());
            for (Dictionary o : known) {
                if (o.id() == d.id()) {
                    throw new IncompatibleFormatException("dictionary " + d.sha256Hex() + " has the id "
                            + Integer.toUnsignedString(d.id()) + " of dictionary " + o.sha256Hex());
                }
            }
            if (dicts.size() + added.size() >= Format.MAX_DICTIONARIES) {
                throw new IncompatibleFormatException("a group holds at most " + Format.MAX_DICTIONARIES
                        + " dictionaries");
            }
            check(d);
            added.put(d.sha256Hex(), d);
        }
        for (Dictionary d : added.values()) {
            writeDictionary(d);
            dictionaries.put(d.sha256Hex(), d);
            dicts.add(DictEntry.of(0, d));
        }
        // The verdict is made durable before W passes it (section 6.4.7, rule 4): a committed round's files, and under
        // the per-file switch the files that keep their newest root, are written again in place and forced.
        //
        // The manifest write below also drops every range the scan saw no root in. What the scan read may be only in
        // the page cache, so first the roots it relied on are written again as it read them and forced: the files
        // that hold a root in a range, the files with a void mark in one (a compaction may have stopped before its
        // force), and the last round's files unless the committed verdict makes them durable itself. Then no void
        // root that the cache hid can come back after a power loss (section 6.4.6, step 6).
        if (scanned != null && planted != PlantedBug.DROP_RANGE_FROM_CACHE) {
            Set<RegionFile> secure = new LinkedHashSet<>();
            for (Set<RegionFile> h : holders.values()) {
                secure.addAll(h);
            }
            for (Set<RegionFile> m : marked(scanned).values()) {
                secure.addAll(m);
            }
            if (verdict.kind() != Verdict.Kind.COMMITTED) {
                secure.addAll(verdict.found());
            }
            // A file that cannot be made durable may hide a void root: then no range is dropped.
            if (!secure(scanned, secure, Map.of(), 0).isEmpty()) {
                holders.clear();
            }
        }
        switch (verdict.kind()) {
            case COMMITTED, REFUSED -> {
                // Committed: the round's files. Refused but accepted file by file: each file at the round keeps the
                // root its own recovery chooses, made durable now.
                if (planted != PlantedBug.DECIDE_FROM_CACHE) {
                    makeDurable(verdict.found(), verdict.epoch());
                }
            }
            case ABORTED -> addRange(new ManifestBlock.Range(verdict.epoch(), reservation),
                    new LinkedHashSet<>(verdict.found()));
            default -> {
            }
        }
        if (compacting) {
            try {
                if (!compact(scanned, manifest.ranges(), 0)) {
                    compactionFailures.increment();
                }
            } catch (IOException | RuntimeException e) {
                // The ranges stay; a later open or note compacts them.
                compactionFailures.increment();
            }
        }
        // This session's tag. After a scan every root on disk has been checked, so the list starts again with this
        // session alone; otherwise it is appended (section 6.4.1).
        long tag;
        do {
            tag = config.sessionTags.getAsLong();
        } while (tag == 0);
        List<ManifestBlock.Session> next = new ArrayList<>();
        if (scanned == null) {
            next.addAll(manifest.atomic() ? manifest.sessions() : List.of());
        }
        next.add(new ManifestBlock.Session(reservation, tag));
        sessions = List.copyOf(next);
        // Reserve an epoch block with the same manifest write. It also sets GROUP_ATOMIC (upgrading a 1.0 group,
        // section 6.4.9), moves W to the old reservation, and records the ranges.
        decided = reservation;
        writeGroupManifest(new ManifestBlock(manifest.sequence(), manifest.group(), manifest.incompat(),
                manifest.roCompat(), manifest.compat(), manifest.epochReservation(), manifest.decidedEpoch(),
                manifest.ownerFormat(), specs, dicts, manifest.minor(), manifest.ranges()),
                reservation + config.epochBlock, 0);
        sessionTag = tag;
        nextEpoch = reservation;
        epochLimit = reservation + config.epochBlock;
        // Store folders. A folder made here is synced into the group folder; every store folder is synced once per
        // process, since an earlier process may have created files in it and stopped before syncing it.
        boolean made = false;
        for (StoreSpec spec : specs) {
            Path dir = folder.resolve(spec.name());
            if (!io.isDirectory(dir)) {
                made |= io.createDirectory(0, dir);
            }
        }
        io.syncDirectory(0, folder);
        for (Store s : stores.values()) {
            io.syncDirectory(0, s.folder);
        }
        if (made) {
            io.syncDirectory(0, folder);
        }
    }

    private @Nullable StoreSpec manifestStore(String name) {
        for (StoreSpec s : manifest.stores()) {
            if (s.name().equals(name)) {
                return s;
            }
        }
        return null;
    }

    private @Nullable Dictionary configDictionary(String store) {
        for (StorageConfig.StoreConfig s : config.stores) {
            if (s.spec().name().equals(store)) {
                return s.dictionary();
            }
        }
        return null;
    }

    private @Nullable Dictionary supplied(String sha) {
        for (Dictionary d : config.dictionaries) {
            if (d.sha256Hex().equals(sha)) {
                return d;
            }
        }
        return null;
    }

    /**
     * Section 7: every listed dictionary must be present and whole, or repairable from a supplied copy. Checks the
     * manifest's dictionaries, taking a missing or damaged one from the supplied copies. Returns the ones it
     * took, for a writer to write back once the manifest is durable; writes nothing itself.
     */
    private List<Dictionary> loadDictionaries() throws IOException {
        List<Dictionary> repairs = new ArrayList<>();
        Set<Long> ids = new LinkedHashSet<>();
        for (DictEntry e : manifest.dictionaries()) {
            String sha = e.sha256Hex();
            Path p = folder.resolve(DICTS).resolve(sha + ".dict");
            String problem = null;
            Dictionary d = null;
            try (Io.File f = io.open(0, p, StorageIo.OpenMode.READ)) {
                long size = f.size();
                if (size != e.length()) {
                    problem = "damaged (" + size + " bytes, not " + e.length() + ")";
                } else if (size > Dictionary.MAX_LENGTH) {
                    problem = "damaged (" + size + " bytes, over the " + Dictionary.MAX_LENGTH + "-byte limit)";
                } else {
                    ByteBuffer b = ByteBuffer.allocate((int) size);
                    f.readFully(0, b, 0);
                    try {
                        d = Dictionary.of(b.array());
                        if (!d.sha256Hex().equals(sha) || d.id() != e.id()) {
                            problem = "damaged (its SHA-256 or id does not match)";
                            d = null;
                        }
                    } catch (IllegalArgumentException x) {
                        problem = "damaged (" + x.getMessage() + ")";
                    }
                }
            } catch (NoSuchFileException x) {
                problem = "missing";
            }
            if (d == null) {
                d = supplied(sha);
                if (d == null) {
                    throw new MissingDictionaryException(sha, problem);
                }
                repairs.add(d);
            }
            if (!ids.add(Integer.toUnsignedLong(d.id()))) {
                throw new IncompatibleFormatException("two dictionaries of the group share id "
                        + Integer.toUnsignedString(d.id()));
            }
            if (zstd != null) {
                try {
                    zstd.prepare(d);
                } catch (CodecException x) {
                    // Section 7: a listed dictionary codec 2 cannot use fails only the codec 2 records against it,
                    // which the decoder refuses (DECODE_FAILED). Codecs 0 and 1, and the group, are unaffected.
                }
            }
            dictionaries.put(sha, d);
        }
        return repairs;
    }

    /**
     * Section 7: a store's new dictionary must be a standard zstd dictionary, checked with the library's own parser
     * whatever decoder the configuration has, and the configured decoder must take it too.
     */
    private void check(Dictionary d) throws IncompatibleFormatException {
        try {
            ZstdDictionary.parse(d.rawBytes());
        } catch (ZstdException e) {
            throw new IncompatibleFormatException("dictionary " + d.sha256Hex() + " is not a zstd dictionary: "
                    + e.getMessage());
        }
        if (zstd != null) {
            try {
                zstd.prepare(d);
            } catch (CodecException e) {
                throw new IncompatibleFormatException("dictionary " + d.sha256Hex() + " cannot be used by codec 2: "
                        + e.getMessage());
            }
        }
    }

    /** Writes a dictionary file, forces it and syncs its folder, before the manifest names it (section 7). */
    private void writeDictionary(Dictionary d) throws IOException {
        Path dir = folder.resolve(DICTS);
        if (!io.isDirectory(dir) && io.createDirectory(0, dir)) {
            io.syncDirectory(0, folder);
        }
        Path p = dir.resolve(d.sha256Hex() + ".dict");
        byte[] b = d.rawBytes();
        try (Io.File f = io.open(0, p, StorageIo.OpenMode.CREATE)) {
            f.writeFully(0, b, 0, b.length, 0);
            if (f.size() > b.length) {
                f.truncate(0, b.length);
            }
            f.force(0);
        }
        io.syncDirectory(0, dir);
    }

    /**
     * Writes a manifest slot and forces it. A failure (an interrupt among them) closes the channel; the next write
     * reopens it and writes the whole slot again, never only forcing again (section 9.2).
     */
    private void writeManifest(ManifestBlock m, long round) throws IOException {
        byte[] b = m.encode();
        Io.File f = manifestFile;
        if (f == null || !f.isOpen()) {
            if (f != null) {
                f.close();
            }
            f = io.open(round, manifestPath, StorageIo.OpenMode.READ_WRITE);
            manifestFile = f;
        }
        try {
            f.writeFully(round, b, 0, b.length, (long) m.slot() * Format.SLOT_BYTES);
            f.force(round);
        } catch (IOException | RuntimeException e) {
            manifestFile = null;
            f.close();
            throw e;
        }
        manifest = m;
    }

    /** The next epoch, reserving a new block in the manifest when this one is spent (section 6.2). */
    private long takeEpoch(long round) throws IOException {
        if (nextEpoch >= epochLimit) {
            writeGroupManifest(manifest, nextEpoch + config.epochBlock, round);
            epochLimit = nextEpoch + config.epochBlock;
        }
        return nextEpoch++;
    }

    /**
     * Writes the manifest that follows {@code base}: a 1.1 manifest with the reservation given, W as {@link #decided}
     * holds it, and the ranges still needed. It carries a pending range too, so that its success makes the range
     * durable; and it drops the ranges no file holds a root in any more (section 6.4.8).
     */
    private void writeGroupManifest(ManifestBlock base, long reservation, long round) throws IOException {
        List<ManifestBlock.Range> keep = new ArrayList<>();
        for (ManifestBlock.Range r : ranges) {
            Set<RegionFile> h = holders.get(r);
            if (h == null || !h.isEmpty()) {
                keep.add(r);
            }
        }
        ManifestBlock next = new ManifestBlock(base.sequence() + 1, base.group(),
                base.incompat() | Format.GROUP_ATOMIC, base.roCompat(), base.compat(), reservation, decided,
                base.ownerFormat(), base.stores(), base.dictionaries(), Format.MINOR, keep, sessions);
        writeManifest(next, round);
        List<ManifestBlock.Range> now = new ArrayList<>();
        for (ManifestBlock.Range r : ranges) {
            if (keep.contains(r)) {
                now.add(r);
            } else {
                holders.remove(r);
            }
        }
        ranges = List.copyOf(now);
        abortPending = false;
        noteFailure = null;
    }

    // ---------------------------------------------------------------- public API

    /** The group UUID. */
    public UUID uuid() {
        return manifest.group();
    }

    /** The owner format name the manifest holds (the library only stores and reports it). */
    public String ownerFormat() {
        return manifest.ownerFormat();
    }

    public Path folder() {
        return folder;
    }

    /**
     * A store of this group.
     *
     * @throws IllegalArgumentException when the group has no store of that name
     */
    public Store store(String name) {
        Store s = stores.get(name);
        if (s == null) {
            throw new IllegalArgumentException("the group has no store " + name + "; it has " + stores.keySet());
        }
        return s;
    }

    public Collection<Store> stores() {
        return List.copyOf(stores.values());
    }

    /**
     * The region files this process takes no more commits for: failed three times in a row, or refused by recovery
     * (section 9.2). A round that names one is refused before anything is written, so the caller leaves them, and what
     * depends on them, out of its rounds, or revives them ({@link #reviveFiles}). A failure for lack of space that the
     * library recognises does not count towards the three. Call it between rounds, on the thread that commits.
     */
    public Set<Path> deadFiles() {
        Set<Path> out = new LinkedHashSet<>();
        for (Store s : stores.values()) {
            for (RegionFile f : s.openFiles()) {
                if (f.refusedForWriting()) {
                    out.add(f.path);
                }
            }
        }
        return out;
    }

    /**
     * Takes back dead files: each of {@code files} that failed three commits in a row (section 9.2, step 4) takes
     * commits again, on probation: its next commit recovers it in full first, and one more failure that counts before
     * a commit succeeds makes it dead again. A file that recovery refused (it is corrupt), a file that is not dead,
     * and a path the group does not know are left as they are. Nothing is written or forced.
     *
     * <p>Revive a file once the cause of its failures is gone, for example when the space it lacked is free again:
     * a failure for lack of space that the library recognises never counts (section 9.2), but one it cannot tell
     * apart does. Like {@link #round()}, this waits for the commit permit, so it never changes a file during a round;
     * never call it on a thread that holds an open round. Call it between rounds, on the thread that commits.
     *
     * @return the files revived
     */
    public Set<Path> reviveFiles(Collection<Path> files) throws InterruptedException {
        checkWritable();
        Set<Path> wanted = Set.copyOf(files);
        permit.acquire();
        try {
            if (closed) {
                throw new IllegalStateException("the group is closed");
            }
            Set<Path> out = new LinkedHashSet<>();
            for (Store s : stores.values()) {
                for (RegionFile f : s.openFiles()) {
                    if (wanted.contains(f.path) && f.revive()) {
                        out.add(f.path);
                    }
                }
            }
            revivedFiles.add(out.size());
            return out;
        } finally {
            permit.release();
        }
    }

    /**
     * Whether an aborted round's note is not yet durable: the next round writes it first (section 6.4.4). Exact on the
     * thread that commits, between rounds; another thread may see it a little late.
     */
    public boolean abortPending() {
        return abortPending;
    }

    /** Begins a round, waiting for the commit permit. */
    public Round round() throws InterruptedException {
        checkWritable();
        permit.acquire();
        return begin();
    }

    /** Begins a round if the commit permit is free; otherwise returns null at once. */
    public @Nullable Round tryRound() {
        checkWritable();
        return permit.tryAcquire() ? begin() : null;
    }

    private Round begin() {
        if (closed) {
            permit.release();
            throw new IllegalStateException("the group is closed");
        }
        return new Round(this, rounds.incrementAndGet());
    }

    private void checkWritable() {
        if (readOnly) {
            throw new IllegalStateException("the group is open read-only");
        }
        if (closed) {
            throw new IllegalStateException("the group is closed");
        }
    }

    void checkOpen() throws StorageException {
        if (closed) {
            throw new StorageException("the group in " + folder + " is closed");
        }
    }

    void release(Round round) {
        permit.release();
    }

    /**
     * What the group has seen since it opened. Reads that found a corrupt record, and files refused by recovery. Of
     * the values its writers tried as codec 2 ({@link StorageConfig.WriteCodec#ZSTD}): those written as codec 2;
     * those that fell back to codec 1 or 0 because the encoder threw or the frame failed the decode check, which should
     * stay 0; those whose frame was not smaller than the value; and those whose frame of 33 to 48 bytes gave way to
     * codec 1 because that takes one unit fewer. For the first fallback, {@code firstZstdFallback} says why, with the
     * value's length and its dictionary's SHA-256 (null while there has been none).
     *
     * <p>{@code reads} counts every {@link Store#read} (the library has no separate existence check: a caller asks
     * whether a key exists by reading it; a call counts once it has passed the open and key checks, even when it then
     * throws), {@code readMisses} those that found no value, and {@code readFailures} those that threw (an I/O error,
     * an interrupt or a library failure); the rest found a value or a corrupt record. {@code committedCodec0}, {@code committedCodec1} and {@code committedCodec2} count the
     * records of committed files by the codec they were stored with (deletions are not records), so their sum is every
     * record committed whatever the codec; {@code zstdFrames} and the other zstd counts are what the writers tried.
     * A record whose file failed in its round is not counted.
     *
     * <p>Of format 1.1 (section 6.4): {@code abortedRounds}, the rounds aborted before their commit point;
     * {@code pendingAborts}, the aborts whose note could not be written at once; {@code scans} and {@code scanMillis},
     * the scans of every root slot (after an unclean stop, or to compact the ranges) and the time they took to list
     * the folders and read and check the slots (after an unclean stop, to compact the ranges, or to check every
     * root's session tag when the manifest's list of sessions is full); {@code refusedRollbacks}, the unclean opens
     * that could not prove a rollback safe, whether {@code recoverPerFile} then accepted them or not; and
     * {@code foreignRefusals}, the times rule 6 refused: an open that met a foreign root, or the first foreign root
     * recovery met in a file (after which the group refuses writing); {@code closeFailures}, the clean-close manifest
     * writes that failed (the group stays unclean, and the next open scans it; read the counters after
     * {@link #close}); and {@code compactionFailures}, the compactions (section 6.4.8) that failed or could not make
     * every file durable, so that ranges stay listed until a later compaction.
     *
     * <p>Of a full disk (section 9.2): {@code outOfSpaceFailures}, the failures recognised as lack of space, which fail
     * their round but do not count towards the three that make a file dead: a region file's write, force, creation or
     * folder sync, or a manifest write that a round needed (a new epoch block, or a pending abort's note), once for
     * each round they fail; and {@code revivedFiles}, the dead files {@link #reviveFiles} took back.
     */
    public record Counters(long corruptReads, long refusedFiles, long zstdFrames, long zstdFallbacks,
            long zstdNotSmaller, long zstdSmallFramesToCodec1, @Nullable String firstZstdFallback, long reads,
            long readMisses, long readFailures, long committedCodec0, long committedCodec1, long committedCodec2,
            long abortedRounds, long pendingAborts, long scans, long scanMillis, long refusedRollbacks,
            long foreignRefusals, long closeFailures, long compactionFailures, long outOfSpaceFailures,
            long revivedFiles) {
        /** Every record committed since the group opened, whatever its codec. */
        public long committedRecords() {
            return committedCodec0 + committedCodec1 + committedCodec2;
        }
    }

    /**
     * The group's counters now. The snapshot is not atomic: each counter is summed in turn while other threads go on.
     * A read counts in {@code reads} before it counts in {@code readMisses} or {@code readFailures}, and this method
     * sums those two first, so a snapshot never shows more misses or failures than reads. The three committed counts
     * are bumped one after another as a file publishes, so a snapshot taken during a commit can hold part of it.
     */
    public Counters counters() {
        Codecs.ZstdStats z = zstdStats;
        long misses = readMisses.sum();
        long failures = readFailures.sum();
        long readCount = reads.sum();
        return new Counters(corruptReads.get(), refusedFiles.get(), z.frames.sum(), z.fallbacks.sum(),
                z.notSmaller.sum(), z.smallFramesToCodec1.sum(), z.firstFallback.get(), readCount, misses, failures,
                committedCodec0.sum(), committedCodec1.sum(), committedCodec2.sum(), abortedRounds.sum(),
                pendingAborts.sum(), scans.sum(), scanNanos.sum() / 1_000_000, refusedRollbacks.sum(),
                foreignRefusals.sum(), closeFailures.sum(), compactionFailures.sum(), outOfSpaceFailures.sum(),
                revivedFiles.sum());
    }

    void countRead() {
        reads.increment();
    }

    void countReadMiss() {
        readMisses.increment();
    }

    void countReadFailure() {
        readFailures.increment();
    }

    private void countCommitted(long[] storedByCodec) {
        committedCodec0.add(storedByCodec[Codecs.STORED]);
        committedCodec1.add(storedByCodec[Codecs.DEFLATE]);
        committedCodec2.add(storedByCodec[Codecs.ZSTD]);
    }

    void countCorrupt() {
        corruptReads.incrementAndGet();
    }

    void countRefused() {
        refusedFiles.incrementAndGet();
    }

    @Nullable Dictionary dictionary(DictEntry e) {
        Dictionary d = dictionaries.get(e.sha256Hex());
        return d != null && d.length() == e.length() && d.id() == e.id() ? d : null;
    }

    /**
     * Waits for an open round, writes the clean-close manifest (W = R, section 6.4.5), then closes every channel and
     * releases the process lock. A failed manifest write leaves the group unclean, and the next open scans it.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        permit.acquireUninterruptibly();
        try {
            if (closed) {
                return;
            }
            closed = true;
            if (!readOnly && foreign == null) {
                long next = nextEpoch;
                Parallel.Task write = () -> uninterrupted(() -> {
                    long w = decided;
                    decided = next;
                    try {
                        writeGroupManifest(manifest, next, 0);
                    } catch (IOException | RuntimeException e) {
                        decided = w;
                        throw e;
                    }
                });
                // A force executor already shut down refuses the task: the write then runs here, so that a server
                // that stops its executors first still closes cleanly. A write that fails leaves the group unclean,
                // and counts in closeFailures: the next open scans.
                Throwable t = Parallel.run(forceExecutor, List.of(write)).get(0);
                if (t instanceof ExecutorRefusedException) {
                    try {
                        write.run();
                        t = null;
                    } catch (Exception e) {
                        t = e;
                    }
                }
                if (t != null) {
                    closeFailures.increment();
                }
            }
            for (Store s : stores.values()) {
                for (RegionFile f : s.openFiles()) {
                    f.shut();
                }
            }
            closeAll(manifestFile);
            manifestFile = null;
            held.release();
        } finally {
            permit.release();
        }
    }

    // ---------------------------------------------------------------- the round

    private record FileWork(RegionFile file, List<Round.Pending> pending, List<RegionFile.Change> changes) {
    }

    /** What a round has done so far, for the {@link Error} path. */
    private static final class Attempt {
        long epoch;
        /** A file's preparation started: a data root of this epoch may exist. */
        boolean wrote;
        /** The last force returned: the commit point (section 6.4.3). */
        boolean committed;
        /** The abort has been handled (counted, its note written or left pending). */
        boolean aborted;
        final Set<RegionFile> holders = new LinkedHashSet<>();
    }

    /**
     * Sections 6.3 and 6.4.3: checks, encode, ready, prepare, force in parallel, and at the commit point publish every
     * file. A failure before the commit point aborts the round (section 6.4.4). A thread that is already interrupted
     * fails the round at once, touching no file (section 9.3). An {@link Error} out of any phase fails every file of
     * the round that was not yet published, so none keeps a writer state that disagrees with its disk, aborts the
     * round if it came before the commit point, and is rethrown.
     */
    RoundResult commit(Round round) {
        long id = round.id;
        List<FileWork> work = new ArrayList<>();
        for (Map.Entry<RegionFile, LinkedHashMap<Integer, Round.Pending>> e : round.changes.entrySet()) {
            work.add(new FileWork(e.getKey(), new ArrayList<>(e.getValue().values()), new ArrayList<>()));
        }
        if (Thread.currentThread().isInterrupted()) {
            StorageInterruptedException e = new StorageInterruptedException("the committing thread is interrupted; "
                    + "no file of round " + id + " was written", new InterruptedException("interrupt status set"));
            return failAll(work, e, Map.of(), List.of());
        }
        if (work.isEmpty()) {
            return new RoundResult(List.of(), List.of());
        }
        String shutDown = shutDown(executor) ? "compression executor" : shutDown(forceExecutor) ? "force executor"
                : null;
        if (shutDown != null) {
            return failAll(work, new ExecutorRefusedException("the group's " + shutDown + " is shut down; no file of "
                    + "round " + id + " was written", null), Map.of(), List.of());
        }
        RoundResult refused = refuseEarly(id, work);
        if (refused != null) {
            return refused;
        }
        Set<RegionFile> published = new java.util.HashSet<>();
        Attempt at = new Attempt();
        try {
            return commit(id, work, published, at);
        } catch (Error e) {
            if (at.wrote && !at.aborted && (!at.committed || planted == PlantedBug.ABORT_AFTER_COMMIT_POINT)) {
                at.aborted = true;
                abortedRounds.increment();
                try {
                    abortNote(id, at.epoch, at.holders);
                } catch (Throwable again) {
                    // The range is in force in memory; the note stays pending.
                }
            }
            for (FileWork w : work) {
                if (!published.contains(w.file())) {
                    w.file().failed(e, false);
                }
            }
            throw e;
        }
    }

    /**
     * Whether an executor is an {@link java.util.concurrent.ExecutorService} that is shut down. It would refuse the
     * round's tasks, or (with a discarding policy) accept and drop them; either way the round is refused before it
     * writes anything. A shutdown during a round is not detected (see {@link StorageConfig.Builder#forceExecutor}).
     */
    private static boolean shutDown(Executor e) {
        return e instanceof java.util.concurrent.ExecutorService s && s.isShutdown();
    }

    /** One result per file of the round: its own cause when it has one, otherwise {@code cause}. */
    private static RoundResult failAll(List<FileWork> work, Throwable cause, Map<RegionFile, Throwable> own,
            List<RoundResult.Rejected> rejected) {
        List<RoundResult.FileResult> results = new ArrayList<>();
        for (FileWork w : work) {
            results.add(new RoundResult.FileResult(w.file().store.name(), w.file().path, w.pending().size(),
                    own.getOrDefault(w.file(), cause)));
        }
        return new RoundResult(results, rejected);
    }

    /**
     * Section 6.4.3, step 1: a round that cannot commit is refused before anything is written and before an epoch is
     * taken. A pending abort's note is written first; the round goes ahead once it is durable.
     */
    private @Nullable RoundResult refuseEarly(long id, List<FileWork> work) {
        ForeignEpochException fx = foreign;
        if (fx != null) {
            return failAll(work, new RoundRefusedException("the group refuses writing", fx), Map.of(), List.of());
        }
        if (abortPending && planted != PlantedBug.ROUND_AFTER_PENDING_ABORT && !writeNote(id)) {
            return failAll(work, new RoundRefusedException("the note of an aborted round is not yet durable; the "
                    + "round wrote nothing", noteFailure), Map.of(), List.of());
        }
        Map<RegionFile, Throwable> own = new LinkedHashMap<>();
        for (FileWork w : work) {
            RegionFile f = w.file();
            if (f.refusedForWriting()) {
                Throwable last = f.lastFailure();
                own.put(f, f.dead() ? new FileFailedException(f.path, last != null ? last : new IOException("failed"))
                        : new CorruptFileException(f.path, "refused by recovery"));
            }
        }
        if (!own.isEmpty()) {
            return failAll(work, new RoundRefusedException("the round names " + own.size() + " file(s) that take no "
                    + "commits in this process (deadFiles()): " + own.keySet(), null), own, List.of());
        }
        if (work.size() > Format.MAX_ROUND_FILES) {
            return failAll(work, new RoundRefusedException("a round writes at most " + Format.MAX_ROUND_FILES
                    + " files; this one names " + work.size(), null), Map.of(), List.of());
        }
        return null;
    }

    private RoundResult commit(long id, List<FileWork> work, Set<RegionFile> published, Attempt at) {
        Map<RegionFile, Throwable> failed = new LinkedHashMap<>();
        // 1. Encode, one task per file. A refused value or a failed encoding refuses the round: nothing is written.
        List<Parallel.Task> encode = new ArrayList<>();
        List<List<RoundResult.Rejected>> rejectedPerFile = new ArrayList<>();
        for (FileWork w : work) {
            List<RoundResult.Rejected> mine = new ArrayList<>();
            rejectedPerFile.add(mine);
            encode.add(() -> encodeAll(w, mine));
        }
        List<@Nullable Throwable> encoded = Parallel.run(executor, encode);
        List<RoundResult.Rejected> rejected = new ArrayList<>();
        Map<RegionFile, Throwable> encodeFailures = new LinkedHashMap<>();
        for (int i = 0; i < work.size(); i++) {
            Throwable t = encoded.get(i);
            if (t != null) {
                encodeFailures.put(work.get(i).file(), t);
            }
            rejected.addAll(rejectedPerFile.get(i));
        }
        if (!encodeFailures.isEmpty() || !rejected.isEmpty()) {
            String why = !rejected.isEmpty() ? rejected.size() + " value(s) were refused by the size limits"
                    : "encoding failed for " + encodeFailures.keySet();
            return failAll(work, new RoundRefusedException("round " + id + " wrote nothing: " + why,
                    encodeFailures.isEmpty() ? null : encodeFailures.values().iterator().next()), encodeFailures,
                    rejected);
        }
        long epoch;
        try {
            epoch = takeEpoch(id);
        } catch (IOException e) {
            return failAll(work, noSpace(manifestPath, e), Map.of(), List.of());
        }
        at.epoch = epoch;
        int roundFiles = work.size();
        int digest = digest(work);
        // 2. Make every writer ready: recover and force known files in parallel, then create the new ones.
        boolean[] needsCreate = new boolean[work.size()];
        List<Parallel.Task> ready = new ArrayList<>();
        for (int i = 0; i < work.size(); i++) {
            int k = i;
            RegionFile f = work.get(i).file();
            f.lastUsedRound = id;
            used(f);
            ready.add(() -> needsCreate[k] = !f.prepareWriter(id));
        }
        List<@Nullable Throwable> readied = Parallel.run(forceExecutor, ready);
        for (int i = 0; i < work.size(); i++) {
            if (readied.get(i) != null) {
                fail(work.get(i).file(), readied.get(i), failed);
            }
        }
        // A file set up but not forced and synced keeps its creation pending, and is set up again next time.
        List<RegionFile> creating = new ArrayList<>();
        for (int i = 0; i < work.size() && failed.isEmpty(); i++) {
            RegionFile f = work.get(i).file();
            if (needsCreate[i]) {
                try {
                    f.create(id, epoch);
                    creating.add(f);
                } catch (IOException | RuntimeException e) {
                    fail(f, e, failed);
                }
            }
        }
        if (!creating.isEmpty() && failed.isEmpty()) {
            List<Parallel.Task> forces = new ArrayList<>();
            for (RegionFile f : creating) {
                forces.add(() -> f.forceWriter(id));
            }
            List<@Nullable Throwable> forced = Parallel.run(forceExecutor, forces);
            Map<Path, List<RegionFile>> byFolder = new LinkedHashMap<>();
            for (int i = 0; i < creating.size(); i++) {
                RegionFile f = creating.get(i);
                if (forced.get(i) != null) {
                    fail(f, forced.get(i), failed);
                } else {
                    byFolder.computeIfAbsent(f.store.folder, k -> new ArrayList<>()).add(f);
                }
            }
            for (Map.Entry<Path, List<RegionFile>> e : byFolder.entrySet()) {
                try {
                    io.syncDirectory(id, e.getKey());
                    for (RegionFile f : e.getValue()) {
                        f.created();
                    }
                } catch (IOException | RuntimeException x) {
                    for (RegionFile f : e.getValue()) {
                        fail(f, x, failed);
                    }
                }
            }
        }
        ForeignEpochException fx = foreign;
        if (fx != null && failed.isEmpty()) {
            // Rule 6, met by a recovery just now: nothing of this round is written yet.
            return failAll(work, new RoundRefusedException("the group refuses writing", fx), Map.of(), List.of());
        }
        if (!failed.isEmpty()) {
            return abort(id, at, work, failed);
        }
        // 3. Prepare: write records, pages and roots, each root with the round's file count and digest.
        List<RegionFile.Prepared> prepared = new ArrayList<>();
        at.wrote = true;
        for (FileWork w : work) {
            RegionFile f = w.file();
            at.holders.add(f);
            try {
                prepared.add(f.prepare(id, epoch, w.changes(), roundFiles, digest));
            } catch (IOException | RuntimeException e) {
                fail(f, e, failed);
                break;
            }
            StorageConfig.PrepareHook hook = config.prepareHook;
            if (hook != null) {
                hook.prepared(prepared.size(), work.size());
            }
        }
        if (!failed.isEmpty()) {
            return abort(id, at, work, failed);
        }
        // 4. Force in parallel.
        List<Parallel.Task> forces = new ArrayList<>();
        for (RegionFile.Prepared p : prepared) {
            forces.add(() -> p.file().forceWriter(id));
        }
        List<@Nullable Throwable> forced = Parallel.run(forceExecutor, forces);
        if (planted == PlantedBug.RELEASE_BEFORE_DECIDE) {
            for (int i = 0; i < prepared.size(); i++) {
                if (forced.get(i) == null) {
                    prepared.get(i).file().release(prepared.get(i), id);
                }
            }
        }
        for (int i = 0; i < prepared.size(); i++) {
            if (forced.get(i) != null) {
                fail(prepared.get(i).file(), forced.get(i), failed);
            }
        }
        if (!failed.isEmpty() && planted != PlantedBug.PUBLISH_PER_FILE) {
            return abort(id, at, work, failed);
        }
        // 5. The commit point: every force returned (section 6.4.3). Publish every file; from here on, nothing aborts.
        at.committed = failed.isEmpty();
        for (RegionFile.Prepared p : prepared) {
            if (failed.containsKey(p.file())) {
                continue;
            }
            p.file().durable(p, id);
            published.add(p.file());
            // Counted as each file publishes, so that a later throw in the round (trim) cannot lose the count.
            countCommitted(p.storedByCodec);
            Runnable hook = config.publishHook;
            if (hook != null) {
                hook.run();
            }
        }
        trim(id);
        List<RoundResult.FileResult> results = new ArrayList<>();
        for (FileWork w : work) {
            results.add(new RoundResult.FileResult(w.file().store.name(), w.file().path, w.changes().size(),
                    failed.get(w.file())));
        }
        return new RoundResult(results, List.of());
    }

    /**
     * Section 6.4.4: the round failed before its commit point. Nothing is published; every prepared file recovers
     * before its next commit; and if a data root of the round may exist, the range note is written on the force
     * executor, or left pending.
     */
    private RoundResult abort(long id, Attempt at, List<FileWork> work, Map<RegionFile, Throwable> failed) {
        at.aborted = true;
        abortedRounds.increment();
        Map.Entry<RegionFile, Throwable> first = failed.entrySet().iterator().next();
        // When files failed for different reasons, the others name a lack of space if there was one: it is the
        // failure the caller can wait out (section 9.2). Each failed file's own result says why it failed.
        for (Map.Entry<RegionFile, Throwable> e : failed.entrySet()) {
            if (e.getValue() instanceof OutOfSpaceException) {
                first = e;
                break;
            }
        }
        RoundAbortedException others = new RoundAbortedException("round " + id + " (epoch "
                + Long.toUnsignedString(at.epoch) + ") was aborted: " + first.getKey().path + " failed",
                first.getValue());
        for (RegionFile f : at.holders) {
            if (!failed.containsKey(f)) {
                f.failed(others, false);
            }
        }
        if (at.wrote) {
            abortNote(id, at.epoch, at.holders);
        }
        return failAll(work, others, failed, List.of());
    }

    /** Puts the round's range in force and writes its note; a note that fails leaves the group abort pending. */
    private void abortNote(long id, long epoch, Set<RegionFile> holders) {
        if (planted == PlantedBug.ZERO_INSTEAD_OF_RANGE) {
            // Zeroes the first sector of each file's new root, once, in place of the range.
            for (RegionFile f : holders) {
                RootBlock d = f.knownDurable();
                byte[][] content = new byte[2][];
                if (d != null) {
                    content[(int) ((d.sequence + 1) & 1)] = new byte[Format.SECTOR];
                    try {
                        f.rewriteSlots(content, id);
                    } catch (IOException | RuntimeException e) {
                        // the planted bug keeps no state to retry
                    }
                }
            }
            return;
        }
        addRange(new ManifestBlock.Range(epoch, epoch + 1), new LinkedHashSet<>(holders));
        abortPending = true;
        if (!writeNote(id)) {
            pendingAborts.increment();
        }
    }

    /**
     * Writes the manifest with the ranges in force, on the force executor and with the caller's interrupt status
     * cleared for the write (section 9.3). Compacts the ranges first when there are more than a manifest holds.
     */
    private boolean writeNote(long id) {
        if (ranges.size() > config.maxRanges) {
            // The scan and the void marks run on the force executor themselves.
            try {
                Scan sc = scan();
                ForeignEpochException fx = foreignIn(sc, epochLimit);
                if (fx != null) {
                    refuseForeign(fx);
                    throw fx;
                }
                try {
                    if (!compact(sc, manifest.ranges(), id)) {
                        compactionFailures.increment();
                    }
                } catch (IOException | RuntimeException e) {
                    compactionFailures.increment();
                    throw e;
                }
            } catch (IOException | RuntimeException e) {
                // A void mark that the full disk refused is as much a lack of space as the note's own write.
                noteFailure = noSpace(manifestPath, e);
                return false;
            }
        }
        List<@Nullable Throwable> r = Parallel.run(forceExecutor, List.of(() -> uninterrupted(
                () -> writeGroupManifest(manifest, epochLimit, id))));
        Throwable t = r.get(0);
        if (t == null) {
            return true;
        }
        noteFailure = noSpace(manifestPath, t);
        return false;
    }

    private interface IoTask {
        void run() throws IOException;
    }

    /** Runs {@code task} with this thread's interrupt status cleared, so that it cannot close a channel; sets it back. */
    private static void uninterrupted(IoTask task) throws IOException {
        boolean was = Thread.interrupted();
        try {
            task.run();
        } finally {
            if (was) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** The round digest (section 6.4.2) of the files of {@code work}. */
    private static int digest(List<FileWork> work) {
        List<RegionFile> files = new ArrayList<>(work.size());
        for (FileWork w : work) {
            files.add(w.file());
        }
        return digestOf(files);
    }

    static int digestOf(List<RegionFile> files) {
        RegionFile[] sorted = files.toArray(new RegionFile[0]);
        Arrays.sort(sorted, (a, b) -> {
            int c = Integer.compare(a.store.index, b.store.index);
            if (c == 0) {
                c = Integer.compare(a.rx, b.rx);
            }
            if (c == 0) {
                c = Integer.compare(a.ry, b.ry);
            }
            return c != 0 ? c : Integer.compare(a.rz, b.rz);
        });
        byte[] b = new byte[13 * sorted.length];
        int at = 0;
        for (RegionFile f : sorted) {
            Le.u8(b, at, f.store.index);
            Le.i32(b, at + 1, f.rx);
            Le.i32(b, at + 5, f.ry);
            Le.i32(b, at + 9, f.rz);
            at += 13;
        }
        java.util.zip.CRC32C c = new java.util.zip.CRC32C();
        c.update(b, 0, b.length);
        return (int) c.getValue();
    }

    private void fail(RegionFile f, Throwable cause, Map<RegionFile, Throwable> failed) {
        if (cause instanceof Error e) {
            throw e;
        }
        Throwable reported = cause;
        if (!(cause instanceof FileFailedException)) {
            // A refused task is not a failure of the disk, and a full disk not one of this file: either fails the
            // file for this round only (section 9.2).
            boolean counted = !(cause instanceof ExecutorRefusedException);
            if (counted) {
                reported = noSpace(f.path, cause);
                counted = !(reported instanceof OutOfSpaceException) || planted == PlantedBug.NO_SPACE_COUNTS;
            }
            f.failed(reported, counted);
        }
        failed.put(f, reported);
    }

    /** {@code cause} as an {@link OutOfSpaceException} when it is a failure for lack of space, counted; else itself. */
    private Throwable noSpace(Path file, Throwable cause) {
        // Only an operation that needs space can lack it: a failed read is a failure of the medium, and counts.
        if (!(cause instanceof OutOfSpaceException) && !io.neededSpace(cause)) {
            return cause;
        }
        OutOfSpaceException o = OutOfSpace.classify(file, cause, this::usableSpace);
        if (o == null) {
            return cause;
        }
        outOfSpaceFailures.increment();
        return o;
    }

    /**
     * The usable space near {@code file}, probed at most once a second for a folder: a round on a failing disk can
     * fail hundreds of files at once, and the probe reads the mount table.
     */
    private long usableSpace(Path file) {
        Path folder = file.toAbsolutePath().getParent();
        long now = System.nanoTime();
        long[] p = folder == null ? null : probes.get(folder);
        if (p != null && now - p[1] < 1_000_000_000L) {
            return p[0];
        }
        long usable = OutOfSpace.usableSpace(io.seam, file);
        if (folder != null) {
            probes.put(folder, new long[] {usable, now});
        }
        return usable;
    }

    private void encodeAll(FileWork w, List<RoundResult.Rejected> rejected) {
        Codecs.Encoder enc = encoders.get();
        Store store = w.file().store;
        Dictionary dict = store.dictionary();
        int maxStored = store.spec().maxRecordBytes() - Format.RECORD_HEADER;
        for (Round.Pending p : w.pending()) {
            int slot = store.slot(p.key());
            byte[] v = p.value();
            if (v == null) {
                w.changes().add(new RegionFile.Change(slot, null, null));
                continue;
            }
            Codecs.Encoded e = enc.encode(v, dict);
            if (e.payloadLength() > maxStored) {
                rejected.add(new RoundResult.Rejected(store.name(), p.key(), new RecordTooLargeException(
                        "the record of " + p.key() + " would hold " + e.payloadLength() + " stored bytes, over the "
                                + "store's maximum of " + store.spec().maxRecordBytes() + " record bytes")));
                continue;
            }
            w.changes().add(new RegionFile.Change(slot, e, v));
        }
    }

    // ---------------------------------------------------------------- deciding after an unclean stop (section 6.4.6)

    /**
     * Every region file of the manifest's stores, with both root slots as the scan read them: the valid roots, and the
     * epoch of each void mark (section 6.4.8), or 0.
     */
    private record Scan(List<RegionFile> files, List<@Nullable RootBlock[]> roots, List<long[]> marks) {
    }

    /** The decision about the last round before an unclean stop. */
    record Verdict(Kind kind, long epoch, List<RegionFile> found, List<RegionFile> verified,
            Map<Path, String> problems, @Nullable ForeignEpochException foreign) {
        enum Kind {
            /** No round is undecided. */
            NONE,
            COMMITTED,
            ABORTED,
            /** Not provably safe to roll back, or the files disagree, or a root is from the future. */
            REFUSED
        }

        static final Verdict NONE = new Verdict(Kind.NONE, 0, List.of(), List.of(), Map.of(), null);
    }

    /**
     * Step 1: lists every store folder of the manifest and reads both root slots of every region file whole, on the
     * force executor with at most {@link #SCAN_IN_FLIGHT} files in flight. A folder that does not exist is empty; any
     * other failure to list or read refuses the open.
     */
    private Scan scan() throws IOException {
        long t0 = System.nanoTime();
        List<RegionFile> files = new ArrayList<>();
        for (StoreSpec spec : manifest.stores()) {
            Store s = stores.get(spec.name());
            if (s == null) {
                continue;
            }
            List<String> names;
            try {
                names = io.list(s.folder);
            } catch (NoSuchFileException e) {
                continue;
            }
            for (String n : names) {
                int[] c = s.parseName(n);
                if (c != null) {
                    files.add(s.region(c[0], c[1], c[2]));
                }
            }
        }
        List<@Nullable RootBlock[]> roots = new ArrayList<>(files.size());
        List<long[]> marks = new ArrayList<>(files.size());
        for (int i = 0; i < files.size(); i++) {
            roots.add(null);
            marks.add(new long[2]);
        }
        int lanes = Math.min(SCAN_IN_FLIGHT, files.size());
        List<Parallel.Task> tasks = new ArrayList<>(lanes);
        for (int lane = 0; lane < lanes; lane++) {
            int first = lane;
            tasks.add(() -> {
                for (int i = first; i < files.size(); i += lanes) {
                    roots.set(i, readRoots(files.get(i), marks.get(i)));
                }
            });
        }
        // Each lane writes only its own indexes; the join publishes them.
        for (Throwable t : Parallel.run(forceExecutor, tasks)) {
            if (t instanceof IOException e) {
                throw e;
            }
            if (t != null) {
                throw new StorageException("the scan of " + folder + " failed", t);
            }
        }
        scans.increment();
        scanNanos.add(System.nanoTime() - t0);
        return new Scan(files, roots, marks);
    }

    /**
     * Both root slots of one file, each null unless valid by section 5.2, step 1 (with no range applied); sets
     * {@code marks[slot]} to the epoch of a void mark in the slot.
     */
    private @Nullable RootBlock[] readRoots(RegionFile f, long[] marks) throws IOException {
        @Nullable RootBlock[] out = new RootBlock[2];
        byte[] b;
        int n;
        try (Io.File ch = io.open(0, f.path, StorageIo.OpenMode.READ)) {
            ByteBuffer buf = ByteBuffer.allocate(2 * Format.SLOT_BYTES);
            n = ch.readFully(0, buf, 0);
            b = buf.array();
        } catch (NoSuchFileException e) {
            return out;
        }
        for (int s = 0; s < 2; s++) {
            int from = s * Format.SLOT_BYTES;
            int avail = Math.max(0, Math.min(Format.SLOT_BYTES, n - from));
            byte[] slot = Arrays.copyOfRange(b, from, from + Format.SLOT_BYTES);
            marks[s] = RootBlock.voidMarkEpoch(slot, avail);
            try {
                RootBlock r = RootBlock.decode(slot, avail);
                RegionFile.check(this, f.store.spec(), f.path, f.rx, f.ry, f.rz, r, s);
                out[s] = r;
            } catch (FormatException e) {
                // not a valid slot
            }
        }
        return out;
    }

    /** The newest root of a file that is a data root at {@code epoch} (or, under a planted bug, any root), or null. */
    private @Nullable RootBlock rootAt(@Nullable RootBlock[] r, long epoch) {
        RootBlock best = null;
        for (RootBlock x : r) {
            if (x != null && x.epoch == epoch && (x.dataRoot() || planted == PlantedBug.COUNT_CREATION_ROOT)
                    && (best == null || x.sequence > best.sequence)) {
                best = x;
            }
        }
        return best;
    }

    /**
     * Steps 2-5 of section 6.4.6 on what the scan read: finds the last round in [w, r), counts and verifies its files,
     * and checks rule 5 before an aborted verdict and rule 6 throughout. Writes nothing. Also learns, for every range,
     * which files still hold a void root in it.
     */
    private Verdict decide(Scan sc, long w, long r, boolean readOnlyOpen) throws IOException {
        for (ManifestBlock.Range range : ranges) {
            holders.put(range, new LinkedHashSet<>());
        }
        boolean any = false;
        long last = 0;
        for (int i = 0; i < sc.files().size(); i++) {
            for (RootBlock x : sc.roots().get(i)) {
                if (x == null) {
                    continue;
                }
                ForeignEpochException fx = foreignRoot(sc.files().get(i).path, x, r);
                if (fx != null) {
                    return new Verdict(Verdict.Kind.REFUSED, x.epoch, List.of(), List.of(),
                            Map.of(sc.files().get(i).path, "a root this manifest never issued"), fx);
                }
                ManifestBlock.Range in = rangeOf(x.epoch);
                if (x.dataRoot() && in != null) {
                    holders.computeIfAbsent(in, k -> new LinkedHashSet<>()).add(sc.files().get(i));
                    continue;
                }
                if ((x.dataRoot() || planted == PlantedBug.COUNT_CREATION_ROOT) && in == null
                        && Long.compareUnsigned(x.epoch, w) >= 0 && (!any || Long.compareUnsigned(x.epoch, last) > 0)) {
                    any = true;
                    last = x.epoch;
                }
            }
        }
        if (!any) {
            return Verdict.NONE;
        }
        // Step 3: the files at the last round must agree on its count and digest.
        List<RegionFile> found = new ArrayList<>();
        List<RootBlock> foundRoots = new ArrayList<>();
        int n = -1;
        int digest = 0;
        Map<Path, String> problems = new LinkedHashMap<>();
        for (int i = 0; i < sc.files().size(); i++) {
            RootBlock x = rootAt(sc.roots().get(i), last);
            if (x == null) {
                continue;
            }
            found.add(sc.files().get(i));
            foundRoots.add(x);
            if (!x.dataRoot()) {
                continue;
            }
            if (n < 0) {
                n = x.roundFiles;
                digest = x.roundDigest;
            } else if (x.roundFiles != n || x.roundDigest != digest && planted != PlantedBug.COUNT_WITHOUT_DIGEST) {
                problems.put(sc.files().get(i).path, "its root of epoch " + Long.toUnsignedString(last) + " names a"
                        + " round of " + x.roundFiles + " files with digest " + Integer.toHexString(x.roundDigest)
                        + ", other files a round of " + n + " with digest " + Integer.toHexString(digest)
                        + ": the files come from different moments");
            }
        }
        if (!problems.isEmpty()) {
            return new Verdict(Verdict.Kind.REFUSED, last, found, List.of(), problems, null);
        }
        if (found.size() > n) {
            for (RegionFile f : found) {
                problems.put(f.path, found.size() + " files carry round " + Long.toUnsignedString(last) + ", which"
                        + " wrote " + n);
            }
            return new Verdict(Verdict.Kind.REFUSED, last, found, List.of(), problems, null);
        }
        // Verify each, in parallel: recovery must choose exactly this root.
        boolean[] ok = new boolean[found.size()];
        List<Parallel.Task> verify = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            int k = i;
            verify.add(() -> {
                RootBlock c = found.get(k).chosenRoot();
                ok[k] = c != null && c.sequence == foundRoots.get(k).sequence && c.epoch == foundRoots.get(k).epoch;
            });
        }
        rethrow(Parallel.run(forceExecutor, verify));
        List<RegionFile> verified = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) {
            if (ok[i]) {
                verified.add(found.get(i));
            }
        }
        if (verified.size() == n) {
            if (planted == PlantedBug.COUNT_WITHOUT_DIGEST || digestOf(verified) == digest) {
                return new Verdict(Verdict.Kind.COMMITTED, last, found, verified, Map.of(), null);
            }
            for (RegionFile f : verified) {
                problems.put(f.path, "the files of round " + Long.toUnsignedString(last) + " are not the files it"
                        + " wrote (digest " + Integer.toHexString(digest) + "): the files come from different moments");
            }
            return new Verdict(Verdict.Kind.REFUSED, last, found, verified, problems, null);
        }
        // Step 5: aborted, if every file that verified at the round has an other root that is whole (rule 5).
        if (planted != PlantedBug.ROLLBACK_WITHOUT_PROOF) {
            String[] why = new String[verified.size()];
            List<Parallel.Task> whole = new ArrayList<>();
            for (int i = 0; i < verified.size(); i++) {
                int k = i;
                RegionFile f = verified.get(k);
                @Nullable RootBlock[] both = sc.roots().get(sc.files().indexOf(f));
                RootBlock at = rootAt(both, last);
                RootBlock other = at == null ? null : both[1 - at.slot()];
                whole.add(() -> why[k] = f.wholeProblem(other));
            }
            rethrow(Parallel.run(forceExecutor, whole));
            for (int i = 0; i < verified.size(); i++) {
                if (why[i] != null) {
                    problems.put(verified.get(i).path, "rolling it back is not safe: " + why[i]);
                }
            }
            if (!problems.isEmpty()) {
                return new Verdict(Verdict.Kind.REFUSED, last, found, verified, problems, null);
            }
        }
        return new Verdict(Verdict.Kind.ABORTED, last, found, verified, Map.of(), null);
    }

    private static void rethrow(List<@Nullable Throwable> results) throws IOException {
        for (Throwable t : results) {
            if (t instanceof IOException e) {
                throw e;
            }
            if (t instanceof RuntimeException e) {
                throw e;
            }
        }
    }

    /**
     * Rule 4: makes each file's chosen root durable (written again in place and forced, in parallel) before W passes
     * the round. The writer then knows the root, and its first commit needs no recovery.
     */
    private void makeDurable(List<RegionFile> files, long epoch) throws IOException {
        List<Parallel.Task> tasks = new ArrayList<>();
        for (RegionFile f : files) {
            tasks.add(() -> {
                if (!f.prepareWriter(0)) {
                    throw new StorageException(f.path + " lost its roots while the open decided round "
                            + Long.toUnsignedString(epoch));
                }
            });
        }
        rethrow(Parallel.run(forceExecutor, tasks));
    }

    /**
     * Section 6.4.8: writes a void mark over every void root of the durable ranges {@code durable} that the scan found,
     * and forces each such file; then forgets the files of those ranges as holders, so that the next manifest write
     * drops the ranges. What the scan read may be only in the page cache: a file whose cached slot hides a void root on
     * disk would bring it back once its range is gone. So every file that may hold a root in a range, and every file
     * with a void mark in one (an earlier compaction may have stopped before its force), also has what the scan saw
     * written again and forced. A range that a file which failed this may hide stays (section 6.4.6, step 6). Returns
     * whether every file was made durable.
     */
    private boolean compact(Scan sc, List<ManifestBlock.Range> durable, long round) throws IOException {
        Map<ManifestBlock.Range, Set<RegionFile>> seen = new HashMap<>();
        Set<RegionFile> atRisk = new LinkedHashSet<>();
        Map<RegionFile, Set<Integer>> mark = new HashMap<>();
        for (int i = 0; i < sc.files().size(); i++) {
            RegionFile f = sc.files().get(i);
            for (RootBlock x : sc.roots().get(i)) {
                if (x == null || !x.dataRoot()) {
                    continue;
                }
                ManifestBlock.Range in = rangeOf(x.epoch);
                if (in == null) {
                    continue;
                }
                seen.computeIfAbsent(in, k -> new LinkedHashSet<>()).add(f);
                atRisk.add(f);
                if (durable.contains(in)) {
                    mark.computeIfAbsent(f, k -> new HashSet<>()).add(x.slot());
                }
            }
        }
        Map<ManifestBlock.Range, Set<RegionFile>> marked = marked(sc);
        Map<ManifestBlock.Range, Set<RegionFile>> possible = new HashMap<>();
        Set<RegionFile> rewrite = new LinkedHashSet<>(mark.keySet());
        for (ManifestBlock.Range range : ranges) {
            Set<RegionFile> p = new LinkedHashSet<>(marked.getOrDefault(range, Set.of()));
            if (durable.contains(range)) {
                Set<RegionFile> known = holders.get(range);
                Set<RegionFile> risk = new LinkedHashSet<>(atRisk);
                if (known != null) {
                    risk.retainAll(known);
                }
                p.addAll(risk);
                p.addAll(seen.getOrDefault(range, Set.of()));
            }
            possible.put(range, p);
            if (planted != PlantedBug.DROP_RANGE_FROM_CACHE) {
                rewrite.addAll(p);
            }
        }
        Set<RegionFile> failed = secure(sc, rewrite, mark, round);
        for (ManifestBlock.Range range : ranges) {
            Set<RegionFile> h = new LinkedHashSet<>(seen.getOrDefault(range, Set.of()));
            Set<RegionFile> blocked = new LinkedHashSet<>(possible.get(range));
            blocked.retainAll(failed);
            if (durable.contains(range)) {
                h.clear();
            }
            h.addAll(blocked);
            holders.put(range, h);
        }
        return failed.isEmpty();
    }

    /** The files with a void mark in each range in force, by range. */
    private Map<ManifestBlock.Range, Set<RegionFile>> marked(Scan sc) {
        Map<ManifestBlock.Range, Set<RegionFile>> out = new HashMap<>();
        for (int i = 0; i < sc.files().size(); i++) {
            for (long e : sc.marks().get(i)) {
                ManifestBlock.Range in = e != 0 ? rangeOf(e) : null;
                if (in != null) {
                    out.computeIfAbsent(in, k -> new LinkedHashSet<>()).add(sc.files().get(i));
                }
            }
        }
        return out;
    }

    /**
     * Writes each file's root slots again as the scan read them (or a void mark over the roots {@code mark} names) and
     * forces the file, in parallel on the force executor. This makes what the scan saw durable before a decision rests
     * on it. It runs no recovery: a slot the scan found neither a valid root nor a void mark of a range in force in is
     * left alone. Returns the files that failed.
     */
    private Set<RegionFile> secure(Scan sc, Set<RegionFile> files, Map<RegionFile, Set<Integer>> mark, long round) {
        if (files.isEmpty()) {
            return Set.of();
        }
        Map<RegionFile, Integer> index = new HashMap<>();
        for (int i = 0; i < sc.files().size(); i++) {
            index.put(sc.files().get(i), i);
        }
        List<RegionFile> order = new ArrayList<>(files);
        List<Parallel.Task> tasks = new ArrayList<>();
        for (RegionFile f : order) {
            int at = index.get(f);
            @Nullable RootBlock[] both = sc.roots().get(at);
            long[] marks = sc.marks().get(at);
            Set<Integer> z = mark.getOrDefault(f, Set.of());
            byte[][] content = new byte[2][];
            for (int slot = 0; slot < 2; slot++) {
                RootBlock x = both[slot];
                if (x != null) {
                    content[slot] = !z.contains(slot) ? x.bytes() : planted == PlantedBug.ZERO_WITHOUT_VOID_MARK
                            ? new byte[Format.SECTOR] : RootBlock.voidMark(x.epoch);
                } else if (marks[slot] != 0 && rangeOf(marks[slot]) != null) {
                    content[slot] = RootBlock.voidMark(marks[slot]);
                }
            }
            tasks.add(() -> f.rewriteSlots(content, round));
        }
        List<@Nullable Throwable> results = Parallel.run(forceExecutor, tasks);
        Set<RegionFile> failed = new LinkedHashSet<>();
        for (int i = 0; i < order.size(); i++) {
            if (results.get(i) != null) {
                failed.add(order.get(i));
            }
        }
        return failed;
    }

    /**
     * Rule 6 over a whole scan: the first root that is from the future or that carries the tag of a session this
     * manifest does not list for its epoch, or null.
     */
    private @Nullable ForeignEpochException foreignIn(Scan sc, long r) {
        for (int i = 0; i < sc.files().size(); i++) {
            for (RootBlock x : sc.roots().get(i)) {
                if (x != null) {
                    ForeignEpochException fx = foreignRoot(sc.files().get(i).path, x, r);
                    if (fx != null) {
                        return fx;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Rule 6 for one root: at or above {@code r}, or written by a session other than the one the list names for its
     * epoch (section 6.4.1). A root below the first listed session is not checked: a scan checked it.
     */
    private @Nullable ForeignEpochException foreignRoot(Path path, RootBlock x, long r) {
        if (Long.compareUnsigned(x.epoch, r) >= 0) {
            return new ForeignEpochException(path, x.epoch, r);
        }
        if (planted == PlantedBug.IGNORE_SESSION_TAGS) {
            return null;
        }
        long expected = expectedTag(x.epoch);
        return expected != 0 && expected != x.session ? new ForeignEpochException(path, x.epoch, x.session, expected)
                : null;
    }

    /** The tag of the listed session that wrote roots of {@code epoch}, or 0 when the list does not reach it. */
    private long expectedTag(long epoch) {
        List<ManifestBlock.Session> list = sessions;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (Long.compareUnsigned(list.get(i).from(), epoch) <= 0) {
                return list.get(i).tag();
            }
        }
        return 0;
    }

    /** The range in force that holds {@code epoch}, or null. */
    private ManifestBlock.@Nullable Range rangeOf(long epoch) {
        for (ManifestBlock.Range r : ranges) {
            if (r.contains(epoch)) {
                return r;
            }
        }
        return null;
    }

    /** Whether a data root of this epoch is void (section 6.4.1): a lock-free read, for recovery on any thread. */
    boolean voidEpoch(long epoch) {
        return rangeOf(epoch) != null;
    }

    /**
     * Adds a range, merging it with any range it overlaps or touches. The merged range's holders are the union, or
     * unknown when any part's were.
     */
    private void addRange(ManifestBlock.Range add, Set<RegionFile> files) {
        long start = add.start();
        long end = add.end();
        Set<RegionFile> h = new LinkedHashSet<>(files);
        boolean unknown = false;
        List<ManifestBlock.Range> out = new ArrayList<>();
        for (ManifestBlock.Range r : ranges) {
            if (Long.compareUnsigned(r.end(), start) >= 0 && Long.compareUnsigned(r.start(), end) <= 0) {
                start = Long.compareUnsigned(r.start(), start) < 0 ? r.start() : start;
                end = Long.compareUnsigned(r.end(), end) > 0 ? r.end() : end;
                Set<RegionFile> known = holders.remove(r);
                if (known == null) {
                    unknown = true;
                } else {
                    h.addAll(known);
                }
            } else {
                out.add(r);
            }
        }
        ManifestBlock.Range merged = new ManifestBlock.Range(start, end);
        out.add(merged);
        out.sort((a, b) -> Long.compareUnsigned(a.start(), b.start()));
        if (!unknown) {
            holders.put(merged, h);
        }
        ranges = List.copyOf(out);
    }

    /** A file's commit is durable: it overwrote any void root it held (section 6.4.8). Under the commit permit. */
    void overwroteVoidRoot(RegionFile f) {
        if (holders.isEmpty()) {
            return;
        }
        for (Set<RegionFile> h : holders.values()) {
            h.remove(f);
        }
    }

    /**
     * Rule 6: records the first root that recovery meets from the future or from a session this manifest does not
     * list; the group then refuses writing. Runs on reader threads too.
     */
    void checkForeign(Path path, RootBlock r) {
        if (foreign != null || foreignFrom <= 0) {
            return;
        }
        ForeignEpochException fx = foreignRoot(path, r, foreignFrom);
        if (fx != null) {
            refuseForeign(fx);
        }
    }

    /** Records a foreign root once: the group refuses writing from now on. */
    private synchronized void refuseForeign(ForeignEpochException fx) {
        if (foreign == null) {
            foreign = fx;
            foreignRefusals.increment();
        }
    }

    /** This writer session's tag (section 6.4.1), which every root it writes carries. */
    long sessionTag() {
        return sessionTag;
    }

    // ---------------------------------------------------------------- the open-file budget

    /** A read or a commit of the file: it moves to the back of the closing order. */
    void used(RegionFile f) {
        f.lastUse = uses.incrementAndGet();
    }

    /**
     * A channel of the file opened. When more files than {@code maxOpenFiles} hold a channel, closes the reader
     * channels of the least recently used files that hold no writer channel; writer channels close only at the end of
     * a round ({@link #trim}), under the commit permit. Runs on reader threads too; it takes no lock a reader waits on.
     */
    void opened(RegionFile f) {
        withChannels.add(f);
        used(f);
        if (withChannels.size() <= config.maxOpenFiles) {
            return;
        }
        List<RegionFile> open = holdingChannels();
        int excess = open.size() - config.maxOpenFiles;
        if (excess <= 0) {
            return;
        }
        for (RegionFile o : leastRecentlyUsedFirst(open)) {
            if (excess <= 0) {
                break;
            }
            if (o != f && !o.writerOpen()) {
                untrack(o, o::closeReader);
                excess--;
            }
        }
    }

    /**
     * The files in least-recently-used order. Readers and a round's tasks update {@code lastUse} while this runs, so it
     * sorts a copy of the values: a key that changes mid-sort breaks TimSort's contract, and it throws.
     */
    private static List<RegionFile> leastRecentlyUsedFirst(List<RegionFile> files) {
        int n = files.size();
        long[] keys = new long[n];
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            keys[i] = files.get(i).lastUse;
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> Long.compare(keys[a], keys[b]));
        List<RegionFile> out = new ArrayList<>(n);
        for (Integer i : order) {
            out.add(files.get(i));
        }
        return out;
    }

    private List<RegionFile> holdingChannels() {
        List<RegionFile> open = new ArrayList<>();
        for (RegionFile o : withChannels) {
            if (o.anyChannel()) {
                open.add(o);
            } else {
                untrack(o, () -> { });
            }
        }
        return open;
    }

    /**
     * Drops a file from the tracked set and runs {@code close} on it. A reader may reopen the file's channel at any
     * moment, and it adds the file back only after its channel is open, so the file leaves the set before the close
     * and returns if it still holds a channel afterwards: no interleaving leaves an open channel untracked.
     */
    private void untrack(RegionFile o, Runnable close) {
        withChannels.remove(o);
        close.run();
        if (o.anyChannel()) {
            withChannels.add(o);
        }
    }

    /** The files that hold a channel but are not tracked; empty unless the budget's bookkeeping is wrong. For tests. */
    List<RegionFile> untrackedChannels() {
        List<RegionFile> out = new ArrayList<>();
        for (Store s : stores.values()) {
            for (RegionFile f : s.openFiles()) {
                if (f.anyChannel() && !withChannels.contains(f)) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** At the end of a round: closes the channels of the least recently used files past {@code maxOpenFiles}. */
    private void trim(long round) {
        List<RegionFile> open = holdingChannels();
        int excess = open.size() - config.maxOpenFiles;
        if (excess <= 0) {
            return;
        }
        for (RegionFile f : leastRecentlyUsedFirst(open)) {
            if (excess <= 0) {
                break;
            }
            if (f.lastUsedRound != round) {
                untrack(f, f::evict);
                excess--;
            }
        }
    }
}
