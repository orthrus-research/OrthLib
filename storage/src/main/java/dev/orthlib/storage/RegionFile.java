package dev.orthlib.storage;

import dev.orthlib.storage.io.StorageIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * One region file: its commit (docs/region-storage-format.md, section 5.1), its recovery (section 5.2), its space rule
 * (section 5.3), its failure policy (section 9.2) and its read path (section 9.5).
 *
 * <p>Writer state is touched only by the round that holds the group's commit permit (one thread at a time, with
 * happens-before edges at the permit and at the round's executor joins). Readers see only the published
 * {@link Snapshot}, through a volatile read.
 */
final class RegionFile {
    /**
     * How many times a read follows a newer snapshot after a record failed its check (section 9.5). Each retry means a
     * commit published in between, so a reader only reaches this under a pathological stream of commits.
     */
    private static final int READ_RETRIES = 1000;
    static final long TRUNCATE_MIN = 1L << 20;
    /** Counted failures in a row that make a file dead for the process (section 9.2, step 4). */
    static final int FAILURE_LIMIT = 3;

    final StorageGroup group;
    final Store store;
    final Path path;
    final int rx;
    final int ry;
    final int rz;
    final IndexLayout layout;
    final ReaderChannel reader;

    private final Object loadLock = new Object();
    /** The published durable state, or null until the file is loaded (or when it does not exist yet). */
    private volatile @Nullable Snapshot snapshot;
    /** Why the file was refused by recovery, or null. */
    private volatile @Nullable String refused;

    // Writer state: only under the commit permit. The writer channel is volatile so that a reader thread deciding
    // which channels to close (the open-file budget) sees whether one is open.
    private volatile Io.@Nullable File writer;
    private @Nullable Allocator allocator;
    private long fileSize;
    /** What the library knows is durable: unknown (null, with {@link #mustInit} false), "nothing", or a root. */
    private @Nullable RootBlock knownDurable;
    /** The file must be (re)initialised with an empty root before a data commit: its creation never completed. */
    private boolean mustInit;
    /** The writer is ready: recovered, forced and with an allocator, since the last open or failure. */
    private boolean ready;
    /** Failures in a row that count towards the three that fail the file (section 9.2); package-private for tests. */
    int failures;
    private @Nullable Throwable lastFailure;
    private volatile boolean dead;
    /** This process wrote a root to the file: its roots of this session's epochs are its own, not from the future. */
    private volatile boolean wroteHere;
    long lastUsedRound;
    /** The group's use counter at this file's last read or commit: the open-file budget closes the oldest first. */
    volatile long lastUse;

    RegionFile(StorageGroup group, Store store, Path path, int rx, int ry, int rz) {
        this.group = group;
        this.store = store;
        this.path = path;
        this.rx = rx;
        this.ry = ry;
        this.rz = rz;
        this.layout = store.spec().layout();
        this.reader = new ReaderChannel(group.io, path, () -> group.opened(this));
    }

    // ---------------------------------------------------------------- recovery

    /** The result of reading a file's roots: a verified state, or an aborted creation. */
    private record Loaded(@Nullable Snapshot snapshot, long size, boolean abortedCreation, List<Chunk> lastCommit) {
    }

    /** Bytes at a file position: a page or record of the chosen root's own commit, as verification read them. */
    private record Chunk(long position, byte[] bytes) {
    }

    /** A source of bytes for recovery: the writer channel or the shared reader channel. */
    private interface Source {
        byte[] read(long position, int length) throws IOException;

        long size() throws IOException;
    }

    private Source writerSource(Io.File f, long round) {
        return new Source() {
            @Override
            public byte[] read(long position, int length) throws IOException {
                ByteBuffer b = ByteBuffer.allocate(length);
                int n = f.readFully(round, b, position);
                return n == length ? b.array() : java.util.Arrays.copyOf(b.array(), n);
            }

            @Override
            public long size() throws IOException {
                return f.size();
            }
        };
    }

    private Source readerSource() {
        return new Source() {
            @Override
            public byte[] read(long position, int length) throws IOException {
                return reader.read(position, length, 0);
            }

            @Override
            public long size() throws IOException {
                return reader.size();
            }
        };
    }

    /** Chooses the root (section 5.2): the valid root with the higher sequence that verifies, else the other. */
    private Loaded recover(Source src) throws IOException {
        long size = src.size();
        byte[] read = src.read(0, 2 * Format.SLOT_BYTES);
        byte[] slots = java.util.Arrays.copyOf(read, 2 * Format.SLOT_BYTES);
        @Nullable RootBlock[] valid = new RootBlock[2];
        String[] why = new String[2];
        for (int s = 0; s < 2; s++) {
            int from = s * Format.SLOT_BYTES;
            int avail = Math.max(0, Math.min(Format.SLOT_BYTES, read.length - from));
            try {
                byte[] slot = java.util.Arrays.copyOfRange(slots, from, from + Format.SLOT_BYTES);
                RootBlock r = RootBlock.decode(slot, avail);
                validate(r, s);
                valid[s] = r;
            } catch (FormatException e) {
                why[s] = e.getMessage();
            }
        }
        if (valid[0] == null && valid[1] == null) {
            if (size <= 2L * Format.SLOT_BYTES) {
                return new Loaded(null, size, true, List.of());
            }
            throw new CorruptFileException(path, "no valid root (slot 0: " + why[0] + "; slot 1: " + why[1] + ")");
        }
        List<RootBlock> order = new ArrayList<>(2);
        RootBlock a = valid[0];
        RootBlock b = valid[1];
        if (a != null && b != null) {
            order.add(a.sequence >= b.sequence ? a : b);
            order.add(a.sequence >= b.sequence ? b : a);
        } else {
            order.add(a != null ? a : b);
        }
        List<String> failed = new ArrayList<>();
        for (RootBlock r : order) {
            try {
                List<Chunk> chunks = new ArrayList<>();
                return new Loaded(verify(src, r, chunks), size, false, chunks);
            } catch (FormatException e) {
                failed.add("root " + r.sequence + ": " + e.getMessage());
            }
        }
        throw new CorruptFileException(path, "no root verifies (" + String.join("; ", failed) + ")");
    }

    /**
     * Section 5.2, step 1: the root's fixed fields against the store, and its dictionaries; in a 1.1 group also the
     * aborted ranges, and rule 6 of section 6.4.7, which the group records (it refuses writing) while reads go on.
     */
    private void validate(RootBlock r, int slot) throws FormatException, IncompatibleFormatException {
        check(group, store.spec(), path, rx, ry, rz, r, slot);
        // Rule 6 first: an aborted range of this group never voids a foreign root silently.
        boolean late = group.planted == PlantedBug.VOID_BEFORE_RULE_6;
        if (!wroteHere && !late) {
            group.checkForeign(path, r);
        }
        if (r.dataRoot() && group.planted != PlantedBug.IGNORE_RANGES && group.voidEpoch(r.epoch)) {
            throw new FormatException("root " + r.sequence + " is of the aborted round "
                    + Long.toUnsignedString(r.epoch));
        }
        if (!wroteHere && late) {
            group.checkForeign(path, r);
        }
    }

    /**
     * The checks of section 5.2, step 1 that need no group state beyond its identity and dictionaries. A root with
     * feature flags this library does not know is refused with the whole file (section 10), never skipped for the
     * other root: a newer writer made it, and falling back would roll its commit back.
     */
    static void check(StorageGroup group, StoreSpec spec, Path path, int rx, int ry, int rz, RootBlock r, int slot)
            throws FormatException, IncompatibleFormatException {
        if ((r.sequence & 1) != slot) {
            throw new FormatException("root " + r.sequence + " is in the wrong slot");
        }
        if (r.incompat != 0) {
            throw new IncompatibleFormatException(path + " has incompat flags " + Long.toHexString(r.incompat)
                    + " that this library does not know");
        }
        if (r.roCompat != 0 && !group.readOnly) {
            throw new IncompatibleFormatException(path + " has read-only-compat flags "
                    + Long.toHexString(r.roCompat) + ": open the group read-only");
        }
        if (!r.group.equals(group.uuid()) || r.kindTag != spec.kindTagValue() || r.axes != spec.axes()
                || r.shift != spec.regionShift() || r.layout != spec.layoutId() || r.unitLog2 != Format.UNIT_LOG2
                || r.rx != rx || r.ry != ry || r.rz != rz || r.maxRecordBytes != spec.maxRecordBytes()
                || r.maxRawBytes != spec.maxRawBytes()) {
            throw new FormatException("root " + r.sequence + " belongs to another group, store or region");
        }
        if (Integer.compareUnsigned(r.dataEnd, Format.DATA_START_UNIT) < 0) {
            throw new FormatException("data end inside the root slots");
        }
        for (DictEntry d : r.dictionaries) {
            if (group.dictionary(d) == null) {
                throw new FormatException("root names dictionary " + d.sha256Hex() + ", which the manifest lacks");
            }
        }
    }

    /** Section 5.2, step 3: the root's pages, and the records and pages of its own commit. */
    private Snapshot verify(Source src, RootBlock r, List<Chunk> lastCommit) throws IOException, FormatException {
        return verify(src, r, lastCommit, false);
    }

    /**
     * Section 5.2, step 3; with {@code all}, also every record the root names, not only its own commit's: the proof
     * that a root is whole before a rollback relies on it (section 6.4.7, rule 5).
     */
    private Snapshot verify(Source src, RootBlock r, List<Chunk> lastCommit, boolean all)
            throws IOException, FormatException {
        int seq32 = (int) r.sequence;
        int epoch32 = (int) r.epoch;
        long end = Integer.toUnsignedLong(r.dataEnd);
        @Nullable IndexPage[] pages = new IndexPage[r.pageCount()];
        List<Dictionary> resolved = new ArrayList<>();
        for (DictEntry d : r.dictionaries) {
            resolved.add(group.dictionary(d));
        }
        DictionaryTable dicts = DictionaryTable.of(r.dictionaries, resolved);
        long live = 0;
        for (int number = 0; number < pages.length; number++) {
            int off = r.pageOffset(number);
            if (off == 0) {
                if (r.pageCrc(number) != 0 || r.pageSequence(number) != 0) {
                    throw new FormatException("absent page " + number + " has a checksum or sequence");
                }
                continue;
            }
            if (Integer.toUnsignedLong(off) + Format.PAGE_UNITS > end) {
                throw new FormatException("page " + number + " reaches past the data end");
            }
            byte[] b = src.read(Integer.toUnsignedLong(off) * Format.UNIT, Format.PAGE_BYTES);
            if (b.length < Format.PAGE_BYTES) {
                throw new FormatException("page " + number + " is past the end of the file");
            }
            IndexPage p = IndexPage.decode(b, 0);
            if (p.sequence == seq32) {
                lastCommit.add(new Chunk(Integer.toUnsignedLong(off) * Format.UNIT, b));
            }
            if (p.number != number || p.layout != r.layout) {
                throw new FormatException("page at unit " + off + " is page " + p.number + ", not " + number);
            }
            if (IndexPage.storedCrc(b, 0) != r.pageCrc(number) || p.sequence != r.pageSequence(number)) {
                throw new FormatException("page " + number + " is not the version the root names");
            }
            boolean ours = p.sequence == seq32;
            if (ours && p.epoch != epoch32 && group.planted != PlantedBug.SKIP_EPOCH_CHECK) {
                throw new FormatException("page " + number + " has the epoch of another attempt");
            }
            for (int k = 0; k < IndexLayout.ENTRIES; k++) {
                int ro = p.offset(k);
                if (ro == 0) {
                    continue;
                }
                int len = p.length(k);
                if (len > r.maxRecordBytes || Integer.toUnsignedLong(ro) + Format.units(len) > end) {
                    throw new FormatException("entry " + k + " of page " + number + " is out of bounds");
                }
                if (p.recordSequence(k) == seq32) {
                    if (!ours) {
                        throw new FormatException("a record of this commit is in a page it did not write");
                    }
                    byte[] rec = src.read(Integer.toUnsignedLong(ro) * Format.UNIT, len);
                    Integer epoch = group.planted == PlantedBug.SKIP_EPOCH_CHECK ? null : epoch32;
                    ReadResult.Reason bad = rec.length < len ? ReadResult.Reason.BAD_LENGTH
                            : RecordFormat.check(rec, 0, len, layout.slotOf(number, k), seq32, epoch,
                                    r.maxRecordBytes, r.maxRawBytes, dicts);
                    if (bad != null) {
                        throw new FormatException("record of slot " + layout.slotOf(number, k) + ": " + bad);
                    }
                    lastCommit.add(new Chunk(Integer.toUnsignedLong(ro) * Format.UNIT, rec));
                } else if (all) {
                    byte[] rec = src.read(Integer.toUnsignedLong(ro) * Format.UNIT, len);
                    ReadResult.Reason bad = rec.length < len ? ReadResult.Reason.BAD_LENGTH
                            : RecordFormat.check(rec, 0, len, layout.slotOf(number, k), p.recordSequence(k), null,
                                    r.maxRecordBytes, r.maxRawBytes, dicts);
                    if (bad != null) {
                        throw new FormatException("record of slot " + layout.slotOf(number, k) + ": " + bad);
                    }
                }
            }
            live += p.live;
            pages[number] = p;
        }
        if (live != Integer.toUnsignedLong(r.live)) {
            throw new FormatException("the root's live count does not match its pages");
        }
        Snapshot s = new Snapshot(r, pages, dicts, layout);
        int[] n = new int[1];
        long[] extents = s.extents(n);
        Allocator.rebuild(extents, n[0]); // refuses overlapping extents
        return s;
    }

    // ---------------------------------------------------------------- the read path

    /** Loads the file for readers, if it exists. Returns null when it does not exist or holds no root yet. */
    private @Nullable Snapshot loadForRead() throws IOException {
        Snapshot s = snapshot;
        if (s != null || refused != null) {
            return s;
        }
        synchronized (loadLock) {
            s = snapshot;
            if (s != null || refused != null) {
                return s;
            }
            if (!group.io.exists(path)) {
                return null;
            }
            try {
                Loaded l = recover(readerSource());
                if (l.snapshot() != null) {
                    snapshot = l.snapshot();
                }
                return l.snapshot();
            } catch (CorruptFileException e) {
                refused = e.getMessage();
                group.countRefused();
                return null;
            } catch (NoSuchFileException e) {
                return null;
            }
        }
    }

    ReadResult read(int slot) throws IOException {
        Snapshot s = loadForRead();
        String why = refused;
        if (why != null && s == null) {
            return new ReadResult.Corrupt(path, -1, ReadResult.Reason.FILE_CORRUPT, why);
        }
        if (s == null) {
            return ReadResult.ABSENT;
        }
        ReadResult.Reason reason = null;
        group.used(this);
        for (int attempt = 0; attempt <= READ_RETRIES; attempt++) {
            IndexPage p = s.page(layout.page(slot));
            int entry = layout.entry(slot);
            if (p == null || p.offset(entry) == 0) {
                return ReadResult.ABSENT;
            }
            int len = p.length(entry);
            byte[] b = reader.read(Integer.toUnsignedLong(p.offset(entry)) * Format.UNIT, len, 0);
            reason = b.length < len ? ReadResult.Reason.BAD_LENGTH
                    : RecordFormat.check(b, 0, len, slot, p.recordSequence(entry), null, s.root.maxRecordBytes,
                            s.root.maxRawBytes, s.dictionaries);
            if (reason == null) {
                return decode(b, len, slot, s);
            }
            // A concurrent commit may have released and reused the space: read the snapshot again. Only a failure
            // against the snapshot that is still current is corruption.
            Snapshot now = snapshot;
            if (now == null || now == s) {
                group.countCorrupt();
                return new ReadResult.Corrupt(path, slot, reason, "record of slot " + slot + ": " + reason);
            }
            s = now;
        }
        throw new StorageException("the index of " + path + " changed under " + (READ_RETRIES + 1)
                + " reads of slot " + slot + " in a row");
    }

    private ReadResult decode(byte[] b, int len, int slot, Snapshot s) {
        int codec = Le.u8(b, RecordFormat.CODEC);
        int dictSlot = Le.u8(b, RecordFormat.DICT_SLOT);
        int stored = len - Format.RECORD_HEADER;
        int raw = Le.i32(b, RecordFormat.RAW);
        try {
            byte[] v = Codecs.decode(codec, b, Format.RECORD_HEADER, stored, s.dictionaries.bySlot(dictSlot),
                    new DecodeLimits(raw, s.root.maxRawBytes), group.zstd);
            return new ReadResult.Present(v);
        } catch (CodecException e) {
            group.countCorrupt();
            return new ReadResult.Corrupt(path, slot, ReadResult.Reason.DECODE_FAILED, e.getMessage());
        } catch (Codecs.Unavailable e) {
            return new ReadResult.Corrupt(path, slot, ReadResult.Reason.CODEC_UNAVAILABLE, e.getMessage());
        } catch (RuntimeException e) {
            // A plugged-in decoder that fails on hostile bytes with an unchecked exception: still a decode failure.
            group.countCorrupt();
            return new ReadResult.Corrupt(path, slot, ReadResult.Reason.DECODE_FAILED, String.valueOf(e));
        }
    }

    // ---------------------------------------------------------------- the writer

    boolean dead() {
        return dead;
    }

    @Nullable Throwable lastFailure() {
        return lastFailure;
    }

    /**
     * Writes a new file's root slots, slot 1 holding root sequence 1 with no pages (section 9.1). The round forces it
     * and syncs its folder before its data commit ({@link #created}). Also sets up again a file whose creation never
     * completed (section 5.2, step 6).
     */
    void create(long round, long epoch) throws IOException {
        Io.File f = writer;
        if (f == null) {
            try {
                f = group.io.open(round, path, StorageIo.OpenMode.CREATE_NEW);
            } catch (FileAlreadyExistsException e) {
                f = group.io.open(round, path, StorageIo.OpenMode.READ_WRITE);
            }
            writer = f;
            group.opened(this);
        }
        mustInit = true;
        knownDurable = null;
        wroteHere = true;
        RootBlock r = RootBlock.initial(group.uuid(), store.spec(), rx, ry, rz, epoch, group.sessionTag());
        byte[] slots = new byte[2 * Format.SLOT_BYTES];
        byte[] rb = r.encode();
        System.arraycopy(rb, 0, slots, Format.SLOT_BYTES, rb.length);
        f.writeFully(round, slots, 0, slots.length, 0);
        if (f.size() > slots.length) {
            f.truncate(round, slots.length);
        }
        fileSize = slots.length;
        pendingInitial = r;
    }

    private @Nullable RootBlock pendingInitial;

    void forceWriter(long round) throws IOException {
        Io.File f = writer;
        if (f == null) {
            throw new IOException("no writer channel for " + path);
        }
        f.force(round);
    }

    /** The new file's root slots and its folder entry are durable. */
    void created() {
        RootBlock r = pendingInitial;
        if (r == null) {
            throw new IllegalStateException("created() without create()");
        }
        pendingInitial = null;
        mustInit = false;
        knownDurable = r;
        allocator = emptyAllocator();
        ready = true;
        Snapshot s = new Snapshot(r, new IndexPage[r.pageCount()], DictionaryTable.EMPTY, layout);
        synchronized (loadLock) {
            snapshot = s;
            refused = null;
        }
    }

    private static Allocator emptyAllocator() {
        try {
            return Allocator.rebuild(new long[0], 0);
        } catch (FormatException e) {
            throw new AssertionError(e);
        }
    }

    /**
     * Makes the writer ready for a commit: opens the writer channel, recovers the file unless the library already
     * knows its durable root, and forces it once so the chosen root is on disk and not only in the page cache.
     *
     * @return false when the file must be created (or set up again) first, with {@link #create}
     */
    boolean prepareWriter(long round) throws IOException {
        if (dead) {
            Throwable last = lastFailure;
            throw new FileFailedException(path, last != null ? last : new IOException("failed"));
        }
        if (ready) {
            if (writer == null) {
                writer = group.io.open(round, path, StorageIo.OpenMode.READ_WRITE);
                group.opened(this);
            }
            return true;
        }
        String why = refused;
        if (why != null && knownDurable == null) {
            throw new CorruptFileException(path, why);
        }
        if (mustInit) {
            return false;
        }
        Io.File f = writer;
        if (f == null) {
            try {
                f = group.io.open(round, path, StorageIo.OpenMode.READ_WRITE);
            } catch (NoSuchFileException e) {
                return false;
            }
            writer = f;
            group.opened(this);
        }
        Loaded l;
        synchronized (loadLock) {
            try {
                l = recover(writerSource(f, round));
            } catch (CorruptFileException e) {
                refused = e.getMessage();
                group.countRefused();
                throw e;
            }
            if (l.abortedCreation()) {
                return false;
            }
        }
        Snapshot s = l.snapshot();
        if (s == null) {
            throw new IllegalStateException("recovery returned no state");
        }
        // Make the chosen root durable, not only cached (section 5.2): write it and its own commit's pages and
        // records again in place (the bytes verification just read), then force. The writes change nothing on disk
        // unless a failed fsync dropped those bytes while the page cache kept showing them (section 9.2).
        for (Chunk c : l.lastCommit()) {
            f.writeFully(round, c.bytes(), 0, c.bytes().length, c.position());
        }
        byte[] rb = s.root.bytes();
        f.writeFully(round, rb, 0, rb.length, (long) s.root.slot() * Format.SLOT_BYTES);
        f.force(round);
        int[] n = new int[1];
        long[] e = s.extents(n);
        try {
            allocator = Allocator.rebuild(e, n[0]);
        } catch (FormatException x) {
            throw new CorruptFileException(path, x.getMessage());
        }
        fileSize = l.size();
        knownDurable = s.root;
        ready = true;
        // Publish only now that the root is durable: until the force above succeeded, it might be a failed commit's
        // root that the page cache shows and the disk lacks (section 9.5).
        synchronized (loadLock) {
            snapshot = s;
            refused = null;
        }
        return true;
    }

    /** One file's prepared commit: written, not yet forced. */
    final class Prepared {
        final Snapshot next;
        final long[] releases;
        final int releaseCount;
        final int entries;
        /** The records this commit stores, by the codec they are stored with (index 0, 1, 2): after a full dictionary table has turned a record into codec 0. */
        final long[] storedByCodec;
        boolean released;

        Prepared(Snapshot next, long[] releases, int releaseCount, int entries, long[] storedByCodec) {
            this.next = next;
            this.releases = releases;
            this.releaseCount = releaseCount;
            this.entries = entries;
            this.storedByCodec = storedByCodec;
        }

        RegionFile file() {
            return RegionFile.this;
        }
    }

    /** A change to one slot: a value encoded for writing, or a delete (null). */
    record Change(int slot, Codecs.@Nullable Encoded value, byte @Nullable [] raw) {
    }

    /**
     * Section 5.1, steps 1-5: gives each of the commit's records and changed pages its own extent, writes them, and
     * writes the new root into slot {@code sequence & 1}. The space the old versions hold is released only after the
     * force ({@link #durable}).
     */
    Prepared prepare(long round, long epoch, List<Change> changes, int roundFiles, int roundDigest)
            throws IOException {
        Io.File f = writer;
        Allocator a = allocator;
        Snapshot base = snapshot;
        if (!ready || f == null || a == null || base == null) {
            throw new IllegalStateException(path + " is not ready to commit");
        }
        wroteHere = true;
        long seq = base.root.sequence + 1;
        int seq32 = (int) seq;
        int epoch32 = (int) epoch;
        DictionaryTable dicts = base.dictionaries;
        TreeMap<Integer, IndexPage.Builder> builders = new TreeMap<>();
        long[] releases = new long[2 * changes.size() + base.root.pageCount()];
        int nRelease = 0;

        record Placed(int page, int entry, int slot, Codecs.Encoded value, int dictSlot, int units) {
        }
        List<Placed> placed = new ArrayList<>(changes.size());
        for (Change c : changes) {
            int page = layout.page(c.slot());
            int entry = layout.entry(c.slot());
            IndexPage old = base.page(page);
            IndexPage.Builder b = builders.computeIfAbsent(page,
                    k -> (old != null ? old : IndexPage.empty(k, layout.id)).edit());
            if (old != null && old.offset(entry) != 0) {
                releases[nRelease++] = Allocator.extent(old.offset(entry), Format.units(old.length(entry)));
            }
            Codecs.Encoded v = c.value();
            if (v == null) {
                b.clear(entry);
                continue;
            }
            int dictSlot = 0;
            Dictionary d = v.dictionary();
            if (d != null) {
                dictSlot = dicts.slotOf(d);
                if (dictSlot == 0) {
                    dicts = dicts.with(d);
                    dictSlot = dicts.slotOf(d);
                }
                if (dictSlot == 0) {
                    // The file's dictionary table is full: store the value raw.
                    byte[] raw = c.raw();
                    v = new Codecs.Encoded(Codecs.STORED, null, raw, raw.length, raw.length);
                }
            }
            int units = Format.units((long) Format.RECORD_HEADER + v.payloadLength());
            placed.add(new Placed(page, entry, c.slot(), v, dictSlot, units));
        }
        long[] storedByCodec = new long[3];
        for (Placed p : placed) {
            storedByCodec[p.value().codec()]++;
        }
        // The new page versions, and their old versions to release.
        for (Map.Entry<Integer, IndexPage.Builder> e : builders.entrySet()) {
            IndexPage old = base.page(e.getKey());
            if (old != null) {
                releases[nRelease++] = Allocator.extent(base.root.pageOffset(e.getKey()), Format.PAGE_UNITS);
            }
        }
        if (group.planted == PlantedBug.FREE_BEFORE_DURABLE) {
            for (int i = 0; i < nRelease; i++) {
                a.release((int) (releases[i] >>> 32), (int) releases[i]);
            }
        }
        // Fill the entries first, so that the pages that end up empty are known before anything is allocated.
        for (Placed p : placed) {
            builders.get(p.page()).set(p.entry(), 1, Format.RECORD_HEADER + p.value().payloadLength(), seq32);
        }
        // Each record and each page version takes its own best-fit extent (section 5.1, step 3), records first.
        Pieces out = new Pieces(placed.size() + builders.size());
        for (Placed p : placed) {
            Codecs.Encoded v = p.value();
            int at = a.allocate(p.units());
            byte[] rec = new byte[p.units() * Format.UNIT];
            RecordFormat.write(rec, 0, v.codec(), p.dictSlot(), p.slot(), v.payload(), 0, v.payloadLength(),
                    v.rawLength(), seq32, epoch32);
            out.add(at, rec);
            builders.get(p.page()).set(p.entry(), at, Format.RECORD_HEADER + v.payloadLength(), seq32);
        }
        RootBlock.Next next = base.root.next(epoch);
        @Nullable IndexPage[] pages = base.pagesCopy();
        long live = base.root.live;
        for (Map.Entry<Integer, IndexPage.Builder> e : builders.entrySet()) {
            int number = e.getKey();
            IndexPage old = base.page(number);
            live -= old != null ? old.live : 0;
            if (e.getValue().live() == 0) {
                next.page(number, 0, 0, 0);
                pages[number] = null;
                continue;
            }
            IndexPage p = e.getValue().build(seq32, epoch32);
            byte[] enc = p.encode();
            int at = a.allocate(Format.PAGE_UNITS);
            byte[] unit = Arrays.copyOf(enc, Format.PAGE_UNITS * Format.UNIT);
            out.add(at, unit);
            next.page(number, at, IndexPage.storedCrc(enc, 0), seq32);
            pages[number] = p;
            live += p.live;
        }
        RootBlock root = next.build(seq, a.tail(), (int) live, dicts.entries(), roundFiles, roundDigest,
                group.sessionTag());
        fileSize = Math.max(fileSize, out.write(f, round));
        byte[] rb = root.encode();
        f.writeFully(round, rb, 0, rb.length, (long) root.slot() * Format.SLOT_BYTES);
        int released = group.planted == PlantedBug.FREE_BEFORE_DURABLE ? 0 : nRelease;
        return new Prepared(new Snapshot(root, pages, dicts, layout), releases, released, changes.size(), storedByCodec);
    }

    /** Section 5.1, step 7: the commit is durable. Publishes it, releases the old versions, may truncate. */
    void durable(Prepared p, long round) {
        snapshot = p.next;
        knownDurable = p.next.root;
        failures = 0;
        lastFailure = null;
        group.overwroteVoidRoot(this);
        if (!p.released) {
            release(p, round);
        }
    }

    /**
     * Releases the old versions a durable commit stopped using, and truncates a free tail. Before the commit point
     * only under {@link PlantedBug#RELEASE_BEFORE_DECIDE}.
     */
    void release(Prepared p, long round) {
        Allocator a = allocator;
        if (a == null) {
            throw new IllegalStateException("no allocator");
        }
        p.released = true;
        for (int i = 0; i < p.releaseCount; i++) {
            a.release((int) (p.releases[i] >>> 32), (int) p.releases[i]);
        }
        long tailBytes = a.tailUnits() * Format.UNIT;
        long free = fileSize - tailBytes;
        if (free >= group.config.truncateMin && free * 4 >= fileSize) {
            Io.File f = writer;
            try {
                if (f != null) {
                    f.truncate(round, tailBytes);
                    fileSize = tailBytes;
                }
            } catch (IOException e) {
                // The commit is durable; a failed truncate only leaves the file longer. Recover before the next one.
                closeWriter();
                ready = false;
            }
        }
    }

    /**
     * Section 9.2: a failed write, force or folder sync. The caller keeps the commit's entries. The file recovers
     * before its next commit. Only I/O failures count towards the three that fail the file for the process: an
     * interrupt ({@code counted} false, or an interrupt cause), a failure for lack of space ({@code counted} false) or
     * an {@link Error} out of the round does not.
     */
    void failed(Throwable cause, boolean counted) {
        closeWriter();
        reader.closeChannel();
        allocator = null;
        ready = false;
        if (pendingInitial != null) {
            pendingInitial = null;
            mustInit = true;
        }
        lastFailure = cause;
        if (counted && !Interrupts.caused(cause)) {
            failures++;
            if (failures >= FAILURE_LIMIT) {
                dead = true;
            }
        }
    }

    /**
     * Section 9.2, step 6: a dead file takes commits again. Only under the commit permit. It writes nothing: the file
     * is left exactly as a failure leaves it, with no writer, no allocator and not ready, so that its next commit
     * recovers it in full first (section 5.2, step 7 included), and it keeps what this process knows of it (its
     * durable root, that this process wrote it, the ranges that list it). One more counted failure before a commit
     * succeeds makes it dead again.
     *
     * @return false when the file was not dead, or when recovery refused it: a corrupt file stays refused (it would
     *     refuse every round that names it) and is the salvage tool's (section 12)
     */
    boolean revive() {
        if (!dead || refused != null && knownDurable == null) {
            return false;
        }
        closeWriter();
        allocator = null;
        ready = false;
        failures = FAILURE_LIMIT - 1;
        if (group.planted == PlantedBug.REVIVE_FORGETS_OWN_ROOTS) {
            wroteHere = false;
        }
        dead = false;
        return true;
    }

    void closeWriter() {
        Io.File f = writer;
        writer = null;
        if (f != null) {
            f.close();
        }
    }

    /** Closes both channels, keeping the index and the allocator: they reopen on the next use. */
    void evict() {
        closeWriter();
        reader.closeChannel();
    }

    boolean writerOpen() {
        return writer != null;
    }

    /** Whether the file holds any channel: the writer's, or the readers'. */
    boolean anyChannel() {
        return writer != null || reader.isOpen();
    }

    /** Closes the reader channel only, from any thread; readers reopen it on their next read. */
    void closeReader() {
        reader.closeChannel();
    }

    void shut() {
        closeWriter();
        reader.shut();
    }

    // ---------------------------------------------------------------- the decision after an unclean stop

    /** A fresh read-only source on its own channel, for the open's decision (section 6.4.6). */
    private <T> T withReadChannel(ReadTask<T> task) throws IOException {
        try (Io.File f = group.io.open(0, path, StorageIo.OpenMode.READ)) {
            return task.run(writerSource(f, 0));
        }
    }

    private interface ReadTask<T> {
        T run(Source src) throws IOException;
    }

    /**
     * The root recovery chooses now (section 5.2), with the group's ranges, read on a channel of its own and published
     * nowhere; null when the file holds no root that verifies, or is an aborted creation.
     */
    @Nullable RootBlock chosenRoot() throws IOException {
        try {
            return withReadChannel(src -> {
                Loaded l = recover(src);
                Snapshot s = l.snapshot();
                return s == null ? null : s.root;
            });
        } catch (CorruptFileException | NoSuchFileException e) {
            return null;
        }
    }

    /**
     * Rule 5 of section 6.4.7: whether {@code other}, the root a rollback would leave this file with, is whole: valid,
     * and every page and every record it names within the file and passing its checks. Null when whole, else why not.
     */
    @Nullable String wholeProblem(@Nullable RootBlock other) throws IOException {
        if (other == null) {
            return "it has no other valid root";
        }
        try {
            return withReadChannel(src -> {
                try {
                    validate(other, other.slot());
                    verify(src, other, new ArrayList<>(), true);
                    return null;
                } catch (FormatException e) {
                    return "its other root (sequence " + other.sequence + ") is not whole: " + e.getMessage();
                }
            });
        } catch (NoSuchFileException e) {
            return "it is missing";
        }
    }

    /**
     * Writes {@code content[slot]} into each root slot it is given for, on a channel of its own, and forces the file
     * (section 6.4.6, step 6: what a scan saw is made durable before a decision rests on it). Runs no recovery.
     */
    void rewriteSlots(byte[][] content, long round) throws IOException {
        try (Io.File f = group.io.open(round, path, StorageIo.OpenMode.READ_WRITE)) {
            for (int slot = 0; slot < 2; slot++) {
                byte[] b = content[slot];
                if (b != null) {
                    f.writeFully(round, b, 0, b.length, (long) slot * Format.SLOT_BYTES);
                }
            }
            f.force(round);
        }
    }

    /** The root this process knows is durable, or null. */
    @Nullable RootBlock knownDurable() {
        return knownDurable;
    }

    /** Whether rounds that name this file are refused: it failed for the process, or recovery refused it. */
    boolean refusedForWriting() {
        return dead || refused != null && knownDurable == null;
    }

    // ---------------------------------------------------------------- for tools and tests

    @Nullable Snapshot snapshot() {
        return snapshot;
    }

    @Nullable Allocator allocator() {
        return allocator;
    }

    long fileSize() {
        return fileSize;
    }

    /** A commit's records and pages by their first unit; written as runs of adjacent pieces, one write a run. */
    private static final class Pieces {
        private long[] starts;
        private byte[][] bytes;
        private int n;

        Pieces(int capacity) {
            starts = new long[Math.max(1, capacity)];
            bytes = new byte[starts.length][];
        }

        void add(int unsignedStart, byte[] b) {
            if (n == starts.length) {
                starts = Arrays.copyOf(starts, n * 2);
                bytes = Arrays.copyOf(bytes, n * 2);
            }
            starts[n] = Integer.toUnsignedLong(unsignedStart);
            bytes[n++] = b;
        }

        /** Writes every piece and returns the end of the furthest one, in bytes (0 when there is none). */
        long write(Io.File f, long round) throws IOException {
            Integer[] order = new Integer[n];
            for (int i = 0; i < n; i++) {
                order[i] = i;
            }
            Arrays.sort(order, (x, y) -> Long.compare(starts[x], starts[y]));
            long end = 0;
            int i = 0;
            while (i < n) {
                long runStart = starts[order[i]];
                long runEnd = runStart * Format.UNIT + bytes[order[i]].length;
                int j = i + 1;
                while (j < n && starts[order[j]] * Format.UNIT == runEnd) {
                    runEnd += bytes[order[j]].length;
                    j++;
                }
                byte[] run;
                if (j == i + 1) {
                    run = bytes[order[i]];
                } else {
                    run = new byte[(int) (runEnd - runStart * Format.UNIT)];
                    int off = 0;
                    for (int k = i; k < j; k++) {
                        byte[] b = bytes[order[k]];
                        System.arraycopy(b, 0, run, off, b.length);
                        off += b.length;
                    }
                }
                f.writeFully(round, run, 0, run.length, runStart * Format.UNIT);
                end = Math.max(end, runEnd);
                i = j;
            }
            return end;
        }
    }
}
