package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.Key;
import dev.orthlib.storage.ReadResult;
import dev.orthlib.storage.Round;
import dev.orthlib.storage.RoundResult;
import dev.orthlib.storage.SimFaults;
import dev.orthlib.storage.StorageConfig;
import dev.orthlib.storage.StorageGroup;
import dev.orthlib.storage.powerloss.SimGroup.FileId;
import dev.orthlib.storage.powerloss.SimGroup.Ref;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/**
 * The power-loss simulation's workload (docs/storage-powerloss-sim.md): opens a storage group in a folder on the
 * device under test, commits a deterministic sequence of rounds of cube and column records, and logs what each round
 * writes to a sidecar file kept off that device. Before and after each step it records a mark in the sidecar and, when
 * given a mark command, runs it with the mark's name, so that the harness can write the same mark into the block log.
 *
 * <p>A {@code fresh} run creates the group, and closes it cleanly and opens it again halfway through its rounds. A
 * {@code resume} or {@code reopen} run opens the group an earlier run left and rewrites it: it overwrites and deletes
 * existing keys, deletes the large column records (so that the file can shrink) and writes them again. When the earlier
 * run stopped in the middle of a round, the open decides that round (format, section 6.4.6): the run reads the round's
 * keys, checks that they are all old or all new, and records the decision in the sidecar.
 *
 * <p>{@code --stop halt} ends the run uncleanly: the process halts in its last round once every file of the round has
 * written its root, before any of the round's forces (the engine's prepare hook, so never at the force that readies or
 * creates a file). {@code --stop halt-mid} halts once the round's first file has written its root, so that the next
 * open finds the round in part and decides it aborted (format, section 6.4.6, rule 5). {@code --stop close} closes the
 * group. Nothing here needs root; tests run it on a temporary folder.
 *
 * <p>{@code --aborts} covers the aborted side within a run: the round's first region force fails in the rounds
 * {@link #ABORT_AT} of each run (an injected fsync error that forces nothing), so that the round aborts and its range
 * note is written; and the group compacts as early as it can ({@link dev.orthlib.storage.SimFaults#compactEarly}), so
 * that a session's second note compacts in the session and every writer open with a range compacts.
 *
 * <pre>
 * PowerLossWorkload --group DIR --sidecar FILE --run fresh|resume|reopen [--stop close|halt|halt-mid] [--aborts]
 *                   [--codec deflate|zstd] [--rounds N] [--seed S] [--corpus GROUP --dicts DIR] [--mark-command EXE]
 *                   [--threads N] [--fault none|no-force|no-dir-sync|free-before-durable|decide-per-file
 *                   |decide-from-cache|skip-range|drop-range-from-cache]
 * </pre>
 *
 * <p>{@code --fault} is for control runs only: it leaves out a durability step ({@link FaultIo}) or plants an engine
 * bug ({@link dev.orthlib.storage.SimFaults}), and the simulation must then report violations. The verifier plants
 * the same engine bug in its own opens.
 */
public final class PowerLossWorkload {
    /** The cube regions the workload writes: six files, created over the first rounds. */
    static final int[][] CUBE_REGIONS = {{0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, -1}, {-1, 0, 0}, {1, 1, 0}};
    /** The column regions of ordinary records. */
    static final int[][] COLUMN_REGIONS = {{0, 0}, {1, 0}, {0, -1}};
    /** The column region of the large, incompressible records. */
    static final int[] LARGE_REGION = {8, 8};
    static final int LARGE_KEYS = 6;

    /** The rounds of a run, by index, whose first region force fails under {@code --aborts}. */
    static final List<Integer> ABORT_AT = List.of(2, 4, 7);

    static final List<String> FAULTS = List.of("none", "no-force", "no-dir-sync", "free-before-durable",
            "decide-per-file", "decide-from-cache", "skip-range", "drop-range-from-cache");

    record Options(Path group, Path sidecar, String run, String codec, int rounds, long seed, @Nullable Path corpus,
            @Nullable Path dicts, @Nullable Path markCommand, int threads, String fault, String stop, boolean aborts) {
        Options {
            if (!FAULTS.contains(fault)) {
                throw new IllegalArgumentException("--fault is one of " + String.join(", ", FAULTS));
            }
            if (!List.of("close", "halt", "halt-mid").contains(stop)) {
                throw new IllegalArgumentException("--stop is close, halt or halt-mid");
            }
        }

        Options(Path group, Path sidecar, String run, String codec, int rounds, long seed, @Nullable Path corpus,
                @Nullable Path dicts, @Nullable Path markCommand, int threads, String fault) {
            this(group, sidecar, run, codec, rounds, seed, corpus, dicts, markCommand, threads, fault, "close", false);
        }

        boolean halts() {
            return !stop.equals("close");
        }
    }

    /** What {@code --stop halt} does: ends the process at once, as a kill would (tests replace it). */
    static volatile Runnable halter = () -> Runtime.getRuntime().halt(0);

    /** The round now committing: halt after this many of its roots (0: never), and whether its first force fails. */
    private static volatile int haltAfter;
    private static volatile boolean failRound;

    /** The engine's prepare hook: {@code done} of the round's {@code of} files have written their root. */
    private static void prepared(int done, int of) {
        if (failRound && done == of) {
            FaultIo.failNextRegionForce.set(true);
        }
        int h = haltAfter;
        if (h > 0 && done >= Math.min(h, of)) {
            halter.run();
        }
    }


    private PowerLossWorkload() {
    }

    public static void main(String[] args) throws Exception {
        Options o;
        try {
            o = parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println("usage: " + e.getMessage());
            System.exit(2);
            return;
        }
        run(o);
    }

    static Options parse(String[] args) {
        Map<String, String> a = Args.parse(args, "group", "sidecar", "run", "codec", "rounds", "seed", "corpus",
                "dicts", "mark-command", "threads", "fault", "stop", "aborts");
        String run = Args.required(a, "run");
        if (!List.of("fresh", "resume", "reopen").contains(run)) {
            throw new IllegalArgumentException("--run is fresh, resume or reopen");
        }
        String codec = a.getOrDefault("codec", "deflate");
        SimGroup.codec(codec);
        Path corpus = a.containsKey("corpus") ? Path.of(a.get("corpus")) : null;
        Path dicts = a.containsKey("dicts") ? Path.of(a.get("dicts")) : null;
        if (corpus != null && dicts == null) {
            throw new IllegalArgumentException("--corpus needs --dicts, the dictionaries its records are read with");
        }
        return new Options(Path.of(Args.required(a, "group")), Path.of(Args.required(a, "sidecar")), run, codec,
                Integer.parseInt(a.getOrDefault("rounds", "10")), Long.parseLong(a.getOrDefault("seed", "1")),
                corpus, dicts, a.containsKey("mark-command") ? Path.of(a.get("mark-command")) : null,
                Integer.parseInt(a.getOrDefault("threads", "4")), a.getOrDefault("fault", "none"),
                a.getOrDefault("stop", "close"), a.containsKey("aborts"));
    }

    /** Runs the workload; returns the last round it committed. */
    static int run(Options o) throws IOException, InterruptedException {
        SimGroup sim = SimGroup.withDictionaries(o.dicts()).compactingEarly(o.aborts());
        SimValues values = o.corpus() != null ? SimValues.corpus(o.corpus(), sim.cubeDict, sim.columnDict, 256)
                : SimValues.generated(o.seed());
        boolean fresh = o.run().equals("fresh");
        Map<Ref, String> state = new HashMap<>();
        int first = 1;
        Sidecar.Expectation before = null;
        if (fresh) {
            if (Files.exists(o.sidecar()) && Files.size(o.sidecar()) > 0) {
                throw new IllegalStateException("a fresh run needs a new sidecar: " + o.sidecar() + " exists");
            }
        } else {
            Sidecar.Expectation end = Sidecar.atEnd(o.sidecar());
            if (!end.dictionaries().equals(sim.dictionaryTag())) {
                throw new IllegalStateException("the sidecar was written with other dictionaries");
            }
            state.putAll(end.durable());
            first = Math.max(end.lastDone(), end.inflightRound()) + 1;
            before = end;
        }
        ExecutorService pool = Executors.newFixedThreadPool(o.threads(), r -> {
            Thread t = new Thread(r, "powerloss-workload");
            t.setDaemon(true);
            return t;
        });
        try (Sidecar.Writer sc = new Sidecar.Writer(o.sidecar())) {
            if (fresh) {
                String[] d = sim.dictionaryTag().split("\t");
                sc.line("sidecar", 1).line("dicts", d[0], d[1]).sync();
            }
            mark(o, sc, "open-begin-" + o.run());
            StorageConfig.Builder config = sim.config(pool).writeCodec(SimGroup.codec(o.codec()));
            switch (o.fault()) {
                case "no-force" -> config.io(new FaultIo(FaultIo.Fault.NO_FORCE));
                case "no-dir-sync" -> config.io(new FaultIo(FaultIo.Fault.NO_DIR_SYNC));
                default -> {
                    config.io(new FaultIo(FaultIo.Fault.NONE));
                    SimFaults.plant(config, o.fault());
                }
            }
            dev.orthlib.storage.SimFaults.onPrepared(config, PowerLossWorkload::prepared);
            StorageConfig built = config.build();
            StorageGroup g = StorageGroup.open(o.group(), built);
            sc.line("open", o.run(), o.codec(), o.fault());
            stats(sc, g, "open");
            if (before != null && before.inflight() != null) {
                // The earlier run stopped in this round; the open has decided it.
                boolean committed = decided(g, before);
                sc.line("decided", before.inflightRound(), committed ? "committed" : "aborted");
                if (committed) {
                    before.inflight().forEach((ref, v) -> {
                        if (v.equals(Sidecar.ABSENT)) {
                            state.remove(ref);
                        } else {
                            state.put(ref, v);
                        }
                    });
                }
            }
            mark(o, sc, "open-done-" + o.run());
            int last = first - 1;
            for (int i = 0; i < o.rounds(); i++) {
                int r = first + i;
                if (fresh && i == o.rounds() / 2 && i > 0) {
                    // A clean close and an open in the same run, halfway.
                    stats(sc, g, "close");
                    g.close();
                    sc.line("close", o.run() + "-mid");
                    mark(o, sc, "close-done-mid-" + o.run());
                    g = StorageGroup.open(o.group(), built);
                    sc.line("open", o.run() + "-mid", o.codec(), o.fault());
                    stats(sc, g, "open");
                    mark(o, sc, "open-done-mid-" + o.run());
                }
                Map<Ref, byte[]> changes = plan(r, i, fresh, o.seed(), values, state);
                sc.line("round", r);
                for (Map.Entry<Ref, byte[]> e : changes.entrySet()) {
                    Key k = e.getKey().key();
                    byte[] v = e.getValue();
                    if (v == null) {
                        sc.line("del", e.getKey().store(), k.x(), k.y(), k.z());
                    } else {
                        sc.line("put", e.getKey().store(), k.x(), k.y(), k.z(), v.length, Sidecar.sha256(v));
                    }
                }
                mark(o, sc, "round-begin-" + r);
                boolean lastRound = i == o.rounds() - 1;
                boolean abort = o.aborts() && !lastRound && ABORT_AT.contains(i);
                haltAfter = !lastRound || !o.halts() ? 0 : o.stop().equals("halt-mid") ? 1 : Integer.MAX_VALUE;
                failRound = abort;
                RoundResult res;
                try (Round round = g.round()) {
                    for (Map.Entry<Ref, byte[]> e : changes.entrySet()) {
                        if (e.getValue() == null) {
                            round.delete(g.store(e.getKey().store()), e.getKey().key());
                        } else {
                            round.put(g.store(e.getKey().store()), e.getKey().key(), e.getValue());
                        }
                    }
                    res = round.commit();
                } finally {
                    failRound = false;
                    FaultIo.failNextRegionForce.set(false);
                }
                if (abort && res.files().stream().noneMatch(RoundResult.FileResult::committed)) {
                    // The injected force failure aborted the round: none of it may ever read.
                    sc.line("commit", r, "aborted");
                    stats(sc, g, "abort");
                    mark(o, sc, "round-done-" + r);
                    last = r;
                    continue;
                }
                if (!res.allCommitted()) {
                    sc.line("commit", r, "failed", res).sync();
                    throw new IllegalStateException("round " + r + " did not commit: " + res);
                }
                sc.line("commit", r, "ok");
                for (Map.Entry<Ref, byte[]> e : changes.entrySet()) {
                    if (e.getValue() == null) {
                        state.remove(e.getKey());
                    } else {
                        state.put(e.getKey(), Sidecar.sha256(e.getValue()));
                    }
                }
                mark(o, sc, "round-done-" + r);
                last = r;
            }
            if (o.halts()) {
                // The round wrote no root (it can only have failed): stop uncleanly all the same.
                halter.run();
                return last;
            }
            stats(sc, g, "close");
            g.close();
            sc.line("close", o.run());
            mark(o, sc, "close-done-" + o.run());
            return last;
        } finally {
            pool.shutdownNow();
        }
    }

    /** What the group counted so far in this session: its scans (an open's, a compaction's) and its aborts. */
    private static void stats(Sidecar.Writer sc, StorageGroup g, String at) {
        StorageGroup.Counters c = g.counters();
        sc.line("stats", at, "scans=" + c.scans(), "aborted=" + c.abortedRounds(), "pending=" + c.pendingAborts(),
                "refusedRollbacks=" + c.refusedRollbacks());
    }

    /**
     * Whether the open committed the round the earlier run stopped in: its keys must read all new (committed) or all
     * old (aborted).
     */
    private static boolean decided(StorageGroup g, Sidecar.Expectation e) throws IOException {
        int fresh = 0;
        int old = 0;
        for (Map.Entry<Ref, String> c : e.inflight().entrySet()) {
            String before = e.expected(c.getKey());
            if (before.equals(c.getValue())) {
                continue;
            }
            String now = switch (g.store(c.getKey().store()).read(c.getKey().key())) {
                case ReadResult.Present p -> Sidecar.sha256(p.value());
                case ReadResult.Absent a -> Sidecar.ABSENT;
                case ReadResult.Corrupt x -> throw new IllegalStateException(c.getKey() + " is corrupt: " + x);
            };
            if (now.equals(c.getValue())) {
                fresh++;
            } else if (now.equals(before)) {
                old++;
            } else {
                throw new IllegalStateException(c.getKey() + " reads neither its old nor its new value");
            }
        }
        if (fresh > 0 && old > 0) {
            throw new IllegalStateException("round " + e.inflightRound() + " is torn after the open: " + fresh
                    + " keys new, " + old + " old");
        }
        return old == 0;
    }

    private static void mark(Options o, Sidecar.Writer sc, String name) throws IOException, InterruptedException {
        sc.line("mark", name).sync();
        if (o.markCommand() != null) {
            Process p = new ProcessBuilder(o.markCommand().toString(), name).inheritIO().start();
            int exit = p.waitFor();
            if (exit != 0) {
                throw new IOException("the mark command exited with " + exit + " for mark " + name);
            }
        }
    }

    /**
     * Round {@code r}'s changes, the {@code i}-th of its run: a delete is a null value. Deterministic in the seed,
     * the round and the state before it.
     */
    static Map<Ref, byte[]> plan(int r, int i, boolean fresh, long seed, SimValues values, Map<Ref, String> state) {
        SplittableRandom rnd = new SplittableRandom(seed * 1_000_003L + r);
        Map<FileId, List<Ref>> present = new HashMap<>();
        state.keySet().stream().sorted(java.util.Comparator.comparing(Ref::toString))
                .forEach(ref -> present.computeIfAbsent(ref.file(), f -> new ArrayList<>()).add(ref));
        Map<Ref, byte[]> out = new LinkedHashMap<>();
        // Cubes: two or three of the regions, a first round only two, so that later rounds create files too.
        int files = i == 0 && fresh ? 2 : 2 + rnd.nextInt(2);
        for (int[] reg : pick(rnd, CUBE_REGIONS, files)) {
            FileId id = new FileId("cubes", reg[0], reg[1], reg[2]);
            touch(out, rnd, id, present.getOrDefault(id, List.of()), 6 + rnd.nextInt(12), fresh, r, seed, values,
                    (x, z) -> Key.of(reg[0] * 16 + x, reg[1] * 16 + rnd.nextInt(16), reg[2] * 16 + z));
        }
        for (int[] reg : pick(rnd, COLUMN_REGIONS, 1 + rnd.nextInt(2))) {
            FileId id = new FileId("columns", reg[0], 0, reg[1]);
            touch(out, rnd, id, present.getOrDefault(id, List.of()), 4 + rnd.nextInt(7), fresh, r, seed, values,
                    (x, z) -> Key.of(reg[0] * 32 + x, reg[1] * 32 + z));
        }
        // The large records: written in a fresh run's second round; a reopen run deletes them in its second round,
        // so that most of the file is a free tail, and writes them again in its fourth.
        boolean writeLarge = fresh ? i == 1 : i == 3;
        boolean deleteLarge = !fresh && i == 1;
        for (int k = 0; k < LARGE_KEYS; k++) {
            Ref ref = new Ref("columns", Key.of(LARGE_REGION[0] * 32 + k, LARGE_REGION[1] * 32));
            if (writeLarge) {
                out.put(ref, SimValues.large(ref.key(), r, seed));
            } else if (deleteLarge && state.containsKey(ref)) {
                out.put(ref, null);
            }
        }
        return out;
    }

    private interface KeyMaker {
        Key make(int x, int z);
    }

    /**
     * Writes {@code count} keys of a file, about half of them existing keys (rewrites); in a reopen run also deletes
     * about one existing key in seven.
     */
    private static void touch(Map<Ref, byte[]> out, SplittableRandom rnd, FileId id, List<Ref> present, int count,
            boolean fresh, int r, long seed, SimValues values, KeyMaker keys) {
        int edge = id.store().equals("cubes") ? 16 : 32;
        for (int n = 0; n < count; n++) {
            Ref ref;
            if (!present.isEmpty() && rnd.nextBoolean()) {
                ref = present.get(rnd.nextInt(present.size()));
            } else {
                ref = new Ref(id.store(), keys.make(rnd.nextInt(edge), rnd.nextInt(edge)));
            }
            if (LARGE_REGION[0] == ref.file().rx() && LARGE_REGION[1] == ref.file().rz()) {
                continue;
            }
            out.put(ref, values.value(ref.store(), ref.key(), r, seed));
        }
        if (!fresh) {
            for (Ref ref : present) {
                if (!out.containsKey(ref) && rnd.nextInt(7) == 0) {
                    out.put(ref, null);
                }
            }
        }
    }

    private static List<int[]> pick(SplittableRandom rnd, int[][] from, int n) {
        List<int[]> all = new ArrayList<>(List.of(from));
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < n && !all.isEmpty(); i++) {
            out.add(all.remove(rnd.nextInt(all.size())));
        }
        return out;
    }
}
