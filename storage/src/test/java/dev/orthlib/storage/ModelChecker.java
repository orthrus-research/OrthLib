package dev.orthlib.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * The model checker over the power-loss double. It runs a script of rounds, crashes the process before every mutating
 * operation in turn, enumerates what a crash leaves (a kill, or a power loss with any subset of the dirty sectors on
 * disk, and with unsynced directory entries lost all at once or one at a time), reopens the group and checks that the
 * whole world (every region file the script wrote) is in one of the states the model allows. Rounds are atomic in
 * format 1.1 (section 6.4): every allowed world holds a round entirely or not at all. It then commits again on that
 * state, crashes again at every point, and checks again.
 *
 * <p>The model never trusts the library's account of a failed round: it may or may not reach the disk, as a whole,
 * until a later round commits. It does trust readers: what a read returns after an open (which decides the last round
 * before it returns, section 6.4.6) or after a round must survive every later crash, so the model drops every older
 * world (section 9.5: readers never see a value that is not durable). A round that commits some of its files and
 * fails others is a violation in itself. An {@link Error} thrown out of a publish, after the commit point, leaves the
 * round committed.
 *
 * <p>A script can add faults on top of the crashes: failing forces (dropping all, some or none of their sectors),
 * failing writes, truncates, creations and directory syncs, an interrupt before any operation, and an {@link Error}
 * in a publish. A step can also close the group cleanly and open it again. A script marked live must end with its last
 * round committed in full and the process lock still held.
 *
 * <p>The crash points of a script's first phase run on several threads ({@link #THREADS}), each with a checker and a
 * random source of its own; their reports are merged in crash order, so the number of threads changes nothing.
 */
final class ModelChecker {
    static final Path ROOT = Path.of("/mem");
    static final Path WORLD = ROOT.resolve("world");
    static final Path LOCK = WORLD.resolve(StorageGroup.LOCK);
    static final StoreSpec CUBES = StoreSpec.threeAxis("cubes", "cube");
    static final StoreSpec COLUMNS = StoreSpec.twoAxis("columns", "colm");
    /** Records of exactly one sector (32-byte header + 480 bytes), so a power loss can keep any one of them. */
    static final int VALUE_BYTES = 480;
    private static final int EXHAUSTIVE = 10;
    private static final long SEED = 20261219;
    /**
     * At most 8 threads and at most half the cores, so that a build does not take the whole machine; the system
     * property {@code model.threads} asks for fewer.
     */
    private static final int THREADS = Math.max(1, Math.min(Integer.getInteger("model.threads", 8),
            Math.min(8, Runtime.getRuntime().availableProcessors() / 2)));

    /**
     * The group's configuration beyond the defaults, and the I/O bug planted in the double. {@code fromV1}: the world
     * starts as the golden format 1.0 group (two stores, five files), which the first open upgrades.
     */
    record Setup(boolean dictionary, boolean columns, long epochBlock, long truncateMin, PowerLossIo.IoBug ioBug,
            boolean fromV1, UnaryOperator<StorageConfig.Builder> tweak, @Nullable World world) {
        static final Setup PLAIN = new Setup(false, false, StorageGroup.EPOCH_BLOCK, RegionFile.TRUNCATE_MIN,
                PowerLossIo.IoBug.NONE);
        static final Setup V1 = new Setup(false, true, StorageGroup.EPOCH_BLOCK, RegionFile.TRUNCATE_MIN,
                PowerLossIo.IoBug.NONE, true, b -> b, null);

        Setup(boolean dictionary, boolean columns, long epochBlock, long truncateMin, PowerLossIo.IoBug ioBug) {
            this(dictionary, columns, epochBlock, truncateMin, ioBug, false, b -> b, null);
        }

        Setup with(PowerLossIo.IoBug b) {
            return new Setup(dictionary, columns, epochBlock, truncateMin, b, fromV1, tweak, world);
        }

        /** The same, with {@code t} applied to every configuration the runs open the group with. */
        Setup tweak(UnaryOperator<StorageConfig.Builder> t) {
            UnaryOperator<StorageConfig.Builder> before = tweak;
            return new Setup(dictionary, columns, epochBlock, truncateMin, ioBug, fromV1, b -> t.apply(before.apply(b)),
                    world);
        }

        /** The same, starting from the world {@code w} builds instead of an empty one (both stores). */
        Setup from(World w) {
            return new Setup(dictionary, true, epochBlock, truncateMin, ioBug, false, tweak, w);
        }
    }

    /**
     * A world to start from: what {@code io} builds, with the keys whose values the model tracks from the start (as a
     * read-only open reads them with the setup's configuration).
     */
    record World(Callable<PowerLossIo> io, List<Key> cubes, List<Key> columns) {
    }

    /** The golden format 1.0 group's files, relative to the world folder (test resources, golden-v1/world). */
    static final List<String> GOLDEN_V1 = List.of("regions.manifest", "cubes/0.0.0.region", "cubes/1.0.0.region",
            "cubes/-1.0.-1.region", "columns/0.0.region", "columns/1.-1.region");

    /** The keys the golden group holds, by store. */
    static final List<Key> GOLDEN_CUBES = List.of(Key.of(0, 0, 0), Key.of(1, 2, 3), Key.of(16, 0, 0),
            Key.of(-1, 5, -7));
    static final List<Key> GOLDEN_COLUMNS = List.of(Key.of(0, 0), Key.of(40, -3));

    static byte[] golden(String file) throws IOException {
        try (java.io.InputStream in = ModelChecker.class.getResourceAsStream("golden-v1/world/" + file)) {
            if (in == null) {
                throw new IOException("no golden file " + file);
            }
            return in.readAllBytes();
        }
    }

    /**
     * One round: each key to its new value, or to null for a delete, in the cubes and the columns store. Or one of
     * the other kinds: a clean close and an open of the group in the same process; the disk filling up as {@code full}
     * says, for the operations {@code fullOps} names (the manifest too, when {@code manifestFull}), or getting room
     * again; or {@link StorageGroup#reviveFiles} of every dead file.
     */
    record Step(Map<Key, byte @Nullable []> changes, Map<Key, byte @Nullable []> columns, Kind kind,
            PowerLossIo.Full full, boolean manifestFull, Set<String> fullOps) {
        enum Kind {
            ROUND,
            REOPEN,
            FILL,
            REVIVE
        }

        static final Step REOPEN = new Step(Map.of(), Map.of(), Kind.REOPEN, PowerLossIo.Full.NO, false, Set.of());
        static final Step REVIVE = new Step(Map.of(), Map.of(), Kind.REVIVE, PowerLossIo.Full.NO, false, Set.of());
        static final Step ROOM = fill(PowerLossIo.Full.NO, false);

        Step(Map<Key, byte @Nullable []> changes, Map<Key, byte @Nullable []> columns) {
            this(changes, columns, Kind.ROUND, PowerLossIo.Full.NO, false, Set.of());
        }

        Step(Map<Key, byte @Nullable []> changes) {
            this(changes, Map.of());
        }

        static Step fill(PowerLossIo.Full full, boolean manifestFull) {
            return fill(full, manifestFull, Set.of("write"));
        }

        static Step fill(PowerLossIo.Full full, boolean manifestFull, Set<String> ops) {
            return new Step(Map.of(), Map.of(), Kind.FILL, full, manifestFull, ops);
        }

        boolean reopen() {
            return kind == Kind.REOPEN;
        }
    }

    /** The faults of a run, on top of the crash. Operation numbers are those of the run without faults. */
    record Faults(List<PowerLossIo.ForceFault> forces, List<PowerLossIo.FileForceFault> fileForces, Set<Integer> ops,
            int interruptAt, int publishErrorAt) {
        static final Faults NONE = new Faults(List.of(), List.of(), Set.of(), -1);

        Faults(List<PowerLossIo.ForceFault> forces, List<PowerLossIo.FileForceFault> fileForces, Set<Integer> ops,
                int interruptAt) {
            this(forces, fileForces, ops, interruptAt, -1);
        }

        /** Every force in {@code fs} fails, in the run without faults' numbering of forces. */
        static Faults forces(PowerLossIo.ForceFault... fs) {
            return new Faults(List.of(fs), List.of(), Set.of(), -1);
        }

        /**
         * The publish of number {@code n} (counting every file each round publishes, from 0) throws an {@link Error},
         * after the round's commit point; the process then ends.
         */
        static Faults publishError(int n) {
            return new Faults(List.of(), List.of(), Set.of(), -1, n);
        }

        static Faults force(PowerLossIo.@Nullable ForceFault f) {
            return f == null ? NONE : new Faults(List.of(f), List.of(), Set.of(), -1);
        }

        static Faults op(int n) {
            return new Faults(List.of(), List.of(), Set.of(n), -1);
        }

        static Faults interrupt(int n) {
            return new Faults(List.of(), List.of(), Set.of(), n);
        }

        static Faults forcesOf(PowerLossIo.FileForceFault f) {
            return new Faults(List.of(), List.of(f), Set.of(), -1);
        }

        void apply(PowerLossIo io) {
            forces.forEach(io::failForce);
            fileForces.forEach(io::failForces);
            io.failOps(ops);
            if (interruptAt >= 0) {
                io.interruptAt(interruptAt);
            }
        }
    }

    /**
     * A script. {@code from} is the first crash point of the first phase: crashes before a fault's operation run as
     * a script without it does, which other scripts cover. {@code live}: the last round must commit every file and the
     * process lock must still be held. {@code strikes}: a file whose own commit failed three rounds in a row, for any
     * reason but a recognised lack of space, must not commit again in the same process until it is revived, and then
     * one more such failure is enough (section 9.2); and a failure must be recognised as lack of space exactly when
     * the disk is full in a way the library can recognise.
     */
    record Script(String name, List<Step> first, List<Step> second, Faults faults, int from, boolean live,
            boolean strikes) {
        Script(String name, List<Step> first, List<Step> second, PowerLossIo.@Nullable ForceFault fault) {
            this(name, first, second, Faults.force(fault), 0, false, false);
        }
    }

    /** What a run found. */
    static final class Report {
        final List<String> violations = new ArrayList<>();
        long crashPoints;
        long outcomes;
        long reopens;
        /** The mutating operations of the first phase's run without crashes, of the last script run. */
        List<String> ops = List.of();

        boolean clean() {
            return violations.isEmpty();
        }

        void violation(String v) {
            if (violations.size() < 3) {
                violations.add(v);
            }
        }

        void add(Report r) {
            crashPoints += r.crashPoints;
            outcomes += r.outcomes;
            reopens += r.reopens;
            r.violations.forEach(this::violation);
            ops = r.ops;
        }

        @Override
        public String toString() {
            return crashPoints + " crash points, " + outcomes + " outcomes, " + reopens + " reopens, "
                    + violations.size() + " violations" + (violations.isEmpty() ? "" : ": " + violations);
        }
    }

    private final PlantedBug bug;
    private final StorageConfig.WriteCodec codec;
    private final int secondBranches;
    private final Setup setup;
    private final boolean wide;
    private final Random random;

    ModelChecker(PlantedBug bug, StorageConfig.WriteCodec codec, int secondBranches) {
        this(bug, codec, secondBranches, Setup.PLAIN, true);
    }

    /** {@code wide}: the first phase tries many sector subsets; otherwise as few as the second phase does. */
    ModelChecker(PlantedBug bug, StorageConfig.WriteCodec codec, int secondBranches, Setup setup, boolean wide) {
        this.bug = bug;
        this.codec = codec;
        this.secondBranches = secondBranches;
        this.setup = setup;
        this.wide = wide;
        this.random = new Random(SEED);
    }

    /**
     * The checker of one crash point of {@code s}. Its samples come from the script's name and the crash number alone:
     * the same in any order and on any thread, and different from script to script and from crash to crash.
     */
    private ModelChecker(ModelChecker c, Script s, int crash) {
        this.bug = c.bug;
        this.codec = c.codec;
        this.secondBranches = c.secondBranches;
        this.setup = c.setup;
        this.wide = c.wide;
        // Mixed first: java.util.Random's first draws from neighbouring seeds are alike.
        long key = (long) s.name().hashCode() << 32 | crash;
        this.random = new Random(new SplittableRandom(SEED ^ key).nextLong());
    }

    /** An {@link Error} out of a publish, after the round's commit point. */
    static final class PublishError extends Error {
        private static final long serialVersionUID = 1L;

        PublishError() {
            super("injected error in publish", null, false, false);
        }
    }

    /** The publish that throws in the process now running, or -1; and the publishes it has made. */
    private int publishErrorAt = -1;
    private int publishes;

    StorageConfig config(PowerLossIo io) {
        StorageConfig.Builder b = StorageConfig.builder("model:test")
                .store(CUBES, setup.dictionary() ? TestDictionaries.small() : null).io(io).writeCodec(codec)
                .plantBug(bug).epochBlock(setup.epochBlock()).truncateMin(setup.truncateMin())
                .publishHookForTests(() -> {
                    if (publishErrorAt >= 0 && publishes++ == publishErrorAt) {
                        throw new PublishError();
                    }
                });
        if (setup.columns()) {
            b.store(COLUMNS, null);
        }
        return setup.tweak().apply(b).build();
    }

    static byte[] value(int phase, int round, int key) {
        byte[] b = new byte[VALUE_BYTES];
        String id = "p" + phase + " r" + round + " k" + key + " ";
        byte[] s = id.getBytes(StandardCharsets.US_ASCII);
        for (int i = 0; i < b.length; i++) {
            b[i] = s[i % s.length];
        }
        return b;
    }

    /**
     * A value of {@code length} bytes that no codec shrinks: its id (as {@link #value}) and then seeded noise, so that
     * records are large next to the root slots and freeing them can make a file worth truncating.
     */
    static byte[] noisy(int phase, int round, int key, int length) {
        byte[] b = new byte[length];
        new Random(phase * 1_000_003L + round * 1009L + key).nextBytes(b);
        System.arraycopy(value(phase, round, key), 0, b, 0, 12);
        return b;
    }

    /** A value's id: its first 12 bytes, which differ for every phase, round and key. */
    static String show(byte @Nullable [] v) {
        if (v == null) {
            return "-";
        }
        return new String(v, 0, Math.min(12, v.length), StandardCharsets.US_ASCII).trim();
    }

    // ---------------------------------------------------------------- the model

    /**
     * World states: each region file to its state, as key to value id, with empty files left out. A round is atomic
     * (section 6.4): every allowed world either has the whole round or none of it. The allowed worlds are kept in the
     * order they arose, so that a reader's view can drop the worlds older than it.
     */
    private static final class Model {
        List<Map<Path, Map<Key, String>>> acceptable = new ArrayList<>(List.of(Map.of()));
        final Map<Path, Set<Key>> keys = new LinkedHashMap<>();
        final Map<Path, String> storeOf = new LinkedHashMap<>();
        /** The round in flight applied to each acceptable world, index for index; empty between rounds. */
        List<Map<Path, Map<Key, String>>> inflight = new ArrayList<>();

        Model copy() {
            Model m = new Model();
            m.acceptable = new ArrayList<>(acceptable);
            keys.forEach((k, v) -> m.keys.put(k, new LinkedHashSet<>(v)));
            m.storeOf.putAll(storeOf);
            m.inflight = new ArrayList<>(inflight);
            return m;
        }

        void begin(StorageGroup g, Step step) {
            Map<Path, Map<Key, byte @Nullable []>> byFile = new LinkedHashMap<>();
            group(g.store(CUBES.name()), step.changes(), byFile);
            if (!step.columns().isEmpty()) {
                group(g.store(COLUMNS.name()), step.columns(), byFile);
            }
            inflight = new ArrayList<>();
            for (Map<Path, Map<Key, String>> w : acceptable) {
                Map<Path, Map<Key, String>> next = new LinkedHashMap<>(w);
                for (Map.Entry<Path, Map<Key, byte @Nullable []>> e : byFile.entrySet()) {
                    Map<Key, String> f = new TreeMap<>(ModelChecker::compareKeys);
                    f.putAll(w.getOrDefault(e.getKey(), Map.of()));
                    for (Map.Entry<Key, byte @Nullable []> c : e.getValue().entrySet()) {
                        if (c.getValue() == null) {
                            f.remove(c.getKey());
                        } else {
                            f.put(c.getKey(), show(c.getValue()));
                        }
                    }
                    if (f.isEmpty()) {
                        next.remove(e.getKey());
                    } else {
                        next.put(e.getKey(), Map.copyOf(f));
                    }
                }
                inflight.add(Map.copyOf(next));
            }
        }

        void track(Store store, Key k) {
            Path f = store.fileOf(k);
            keys.computeIfAbsent(f, x -> new LinkedHashSet<>()).add(k);
            storeOf.put(f, store.spec().name());
        }

        private void group(Store store, Map<Key, byte @Nullable []> changes,
                Map<Path, Map<Key, byte @Nullable []>> byFile) {
            for (Map.Entry<Key, byte @Nullable []> e : changes.entrySet()) {
                Path f = store.fileOf(e.getKey());
                byFile.computeIfAbsent(f, k -> new LinkedHashMap<>()).put(e.getKey(), e.getValue());
                keys.computeIfAbsent(f, k -> new LinkedHashSet<>()).add(e.getKey());
                storeOf.put(f, store.spec().name());
            }
        }

        /**
         * The round ended. Committed in full: the world read back must be the round applied to an allowed world, and
         * it is the only one allowed from now on. Failed in full: readers must still see a world from before the
         * round, and the round stays undecided (on disk it may or may not be) until a later round commits. Committed
         * in part: a violation of round atomicity.
         */
        void end(RoundResult r, StorageGroup g, Report report, String where) throws IOException {
            if (r.files().isEmpty()) {
                inflight = new ArrayList<>();
                return;
            }
            long committed = r.files().stream().filter(RoundResult.FileResult::committed).count();
            if (committed != 0 && committed != r.files().size()) {
                report.violation(where + ": the round committed " + committed + " of its " + r.files().size()
                        + " files");
                crashed();
                return;
            }
            Map<Path, Map<Key, String>> now = read(g, report, where + (committed != 0 ? " after commit" : " after "
                    + "a failed round"));
            if (committed != 0) {
                if (now != null && !inflight.contains(now)) {
                    report.violation(where + ": the committed round reads " + now + ", not one of " + inflight);
                }
                acceptable = new ArrayList<>(List.of(now != null ? now : Map.of()));
                inflight = new ArrayList<>();
                return;
            }
            int i = now == null ? 0 : acceptable.indexOf(now);
            if (i < 0) {
                report.violation(where + ": after a failed round a reader sees " + now + ", allowed " + acceptable);
                i = 0;
            }
            List<Map<Path, Map<Key, String>>> next = new ArrayList<>(acceptable.subList(i, acceptable.size()));
            for (Map<Path, Map<Key, String>> w : inflight.subList(i, inflight.size())) {
                if (!next.contains(w)) {
                    next.add(w);
                }
            }
            acceptable = next;
            inflight = new ArrayList<>();
        }

        /** An {@link Error} after the round's commit point: the round is committed, whatever the process does next. */
        void committedByError() {
            List<Map<Path, Map<Key, String>>> next = new ArrayList<>();
            for (Map<Path, Map<Key, String>> w : inflight) {
                if (!next.contains(w)) {
                    next.add(w);
                }
            }
            acceptable = next;
            inflight = new ArrayList<>();
        }

        /**
         * A reader's view after an open or between rounds: it must be an allowed world, and no older world may come
         * back after a crash (section 9.5: readers never see what is not durable; section 6.4.7: an open decides
         * before it returns).
         */
        void observe(StorageGroup g, Report report, String where) throws IOException {
            Map<Path, Map<Key, String>> now = read(g, report, where + " reader");
            if (now == null) {
                return;
            }
            int i = acceptable.indexOf(now);
            if (i < 0) {
                report.violation(where + ": a reader sees " + now + ", allowed " + acceptable);
                return;
            }
            acceptable = new ArrayList<>(acceptable.subList(i, acceptable.size()));
        }

        /** A crash in the middle of a round: it may or may not be on disk, but only as a whole. */
        void crashed() {
            for (Map<Path, Map<Key, String>> w : inflight) {
                if (!acceptable.contains(w)) {
                    acceptable.add(w);
                }
            }
            inflight = new ArrayList<>();
        }

        @Nullable Map<Path, Map<Key, String>> read(StorageGroup g, Report report, String where) throws IOException {
            Map<Path, Map<Key, String>> world = new LinkedHashMap<>();
            for (Map.Entry<Path, Set<Key>> e : keys.entrySet()) {
                Store store = g.store(storeOf.get(e.getKey()));
                Map<Key, String> s = new TreeMap<>(ModelChecker::compareKeys);
                for (Key k : e.getValue()) {
                    ReadResult r = store.read(k);
                    switch (r) {
                        case ReadResult.Present p -> s.put(k, show(p.value()));
                        case ReadResult.Absent a -> {
                        }
                        case ReadResult.Corrupt c -> {
                            report.violation(where + ": " + e.getKey().getFileName() + " key " + k + " is corrupt: "
                                    + c.detail());
                            return null;
                        }
                    }
                }
                if (!s.isEmpty()) {
                    world.put(e.getKey(), Map.copyOf(s));
                }
            }
            return Map.copyOf(world);
        }
    }

    static int compareKeys(Key a, Key b) {
        int c = Integer.compare(a.x(), b.x());
        if (c == 0) {
            c = Integer.compare(a.y(), b.y());
        }
        return c != 0 ? c : Integer.compare(a.z(), b.z());
    }

    // ---------------------------------------------------------------- running

    /**
     * Runs the steps in a new process on {@code io}; returns normally at the end or throws {@link PowerLossIo.Crash}.
     * The caller of a round clears an interrupt after it, as a game's commit thread would; the interrupt status never
     * leaks out of here.
     */
    private void runSteps(PowerLossIo io, Script s, List<Step> steps, boolean live, Model m, Report report,
            String where) throws IOException {
        runSteps(io, s, steps, live, Faults.NONE, m, report, where);
    }

    private void runSteps(PowerLossIo io, Script s, List<Step> steps, boolean live, Faults faults, Model m,
            Report report, String where) throws IOException {
        publishErrorAt = faults.publishErrorAt();
        publishes = 0;
        try {
            runSteps(io, s, steps, live && s.live(), s.strikes(), m, report, where);
        } finally {
            Thread.interrupted();
            publishErrorAt = -1;
        }
    }

    private void runSteps(PowerLossIo io, Script s, List<Step> steps, boolean live, boolean strikes, Model m,
            Report report, String where) throws IOException {
        StorageGroup g;
        try {
            g = StorageGroup.open(WORLD, config(io));
        } catch (IOException e) {
            return; // an injected failure while opening: the process gives up
        }
        // An open decides the last round before it returns (section 6.4.6): what it reads must last.
        m.observe(g, report, where + " open");
        Map<Path, Integer> failedInARow = new HashMap<>();
        PowerLossIo.Full full = PowerLossIo.Full.NO;
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            String w = where + " step " + i;
            if (step.kind() == Step.Kind.FILL) {
                io.fill(step.full(), step.manifestFull(), step.fullOps());
                full = step.full();
                continue;
            }
            if (step.kind() == Step.Kind.REVIVE) {
                Set<Path> dead = g.deadFiles();
                Set<Path> revived;
                try {
                    revived = g.reviveFiles(dead);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                if (!revived.equals(dead)) {
                    report.violation(w + ": revived " + revived + " of the dead files " + dead);
                }
                if (!g.deadFiles().isEmpty()) {
                    report.violation(w + ": still dead after the revive: " + g.deadFiles());
                }
                for (Path p : revived) {
                    // On probation: one more failure that counts makes it dead again.
                    failedInARow.put(p, RegionFile.FAILURE_LIMIT - 1);
                }
                continue;
            }
            if (step.reopen()) {
                g.close(); // a clean close that fails leaves the group unclean, and the open scans it
                try {
                    g = StorageGroup.open(WORLD, config(io));
                } catch (IOException e) {
                    return;
                }
                m.observe(g, report, w + " reopen");
                continue;
            }
            m.begin(g, step);
            RoundResult r;
            try (Round round = round(g)) {
                for (Map.Entry<Key, byte @Nullable []> c : step.changes().entrySet()) {
                    change(round, g.store(CUBES.name()), c.getKey(), c.getValue());
                }
                for (Map.Entry<Key, byte @Nullable []> c : step.columns().entrySet()) {
                    change(round, g.store(COLUMNS.name()), c.getKey(), c.getValue());
                }
                try {
                    r = round.commit();
                } catch (PublishError e) {
                    m.committedByError();
                    throw e;
                }
            }
            Thread.interrupted();
            m.end(r, g, report, w);
            for (RoundResult.FileResult f : r.files()) {
                if (f.committed()) {
                    if (strikes && failedInARow.getOrDefault(f.file(), 0) >= RegionFile.FAILURE_LIMIT) {
                        report.violation(w + ": " + f.file().getFileName() + " committed after failing three rounds "
                                + "in a row");
                    }
                    failedInARow.remove(f.file());
                } else if (own(f.failure())) {
                    boolean noSpace = f.failure() instanceof OutOfSpaceException;
                    boolean recognisable = full == PowerLossIo.Full.TEXT || full == PowerLossIo.Full.FREE_SPACE;
                    if (strikes && noSpace != recognisable) {
                        report.violation(w + ": " + f.file().getFileName() + " failed with " + f.failure()
                                + " while the disk is " + full);
                    }
                    // The model counts what the library is meant to count. Under NO_SPACE_COUNTS it follows the bug,
                    // so that its strike rule stays quiet there: the live check (the last round must commit) is what
                    // finds that bug.
                    if (!noSpace || bug == PlantedBug.NO_SPACE_COUNTS) {
                        failedInARow.merge(f.file(), 1, Integer::sum);
                    }
                }
                if (live && i == steps.size() - 1 && !f.committed()) {
                    report.violation(w + ": the last round did not commit " + f.file().getFileName() + ": "
                            + f.failure());
                }
            }
        }
        if (live && !io.locked(LOCK)) {
            report.violation(where + ": the writer no longer holds the process lock");
        }
    }

    /**
     * Whether a failure is the file's own, of the kind that may count towards the three (section 9.2): not the
     * round's abort for another file, not a refusal before anything was written, and not an interrupt.
     */
    private static boolean own(@Nullable Throwable t) {
        return t != null && !(t instanceof RoundAbortedException) && !(t instanceof RoundRefusedException)
                && !(t instanceof FileFailedException) && !(t instanceof ExecutorRefusedException)
                && !Interrupts.caused(t);
    }

    /** A round; an interrupt left from an operation is cleared by this caller, which goes on. */
    private static Round round(StorageGroup g) {
        try {
            return g.round();
        } catch (InterruptedException e) {
            try {
                return g.round();
            } catch (InterruptedException again) {
                throw new AssertionError(again);
            }
        }
    }

    private static void change(Round round, Store store, Key k, byte @Nullable [] v) throws IOException {
        if (v == null) {
            round.delete(store, k);
        } else {
            round.put(store, k, v);
        }
    }

    /** Opens the group on a post-crash state and checks every file against the model. */
    private void check(PowerLossIo state, Model m, Report report, String where) {
        report.reopens++;
        try {
            StorageGroup g = StorageGroup.open(WORLD, config(state));
            Map<Path, Map<Key, String>> now = m.read(g, report, where);
            if (now != null && !m.acceptable.contains(now)) {
                report.violation(where + ": reads " + now + ", allowed " + m.acceptable);
            }
            g.close();
        } catch (IOException | RuntimeException e) {
            report.violation(where + ": reopen failed: " + e);
        }
    }

    /**
     * The states a crash of {@code io} can leave, with labels: the kill, and power losses with subsets of the dirty
     * sectors: every subset when there are few, otherwise none, all, every prefix, every single sector, all but one
     * and a seeded sample ({@code wide}), or none, all, all but one and a small sample. For none and all, also with
     * every unsynced directory entry lost, and with each one lost alone.
     */
    private List<Map.Entry<String, PowerLossIo>> outcomes(PowerLossIo io, boolean wide) {
        List<Map.Entry<String, PowerLossIo>> out = new ArrayList<>();
        out.add(Map.entry("kill", io.afterKill()));
        int d = io.dirtySectors();
        List<BitSet> subsets = new ArrayList<>();
        BitSet every = new BitSet();
        every.set(0, d);
        if (d <= (wide ? EXHAUSTIVE : 8)) {
            for (int bits = 0; bits < 1 << d; bits++) {
                subsets.add(BitSet.valueOf(new long[] {bits}));
            }
        } else {
            subsets.add(new BitSet());
            subsets.add(every);
            for (int i = 0; i < d; i++) {
                BitSet allBut = (BitSet) every.clone();
                allBut.clear(i);
                subsets.add(allBut);
                if (wide) {
                    BitSet prefix = new BitSet();
                    prefix.set(0, i);
                    subsets.add(prefix);
                    BitSet one = new BitSet();
                    one.set(i);
                    subsets.add(one);
                }
            }
            for (int k = 0; k < (wide ? 48 : 4); k++) {
                BitSet r = new BitSet();
                for (int i = 0; i < d; i++) {
                    if (random.nextBoolean()) {
                        r.set(i);
                    }
                }
                subsets.add(r);
            }
        }
        List<Path> unsynced = io.unsyncedEntries();
        for (BitSet s : subsets) {
            out.add(Map.entry("power loss " + s + " of " + d, io.afterPowerLoss(s, true)));
            if (s.isEmpty() || s.equals(every)) {
                out.add(Map.entry("power loss " + s + " of " + d + ", unsynced entries lost",
                        io.afterPowerLoss(s, false)));
                if (unsynced.size() > 1) {
                    for (Path p : unsynced) {
                        out.add(Map.entry("power loss " + s + " of " + d + ", the entry of " + p + " lost",
                                io.afterPowerLoss(s, q -> !q.equals(p))));
                    }
                }
            }
        }
        return out;
    }

    private PowerLossIo fresh() throws IOException {
        if (setup.world() != null) {
            try {
                // The world is the starting state on disk: what its making left in the cache is made durable first.
                PowerLossIo made = setup.world().io().call();
                BitSet all = new BitSet();
                all.set(0, made.dirtySectors());
                PowerLossIo w = made.afterPowerLoss(all, true);
                w.plant(setup.ioBug());
                return w;
            } catch (IOException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
        PowerLossIo io = new PowerLossIo().withDirectory(ROOT).withDirectory(WORLD);
        if (setup.fromV1()) {
            io.withDirectory(WORLD.resolve(CUBES.name())).withDirectory(WORLD.resolve(COLUMNS.name()));
            for (String f : GOLDEN_V1) {
                io.withFile(WORLD.resolve(f), golden(f));
            }
        }
        io.plant(setup.ioBug());
        return io;
    }

    /** The model of a new run: an empty world, or the golden group's world as the library reads it. */
    private Model start(PowerLossIo base) throws IOException {
        Model m = new Model();
        if (!setup.fromV1() && setup.world() == null) {
            return m;
        }
        List<Key> cubes = setup.world() != null ? setup.world().cubes() : GOLDEN_CUBES;
        List<Key> columns = setup.world() != null ? setup.world().columns() : GOLDEN_COLUMNS;
        StorageConfig ro = setup.tweak().apply(StorageConfig.builder("model:test").store(CUBES, null)
                .store(COLUMNS, null).io(base.copy())).readOnly(true).build();
        try (StorageGroup g = StorageGroup.open(WORLD, ro)) {
            for (Key k : cubes) {
                m.track(g.store(CUBES.name()), k);
            }
            for (Key k : columns) {
                m.track(g.store(COLUMNS.name()), k);
            }
            Report r = new Report();
            Map<Path, Map<Key, String>> w = m.read(g, r, "golden");
            if (w == null || !r.clean() || w.isEmpty()) {
                throw new IOException("the golden group does not read: " + r);
            }
            m.acceptable = new ArrayList<>(List.of(w));
        }
        return m;
    }

    /** The mutating operations of a crash-free run of the steps on a copy of {@code base}. */
    private List<String> dryRun(PowerLossIo base, Script s, List<Step> steps, Faults faults, Model m)
            throws IOException {
        PowerLossIo io = base.copy();
        faults.apply(io);
        try {
            runSteps(io, s, steps, false, faults, m.copy(), new Report(), "dry run");
        } catch (PublishError e) {
            // the process ends there
        }
        return io.ops();
    }

    /** The mutating operations of the script's first phase, without faults or crashes. */
    List<String> operations(Script s) throws IOException {
        PowerLossIo base = fresh();
        return dryRun(base, s, s.first(), Faults.NONE, start(base));
    }

    /** The mutating operations of the script's first phase with its faults, without crashes. */
    List<String> operationsWithFaults(Script s) throws IOException {
        PowerLossIo base = fresh();
        return dryRun(base, s, s.first(), s.faults(), start(base));
    }

    Report run(Script s) throws IOException {
        Report report = new Report();
        PowerLossIo base = fresh();
        Model empty = start(base);
        List<String> ops = dryRun(base, s, s.first(), Faults.NONE, empty);
        int n = dryRun(base, s, s.first(), s.faults(), empty).size();
        List<Future<Report>> parts = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            // The run with the faults and no crash, then a crash before every operation from the first fault on.
            parts.add(submit(pool, base, s, Integer.MAX_VALUE, empty));
            for (int k = s.from(); k <= n; k++) {
                parts.add(submit(pool, base, s, k, empty));
            }
        }
        for (Future<Report> part : parts) {
            report.add(result(part));
        }
        report.ops = ops;
        return report;
    }

    /** One crash point on the pool. {@code base} and {@code empty} are shared: a run only copies them. */
    private Future<Report> submit(ExecutorService pool, PowerLossIo base, Script s, int crash, Model empty) {
        return pool.submit(() -> {
            Report report = new Report();
            new ModelChecker(this, s, crash).runOnce(base, s, crash, empty, report);
            return report;
        });
    }

    /** A crash point's report; what its run threw fails the script. */
    private static Report result(Future<Report> part) {
        try {
            return part.get();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        } catch (ExecutionException e) {
            throw new AssertionError(e.getCause());
        }
    }

    private void runOnce(PowerLossIo base, Script s, int crash, Model empty, Report report) throws IOException {
        PowerLossIo io = base.copy();
        s.faults().apply(io);
        io.crashAt(crash);
        Model m = empty.copy();
        String where = s.name() + (crash == Integer.MAX_VALUE ? " without a crash" : " crash 1 before op " + crash);
        boolean crashed = false;
        try {
            runSteps(io, s, s.first(), true, s.faults(), m, report, where);
        } catch (PowerLossIo.Crash c) {
            m.crashed();
            crashed = true;
        } catch (PublishError e) {
            crashed = true; // the process ends; the model already holds the round as committed
        }
        if (!crashed && crash != Integer.MAX_VALUE) {
            return; // past the end of the run: the same as the run without a crash
        }
        report.crashPoints++;
        List<Map.Entry<String, PowerLossIo>> first = outcomes(io, wide);
        int branch = 0;
        for (Map.Entry<String, PowerLossIo> o : first) {
            report.outcomes++;
            check(o.getValue().copy(), m, report, where + ", " + o.getKey());
            // The second phase from a few of these states: the kill, the extremes and a sample.
            boolean take = branch < secondBranches || o.getKey().equals("kill") && secondBranches > 0;
            branch++;
            if (!take || s.second().isEmpty()) {
                continue;
            }
            second(o.getValue(), m, s, report, where + ", " + o.getKey());
        }
    }

    private void second(PowerLossIo state, Model m, Script s, Report report, String where) throws IOException {
        int n = dryRun(state, s, s.second(), Faults.NONE, m).size();
        for (int k = 0; k <= n; k++) {
            PowerLossIo io = state.copy();
            io.crashAt(k);
            Model m2 = m.copy();
            String w = where + "; crash 2 before op " + k;
            try {
                runSteps(io, s, s.second(), false, m2, report, w);
            } catch (PowerLossIo.Crash c) {
                m2.crashed();
            }
            report.crashPoints++;
            for (Map.Entry<String, PowerLossIo> o : outcomes(io, false)) {
                report.outcomes++;
                check(o.getValue(), m2, report, w + ", " + o.getKey());
            }
        }
    }
}
