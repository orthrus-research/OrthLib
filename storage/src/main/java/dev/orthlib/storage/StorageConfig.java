package dev.orthlib.storage;

import dev.orthlib.storage.io.FileChannelIo;
import dev.orthlib.storage.io.IoListener;
import dev.orthlib.storage.io.StorageIo;
import dev.orthlib.storage.zstd.PureJavaZstdFrameDecoder;
import dev.orthlib.storage.zstd.PureJavaZstdFrameEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.jspecify.annotations.Nullable;

/**
 * How {@link StorageGroup#open} opens a group: its stores and their default dictionaries, the copies of dictionaries
 * it may repair from, the executors it runs compression and forces on, and its I/O seam. Build one with
 * {@link #builder}.
 */
public final class StorageConfig {
    /** A store the caller uses, with the dictionary its new records are compressed against (or none). */
    public record StoreConfig(StoreSpec spec, @Nullable Dictionary dictionary) {
    }

    /** The codec v1 writes (section 8). */
    public enum WriteCodec {
        /**
         * Codec 1 (raw deflate with the store's dictionary), or 0 when deflate does not make a value smaller. The
         * default.
         */
        DEFLATE,
        /**
         * Codec 2 (a zstd frame against the store's dictionary), written by the library's pure-Java encoder. Opt-in
         * until the encoder qualifies as the default. Every frame is decoded with the library's pure-Java decoder and
         * compared with the value before it is committed; a value whose frame fails that check, or is not smaller
         * than the value, is written with codec 1, or 0.
         */
        ZSTD,
        /** Codec 0 only. For tests and tools. */
        STORED
    }

    /**
     * The default codec 2 decoder, one for the process: each thread that decodes keeps one workspace in it, and each
     * dictionary is parsed once for every group that lists it.
     */
    static final ZstdFrameDecoder PURE_JAVA_ZSTD = new PureJavaZstdFrameDecoder();

    /** The codec 2 encoder of {@link WriteCodec#ZSTD}, one for the process, made on first use. */
    private static final class PureJavaEncoder {
        static final PureJavaZstdFrameEncoder INSTANCE = new PureJavaZstdFrameEncoder();
    }

    final String ownerFormat;
    final List<StoreConfig> stores;
    final List<Dictionary> dictionaries;
    final StorageIo io;
    final Executor executor;
    final Executor forceExecutor;
    final List<IoListener> listeners;
    final boolean readOnly;
    final WriteCodec writeCodec;
    final int deflateLevel;
    final @Nullable ZstdFrameDecoder zstd;
    final Codecs.@Nullable ZstdEncoder zstdEncoder;
    final boolean verifyZstd;
    final int maxOpenFiles;
    final PlantedBug planted;
    final long epochBlock;
    final long truncateMin;
    /** The one refused epoch whose round {@code recoverPerFile} accepts file by file, or -1 for none. */
    final long recoverPerFileEpoch;
    final @Nullable Runnable publishHook;
    final @Nullable PrepareHook prepareHook;
    final java.util.function.LongSupplier sessionTags;
    final int compactAt;
    final int maxSessions;
    final int maxRanges;

    /** {@link Builder#prepareHookForTests}: {@code done} of the round's {@code of} files have written their root. */
    interface PrepareHook {
        void prepared(int done, int of);
    }

    private StorageConfig(Builder b) {
        ownerFormat = b.ownerFormat;
        stores = List.copyOf(b.stores);
        List<Dictionary> d = new ArrayList<>(b.dictionaries);
        for (StoreConfig s : b.stores) {
            if (s.dictionary() != null && !d.contains(s.dictionary())) {
                d.add(s.dictionary());
            }
        }
        dictionaries = List.copyOf(d);
        io = b.io;
        executor = b.executor;
        forceExecutor = b.forceExecutor != null ? b.forceExecutor : b.executor;
        listeners = List.copyOf(b.listeners);
        readOnly = b.readOnly;
        writeCodec = b.writeCodec;
        deflateLevel = b.deflateLevel;
        zstd = b.zstd;
        zstdEncoder = b.zstdEncoder != null ? b.zstdEncoder
                : b.writeCodec == WriteCodec.ZSTD ? PureJavaEncoder.INSTANCE::encode : null;
        verifyZstd = b.verifyZstd;
        maxOpenFiles = b.maxOpenFiles;
        planted = b.planted;
        epochBlock = b.epochBlock;
        truncateMin = b.truncateMin;
        recoverPerFileEpoch = b.recoverPerFileEpoch;
        publishHook = b.publishHook;
        prepareHook = b.prepareHook;
        sessionTags = b.sessionTags;
        compactAt = b.compactAt;
        maxSessions = b.maxSessions;
        maxRanges = b.maxRanges;
    }

    /**
     * Starts a configuration.
     *
     * @param ownerFormat the caller's format name, stored in a new group's manifest and reported by
     *     {@link StorageGroup#ownerFormat()} (at most 63 bytes of UTF-8; Cubature uses {@code cubature:regions})
     */
    public static Builder builder(String ownerFormat) {
        return new Builder(ownerFormat);
    }

    public static final class Builder {
        private final String ownerFormat;
        private final List<StoreConfig> stores = new ArrayList<>();
        private final List<Dictionary> dictionaries = new ArrayList<>();
        private StorageIo io = FileChannelIo.instance();
        private Executor executor = Runnable::run;
        private @Nullable Executor forceExecutor;
        private final List<IoListener> listeners = new ArrayList<>();
        private boolean readOnly;
        private WriteCodec writeCodec = WriteCodec.DEFLATE;
        private int deflateLevel = 6;
        private @Nullable ZstdFrameDecoder zstd = PURE_JAVA_ZSTD;
        private Codecs.@Nullable ZstdEncoder zstdEncoder;
        private boolean verifyZstd = true;
        private int maxOpenFiles = 256;
        private PlantedBug planted = PlantedBug.NONE;
        private long epochBlock = StorageGroup.EPOCH_BLOCK;
        private long truncateMin = RegionFile.TRUNCATE_MIN;
        private long recoverPerFileEpoch = -1;
        private @Nullable Runnable publishHook;
        private @Nullable PrepareHook prepareHook;
        private java.util.function.LongSupplier sessionTags = Builder::randomTag;
        private int compactAt = StorageGroup.COMPACT_AT;
        private int maxSessions = Format.MAX_SESSIONS;
        private int maxRanges = Format.MAX_RANGES;

        private static final java.security.SecureRandom TAGS = new java.security.SecureRandom();

        /** A random session tag, never 0 (section 6.4.1). */
        private static long randomTag() {
            long t;
            do {
                t = TAGS.nextLong();
            } while (t == 0);
            return t;
        }

        private static boolean isShutDown(Executor e) {
            return e instanceof java.util.concurrent.ExecutorService s && s.isShutdown();
        }

        private Builder(String ownerFormat) {
            this.ownerFormat = ownerFormat;
        }

        /** Adds a store, with the dictionary its new records use (null for none). */
        public Builder store(StoreSpec spec, @Nullable Dictionary dictionary) {
            for (StoreConfig s : stores) {
                if (s.spec().name().equals(spec.name())) {
                    throw new IllegalArgumentException("store " + spec.name() + " is configured twice");
                }
            }
            stores.add(new StoreConfig(spec, dictionary));
            return this;
        }

        /**
         * Supplies a copy of a dictionary (for example the jar's) to repair a missing or damaged group copy with the
         * same SHA-256. Every store's default dictionary is supplied as well.
         */
        public Builder dictionary(Dictionary dictionary) {
            dictionaries.add(dictionary);
            return this;
        }

        public Builder io(StorageIo io) {
            this.io = io;
            return this;
        }

        /**
         * The executor for compression, and for a round's forces too unless {@link #forceExecutor} names another. The
         * library starts no threads of its own; by default it runs everything on the committing thread. It follows
         * the contract of {@link #forceExecutor}.
         */
        public Builder executor(Executor executor) {
            this.executor = executor;
            return this;
        }

        /**
         * The executor for a round's file I/O: readying each writer (on the first round after an open, its recovery:
         * reading and verifying the last commit, a force, and rebuilding the allocator), and forcing every file
         * (section 6.3). Encoding stays on {@link #executor}; by default the forces run there too.
         *
         * <p>A round hands it one task per file at once and waits for all of them, so the files force concurrently
         * only as far as it runs tasks concurrently. One with a thread per task, such as
         * {@code Thread::startVirtualThread}, forces a whole round at once; a small compression pool queues the
         * forces behind each other. Virtual threads pin their carrier during a force, and the JDK adds carriers up to
         * {@code jdk.virtualThreadScheduler.maxPoolSize} (256 by default), so a round of more files queues its forces
         * past that.
         *
         * <p>The contract, for this executor and for {@link #executor}:
         *
         * <ul>
         *   <li>It runs every task it accepts. A round waits for each accepted task without a time limit and without
         *       being interruptible, holding the commit permit, so {@link StorageGroup#close} waits too. Do not
         *       {@code shutdownNow()} it, or give it a policy that discards tasks ({@code DiscardPolicy},
         *       {@code DiscardOldestPolicy}), while a round may run: stop the rounds and close the group first.
         *   <li>It refuses a task by throwing from {@code execute} ({@code RejectedExecutionException}). That fails the
         *       task's file for that round with a refusal, which does not count towards the three failures that fail
         *       a file (section 9.2). A round that starts with either executor shut down
         *       ({@link java.util.concurrent.ExecutorService#isShutdown}) fails every file at once and writes nothing.
         *   <li>It is not a bounded pool that the committing thread itself runs on: the round would wait for tasks
         *       queued behind it.
         *   <li>An interrupt that reaches one of its threads during a task fails only that task's file for the round,
         *       and does not count (section 9.3). An interrupt of the committing thread reaches no task that runs on
         *       another thread; the round goes on and the interrupt status is set again when it returns.
         * </ul>
         *
         * <p>Its threads also deliver the {@link IoListener} events of the I/O they do, concurrently with each other.
         * {@link #build} refuses an executor service that is already shut down.
         */
        public Builder forceExecutor(Executor executor) {
            this.forceExecutor = executor;
            return this;
        }

        public Builder listener(IoListener listener) {
            listeners.add(listener);
            return this;
        }

        /**
         * Accepts per-file recovery of one refused round: the last round before an unclean stop, at {@code epoch}, when
         * rolling it back is not provably safe (docs/region-storage-format.md, section 6.4.7). Each file of that round
         * keeps the root its own recovery chooses, as a 1.0 group did. Take the epoch from
         * {@link UnsafeRecoveryException#epoch()}: the switch applies to that refusal only, so a later refusal of
         * another round is refused again. Without it such an open is refused with {@link UnsafeRecoveryException},
         * which names the files, and writes nothing. It never applies to a root from the future or from another
         * session ({@link ForeignEpochException}).
         */
        public Builder recoverPerFile(long epoch) {
            if (epoch < 0) {
                throw new IllegalArgumentException("epoch " + epoch);
            }
            this.recoverPerFileEpoch = epoch;
            return this;
        }

        /** The session tags this group's writer opens take (tests only: deterministic tags). */
        Builder sessionTagsForTests(java.util.function.LongSupplier tags) {
            this.sessionTags = tags;
            return this;
        }

        /** Compacts the ranges at a writer open with more than this many (tests only; section 6.4.8). */
        Builder compactAtForTests(int ranges) {
            this.compactAt = ranges;
            return this;
        }

        /** Compacts the ranges in a session when a note would list more than this many (tests only; 6.4.8). */
        Builder maxRangesForTests(int ranges) {
            if (ranges < 1 || ranges > Format.MAX_RANGES) {
                throw new IllegalArgumentException("ranges " + ranges);
            }
            this.maxRanges = ranges;
            return this;
        }

        /** Lists at most this many sessions before a writer open scans (tests only; section 6.4.1). */
        Builder maxSessionsForTests(int sessions) {
            if (sessions < 1 || sessions > Format.MAX_SESSIONS) {
                throw new IllegalArgumentException("sessions " + sessions);
            }
            this.maxSessions = sessions;
            return this;
        }

        /** Runs after each file of a committed round is published (tests only: an {@code Error} after the commit point). */
        Builder publishHookForTests(@Nullable Runnable hook) {
            this.publishHook = hook;
            return this;
        }

        /**
         * Runs after each file of a round has written its records and its root, before any of the round's forces (tests
         * only: the power-loss simulation stops a round there).
         */
        Builder prepareHookForTests(@Nullable PrepareHook hook) {
            this.prepareHook = hook;
            return this;
        }

        /** Opens the group for reading only, under a shared lock: no repair, no epoch reservation, no rounds. */
        public Builder readOnly(boolean readOnly) {
            this.readOnly = readOnly;
            return this;
        }

        public Builder writeCodec(WriteCodec codec) {
            this.writeCodec = codec;
            return this;
        }

        /** The deflate level of codec 1, 1 to 9; 6 by default (section 8). */
        public Builder deflateLevel(int level) {
            if (level < 1 || level > 9) {
                throw new IllegalArgumentException("deflate level " + level);
            }
            this.deflateLevel = level;
            return this;
        }

        /**
         * The decoder of codec 2: by default the library's pure-Java decoder, one instance shared by the process's
         * groups. With null, codec 2 records verify but read as {@code CODEC_UNAVAILABLE}, so a group that writes
         * codec 2 cannot have null ({@link #build} refuses it). A group that writes codec 2 with another decoder checks
         * each frame with that decoder as well as with the library's, so that the group and a later one opened with
         * the default both read it.
         */
        public Builder zstdDecoder(@Nullable ZstdFrameDecoder decoder) {
            this.zstd = decoder;
            return this;
        }

        /** How many region files keep their channels open; the least recently committed are closed after a round. */
        public Builder maxOpenFiles(int max) {
            if (max < 1) {
                throw new IllegalArgumentException("maxOpenFiles " + max);
            }
            this.maxOpenFiles = max;
            return this;
        }

        /**
         * Writes codec 2 with this encoder instead of the library's (tests only: a libzstd oracle, or an encoder that
         * fails on purpose). Its frames are decode-checked as the library's are.
         */
        Builder zstdEncoderForTests(Codecs.@Nullable ZstdEncoder encoder) {
            this.zstdEncoder = encoder;
            return this;
        }

        /** Skips the decode check of codec 2 frames (tests only: frames against a dictionary no decoder can use). */
        Builder skipZstdCheckForTests() {
            this.verifyZstd = false;
            return this;
        }

        Builder plantBug(PlantedBug bug) {
            this.planted = bug;
            return this;
        }

        /** Epochs per manifest reservation (section 6.2). Smaller only in tests, so that a few rounds renew it. */
        Builder epochBlock(long n) {
            if (n < 1) {
                throw new IllegalArgumentException("epochBlock " + n);
            }
            this.epochBlock = n;
            return this;
        }

        /** The free tail a commit must leave before it truncates (section 5.4). Smaller only in tests. */
        Builder truncateMin(long bytes) {
            if (bytes < 0) {
                throw new IllegalArgumentException("truncateMin " + bytes);
            }
            this.truncateMin = bytes;
            return this;
        }

        /**
         * @throws IllegalArgumentException if {@link #executor} or {@link #forceExecutor} is an executor service that
         *     is shut down
         * @throws IllegalStateException if the group would write codec 2 ({@link WriteCodec#ZSTD}) with no codec 2
         *     decoder ({@code zstdDecoder(null)}): it could not read its own records
         */
        public StorageConfig build() {
            if (isShutDown(executor) || (forceExecutor != null && isShutDown(forceExecutor))) {
                throw new IllegalArgumentException("a group's executors must not be shut down");
            }
            if (!readOnly && zstd == null && (writeCodec == WriteCodec.ZSTD || zstdEncoder != null)) {
                throw new IllegalStateException("a group that writes codec 2 needs a codec 2 decoder to read it back:"
                        + " zstdDecoder(null) leaves it none");
            }
            return new StorageConfig(this);
        }
    }
}
