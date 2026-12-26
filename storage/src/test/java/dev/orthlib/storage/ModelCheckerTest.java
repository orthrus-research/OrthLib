package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The power-loss model checker over every crash point of 2-commit and 3-commit scripts, with and without a failed
 * fsync that drops its pages, with every other operation failing or interrupted in turn, with forces of one file
 * failing two and three times in a row, and on a group that reaches truncation, an absent page, a dictionary, two
 * stores and epoch-block renewal. It must pass on the engine as it is, and must find each planted bug.
 */
class ModelCheckerTest {
    /** Four keys in two bricks of region (0, 0, 0), and one key in region (1, 0, 0). */
    static final List<Key> KEYS = List.of(Key.of(0, 0, 0), Key.of(1, 0, 0), Key.of(0, 1, 0), Key.of(5, 5, 5),
            Key.of(16, 0, 0));
    /** Two columns in two regions of the second store. */
    static final List<Key> COLUMN_KEYS = List.of(Key.of(0, 0), Key.of(40, 0));

    static ModelChecker.Step all(int phase, int round) {
        Map<Key, byte @Nullable []> m = new LinkedHashMap<>();
        for (int i = 0; i < KEYS.size(); i++) {
            m.put(KEYS.get(i), ModelChecker.value(phase, round, i));
        }
        return new ModelChecker.Step(m);
    }

    static ModelChecker.Step withDelete(int phase, int round) {
        Map<Key, byte @Nullable []> m = new LinkedHashMap<>(all(phase, round).changes());
        m.put(KEYS.get(1), null);
        return new ModelChecker.Step(m);
    }

    static ModelChecker.Script twoCommits() {
        return new ModelChecker.Script("2-commit", List.of(all(1, 1), all(1, 2)), List.of(all(2, 1)), null);
    }

    static ModelChecker.Script threeCommits() {
        return new ModelChecker.Script("3-commit", List.of(all(1, 1), all(1, 2), withDelete(1, 3)),
                List.of(all(2, 1), all(2, 2)), null);
    }

    static List<ModelChecker.Step> fourRounds() {
        return List.of(all(1, 1), all(1, 2), all(1, 3), all(1, 4));
    }

    /** A 4-round script whose force number {@code force} fails, after which the script goes on and retries. */
    static ModelChecker.Script failedForce(int force, PowerLossIo.Drop drop) {
        return new ModelChecker.Script("4-round, force " + force + " fails (" + drop + ")", fourRounds(),
                List.of(all(2, 1)), new PowerLossIo.ForceFault(force, drop));
    }

    /** The 4-round script and a fifth round that must commit, with faults from operation {@code from} on. */
    static ModelChecker.Script live(String name, ModelChecker.Faults faults, int from) {
        List<ModelChecker.Step> steps = new ArrayList<>(fourRounds());
        steps.add(all(9, 1));
        return new ModelChecker.Script(name, steps, List.of(all(2, 1)), faults, from, true, false);
    }

    /** The mutating operations of the 4-round script, without faults or crashes. */
    static List<String> operations() throws IOException {
        return operations(ModelChecker.Setup.PLAIN);
    }

    static List<String> operations(ModelChecker.Setup setup) throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 0, setup, false);
        return c.operations(new ModelChecker.Script("4-round", fourRounds(), List.of(), null));
    }

    /** An epoch block of two, so that the rounds renew the reservation in the manifest. */
    static final ModelChecker.Setup RENEWING = new ModelChecker.Setup(false, false, 2, RegionFile.TRUNCATE_MIN,
            PowerLossIo.IoBug.NONE);

    static int forces() throws IOException {
        return (int) operations().stream().filter(o -> o.startsWith("force ")).count();
    }

    static List<ModelChecker.Script> faultScripts(PowerLossIo.Drop... drops) throws IOException {
        List<ModelChecker.Script> out = new ArrayList<>();
        int n = forces();
        for (int f = 0; f < n; f++) {
            for (PowerLossIo.Drop d : drops) {
                out.add(failedForce(f, d));
            }
        }
        return out;
    }

    private static ModelChecker.Report run(ModelChecker c, List<ModelChecker.Script> s, boolean stopAtFirst)
            throws IOException {
        ModelChecker.Report total = new ModelChecker.Report();
        for (ModelChecker.Script script : s) {
            total.add(c.run(script));
            if (stopAtFirst && !total.clean()) {
                break;
            }
        }
        return total;
    }

    private static ModelChecker.Report run(PlantedBug bug, StorageConfig.WriteCodec codec, List<ModelChecker.Script> s,
            boolean stopAtFirst) throws IOException {
        return run(new ModelChecker(bug, codec, 4), s, stopAtFirst);
    }

    /** A checker for the many-script sweeps: a narrow first phase and one branch into the second. */
    private static ModelChecker narrow(ModelChecker.Setup setup) {
        return new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 1, setup, false);
    }

    @ParameterizedTest
    @EnumSource(StorageConfig.WriteCodec.class)
    void everyCrashPointKeepsOldOrNew(StorageConfig.WriteCodec codec) throws IOException {
        ModelChecker.Report r = run(PlantedBug.NONE, codec, List.of(twoCommits(), threeCommits()), false);
        System.out.println("model check, " + codec + ": " + r);
        assertTrue(r.clean(), r.toString());
        assertTrue(r.crashPoints > 100, r.toString());
    }

    @Test
    void failedFsyncsKeepOldOrNew() throws IOException {
        ModelChecker.Report r = run(PlantedBug.NONE, StorageConfig.WriteCodec.STORED,
                faultScripts(PowerLossIo.Drop.NONE, PowerLossIo.Drop.ALL), false);
        System.out.println("model check, failed fsyncs: " + r);
        assertTrue(r.clean(), r.toString());
        ModelChecker.Report some = run(narrow(ModelChecker.Setup.PLAIN), faultScripts(PowerLossIo.Drop.SOME), false);
        System.out.println("model check, failed fsyncs that keep some sectors: " + some);
        assertTrue(some.clean(), some.toString());
    }

    /** Every write, truncate, creation and folder sync of the script fails in turn; a later round must commit. */
    @Test
    void failedOperationsKeepOldOrNewAndLaterRoundsCommit() throws IOException {
        List<String> ops = operations();
        List<ModelChecker.Script> scripts = new ArrayList<>();
        Set<String> kinds = new LinkedHashSet<>();
        for (int i = 0; i < ops.size(); i++) {
            String kind = ops.get(i).substring(0, ops.get(i).indexOf(' '));
            if (!kind.equals("force")) {
                kinds.add(kind);
                scripts.add(live("4-round, " + ops.get(i) + " (op " + i + ") fails", ModelChecker.Faults.op(i), i));
            }
        }
        ModelChecker.Report r = run(narrow(ModelChecker.Setup.PLAIN), scripts, false);
        System.out.println("model check, " + scripts.size() + " failed operations " + kinds + ": " + r);
        assertTrue(kinds.containsAll(List.of("write", "create", "mkdir", "sync")), kinds.toString());
        assertTrue(r.clean(), r.toString());
    }

    /**
     * Two and three forces of one file fail in a row: the commit's own, then the forces that would make the
     * recovered root durable. Readers must never see the failed commit before it is durable, and a file that failed
     * three rounds in a row must not commit again in that process.
     */
    @Test
    void forcesFailingInARowKeepReadersOnDurableState() throws IOException {
        List<String> ops = operations();
        Map<Path, Integer> forcesOf = new LinkedHashMap<>();
        for (String o : ops) {
            if (o.startsWith("force ")) {
                forcesOf.merge(Path.of(o.substring(6)), 1, Integer::sum);
            }
        }
        List<ModelChecker.Script> scripts = new ArrayList<>();
        for (Map.Entry<Path, Integer> e : forcesOf.entrySet()) {
            for (int from = 0; from < e.getValue(); from++) {
                for (int count = 2; count <= 3; count++) {
                    PowerLossIo.FileForceFault f = new PowerLossIo.FileForceFault(e.getKey(), from, count,
                            PowerLossIo.Drop.NONE);
                    scripts.add(new ModelChecker.Script("4-round, " + count + " forces of "
                            + e.getKey().getFileName() + " fail from its force " + from, fourRounds(),
                            List.of(all(2, 1)), ModelChecker.Faults.forcesOf(f), 0, false, true));
                }
            }
        }
        ModelChecker.Report r = run(narrow(ModelChecker.Setup.PLAIN), scripts, false);
        System.out.println("model check, " + scripts.size() + " runs of forces failing in a row: " + r);
        assertTrue(r.clean(), r.toString());
    }

    /**
     * The thread is interrupted before each operation in turn (the channel it uses closes, dropping the file's
     * locks): every crash still keeps old or new, the writer keeps the process lock, and a later round commits. The
     * epoch block is two rounds, so that interrupts also land in the manifest writes that renew it.
     */
    @Test
    void interruptsKeepTheLockAndLaterRoundsCommit() throws IOException {
        List<String> ops = operations(RENEWING);
        List<ModelChecker.Script> scripts = new ArrayList<>();
        for (int i = 0; i < ops.size(); i++) {
            scripts.add(live("4-round, interrupted before " + ops.get(i) + " (op " + i + ")",
                    ModelChecker.Faults.interrupt(i), i));
        }
        ModelChecker.Report r = run(narrow(RENEWING), scripts, false);
        System.out.println("model check, " + scripts.size() + " interrupts: " + r);
        assertTrue(ops.stream().filter(o -> o.startsWith("write ") && o.endsWith(StorageGroup.MANIFEST)).count() >= 3,
                ops.toString());
        assertTrue(r.clean(), r.toString());
    }

    /** A dictionary store with codec 1, a second store, an epoch block of two and truncation at any size. */
    static final ModelChecker.Setup MIXED = new ModelChecker.Setup(true, true, 2, 0, PowerLossIo.IoBug.NONE);

    /**
     * A round of the mixed script: patterned values (which codec 1 and the dictionary shrink) in the cubes, and
     * incompressible ones of 3000 bytes in the columns, so that deleting a column frees most of its file.
     */
    static ModelChecker.Step mixed(int phase, int round, boolean deletes) {
        Map<Key, byte @Nullable []> cubes = new LinkedHashMap<>(all(phase, round).changes());
        Map<Key, byte @Nullable []> columns = new LinkedHashMap<>();
        for (int i = 0; i < COLUMN_KEYS.size(); i++) {
            columns.put(COLUMN_KEYS.get(i), ModelChecker.noisy(phase, round, 10 + i, 3000));
        }
        if (deletes) {
            // The whole brick of (5, 5, 5) goes, so its index page becomes absent, and so do most of the records.
            cubes.put(KEYS.get(1), null);
            cubes.put(KEYS.get(2), null);
            cubes.put(KEYS.get(3), null);
            columns.put(COLUMN_KEYS.get(1), null);
        }
        return new ModelChecker.Step(cubes, columns);
    }

    static ModelChecker.Script mixedScript() {
        return new ModelChecker.Script("mixed", List.of(mixed(1, 1, false), mixed(1, 2, false), mixed(1, 3, true),
                mixed(1, 4, true)), List.of(mixed(2, 1, false)), null);
    }

    @Test
    void truncationAbsentPagesDictionariesStoresAndEpochRenewalKeepOldOrNew() throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.DEFLATE, 4, MIXED, true);
        ModelChecker.Report r = c.run(mixedScript());
        List<String> ops = r.ops;
        long manifestWrites = ops.stream().filter(o -> o.startsWith("write ") && o.endsWith(StorageGroup.MANIFEST))
                .count();
        System.out.println("model check, mixed: " + r + "; " + manifestWrites + " manifest writes");
        assertTrue(ops.stream().anyMatch(o -> o.startsWith("truncate ") && o.endsWith(".region")), ops.toString());
        assertTrue(ops.stream().anyMatch(o -> o.contains(StorageGroup.DICTS)), ops.toString());
        assertTrue(ops.stream().anyMatch(o -> o.contains("/columns/")), ops.toString());
        assertTrue(manifestWrites >= 3, "the epoch block was never renewed: " + ops);
        assertTrue(r.clean(), r.toString());
        ModelChecker n = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.DEFLATE, 0, MIXED, false);
        List<ModelChecker.Script> faults = new ArrayList<>();
        int forces = (int) ops.stream().filter(o -> o.startsWith("force ")).count();
        for (int f = 0; f < forces; f++) {
            faults.add(new ModelChecker.Script("mixed, force " + f + " fails", mixedScript().first(),
                    mixedScript().second(), new PowerLossIo.ForceFault(f, PowerLossIo.Drop.NONE)));
        }
        ModelChecker.Report rf = run(n, faults, false);
        System.out.println("model check, mixed with failed fsyncs: " + rf);
        assertTrue(rf.clean(), rf.toString());
    }

    // ---------------------------------------------------------------- planted bugs

    @Test
    void findsSpaceReusedBeforeTheCommitIsDurable() throws IOException {
        ModelChecker.Report r = run(PlantedBug.FREE_BEFORE_DURABLE, StorageConfig.WriteCodec.STORED,
                List.of(twoCommits(), threeCommits()), true);
        System.out.println("planted FREE_BEFORE_DURABLE: " + r);
        assertFalse(r.clean(), "the checker missed a commit that overwrites its durable root's space");
    }

    @Test
    void findsARecoveryWithoutTheEpochCheck() throws IOException {
        ModelChecker.Report r = run(PlantedBug.SKIP_EPOCH_CHECK, StorageConfig.WriteCodec.STORED,
                List.of(twoCommits(), threeCommits()), true);
        System.out.println("planted SKIP_EPOCH_CHECK: " + r);
        assertFalse(r.clean(), "the checker missed a stale record on a retried sequence");
    }

    private static ModelChecker.Report withIoBug(PowerLossIo.IoBug bug, List<ModelChecker.Script> s)
            throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 4,
                ModelChecker.Setup.PLAIN.with(bug), true);
        ModelChecker.Report r = run(c, s, true);
        System.out.println("planted " + bug + ": " + r);
        return r;
    }

    @Test
    void findsARecoveredRootThatWasNotForced() throws IOException {
        ModelChecker.Report r = withIoBug(PowerLossIo.IoBug.FORCE_AFTER_REOPEN_DOES_NOTHING,
                List.of(twoCommits(), threeCommits()));
        assertFalse(r.clean(), "the checker missed a root trusted from the page cache");
    }

    @Test
    void findsARecoveredRootThatWasNotWrittenAgain() throws IOException {
        ModelChecker.Report r = withIoBug(PowerLossIo.IoBug.IDENTICAL_WRITES_SKIPPED,
                faultScripts(PowerLossIo.Drop.NONE));
        assertFalse(r.clean(), "the checker missed a root whose pages a failed fsync dropped");
    }

    @Test
    void findsDirectorySyncsThatDoNothing() throws IOException {
        ModelChecker.Report r = withIoBug(PowerLossIo.IoBug.DIRECTORY_SYNC_DOES_NOTHING,
                List.of(twoCommits(), threeCommits()));
        assertFalse(r.clean(), "the checker missed directory entries that never become durable");
    }

    // ---------------------------------------------------------------- format 1.1: atomic rounds

    /** Region files A (0, 0, 0), B (1, 0, 0) and C (2, 0, 0), one key each. */
    static final Key KA = Key.of(0, 0, 0);
    static final Key KB = Key.of(16, 0, 0);
    static final Key KC = Key.of(32, 0, 0);
    static final Path FILE_B = ModelChecker.WORLD.resolve("cubes").resolve("1.0.0.region");
    static final Path MANIFEST = ModelChecker.WORLD.resolve(StorageGroup.MANIFEST);

    static ModelChecker.Step keys(int phase, int round, Key... ks) {
        Map<Key, byte @Nullable []> m = new LinkedHashMap<>();
        for (Key k : ks) {
            m.put(k, ModelChecker.value(phase, round, KEYS.indexOf(k) < 0 ? 20 + k.x() : KEYS.indexOf(k)));
        }
        return new ModelChecker.Step(m);
    }

    /**
     * Three files: all three, then C alone, then A and B (the round the faults hit), then A alone, then C alone. A
     * round's failure must not show up in a file a later round leaves alone.
     */
    static List<ModelChecker.Step> threeFiles() {
        return List.of(keys(1, 1, KA, KB, KC), keys(1, 2, KC), keys(1, 3, KA, KB), keys(1, 4, KA), keys(1, 5, KC));
    }

    static List<ModelChecker.Step> threeFilesSecond() {
        return List.of(keys(2, 1, KC), keys(2, 2, KA, KB, KC));
    }

    /** B's force in round 3 is B's third (its creation, round 1, round 3). */
    static final int B_ROUND_3_FORCE = 2;

    /** The forces of the manifest before round 3, in the run without faults: the next one is round 3's note. */
    static int manifestForcesBeforeRound3() throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 0,
                ModelChecker.Setup.PLAIN, false);
        List<String> ops = c.operations(new ModelChecker.Script("2 rounds", threeFiles().subList(0, 2), List.of(),
                null));
        return (int) ops.stream().filter(o -> o.equals("force " + MANIFEST)).count();
    }

    static ModelChecker.Script threeFilesScript(String name, ModelChecker.Faults faults) {
        return new ModelChecker.Script("3-file, " + name, threeFiles(), threeFilesSecond(), faults, 0, false, false);
    }

    /** B's force in round 3 fails ({@code drop}); and when {@code noteFails}, so does the force of its abort note. */
    static ModelChecker.Script failedRound3(PowerLossIo.Drop drop, boolean noteFails) throws IOException {
        List<PowerLossIo.FileForceFault> f = new ArrayList<>();
        f.add(new PowerLossIo.FileForceFault(FILE_B, B_ROUND_3_FORCE, 1, drop));
        if (noteFails) {
            f.add(new PowerLossIo.FileForceFault(MANIFEST, manifestForcesBeforeRound3(), 1, PowerLossIo.Drop.NONE));
        }
        return threeFilesScript("B's round-3 force fails (" + drop + ")" + (noteFails ? ", and the abort note's" : ""),
                new ModelChecker.Faults(List.of(), f, Set.of(), -1));
    }

    static List<ModelChecker.Script> failedRound3Scripts() throws IOException {
        List<ModelChecker.Script> out = new ArrayList<>();
        for (PowerLossIo.Drop d : PowerLossIo.Drop.values()) {
            out.add(failedRound3(d, false));
            out.add(failedRound3(d, true));
        }
        return out;
    }

    /** A round that creates file B next to A, which exists; then both again. */
    static ModelChecker.Script creation() {
        return new ModelChecker.Script("creation", List.of(keys(1, 1, KA), keys(1, 2, KA, KB), keys(1, 3, KA, KB)),
                List.of(keys(2, 1, KA)), null);
    }

    /** Rounds, a clean close and an open in the same process, more rounds; and crashes everywhere in between. */
    static ModelChecker.Script reopen() {
        return new ModelChecker.Script("clean close", List.of(all(1, 1), ModelChecker.Step.REOPEN, all(1, 2),
                keys(1, 3, KA), ModelChecker.Step.REOPEN, keys(1, 4, KB)), List.of(all(2, 1)), null);
    }

    /** An {@link Error} out of publish number {@code n} of the 4-round script (two files a round). */
    static ModelChecker.Script publishError(int n) {
        return new ModelChecker.Script("4-round, publish " + n + " throws", fourRounds(), List.of(all(2, 1)),
                ModelChecker.Faults.publishError(n), 0, false, false);
    }

    static List<ModelChecker.Script> publishErrors() {
        List<ModelChecker.Script> out = new ArrayList<>();
        for (int n = 0; n < 8; n++) {
            out.add(publishError(n));
        }
        return out;
    }

    /** The golden format 1.0 group, upgraded by the first open: rounds on its files and on new ones, both stores. */
    static ModelChecker.Script upgradedV1() {
        Map<Key, byte @Nullable []> cubes = new LinkedHashMap<>();
        cubes.put(Key.of(0, 0, 0), ModelChecker.value(1, 1, 0));
        cubes.put(Key.of(1, 2, 3), ModelChecker.value(1, 1, 1));
        cubes.put(Key.of(32, 0, 0), ModelChecker.value(1, 1, 2));
        Map<Key, byte @Nullable []> columns = new LinkedHashMap<>();
        columns.put(Key.of(40, -3), ModelChecker.value(1, 1, 3));
        Map<Key, byte @Nullable []> second = new LinkedHashMap<>();
        second.put(Key.of(16, 0, 0), null);
        second.put(Key.of(-1, 5, -7), ModelChecker.value(1, 2, 4));
        return new ModelChecker.Script("upgraded 1.0 group", List.of(new ModelChecker.Step(cubes, columns),
                new ModelChecker.Step(second)), List.of(new ModelChecker.Step(Map.of(Key.of(0, 0, 0),
                ModelChecker.value(2, 1, 0)), Map.of(Key.of(0, 0), ModelChecker.value(2, 1, 5)))), null);
    }

    // ---------------------------------------------------------------- aborted verdicts, compaction, the per-file switch

    static final Key KN1 = Key.of(48, 0, 0);
    static final Key KN2 = Key.of(64, 0, 0);
    static final Path FILE_C = ModelChecker.WORLD.resolve("cubes").resolve("2.0.0.region");

    /** The forces of {@code file} in a run of {@code steps} without faults. */
    static int forcesOf(Path file, List<ModelChecker.Step> steps, ModelChecker.Setup setup) throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 0, setup, false);
        List<String> ops = c.operations(new ModelChecker.Script("prefix", steps, List.of(), null));
        return (int) ops.stream().filter(o -> o.equals("force " + file)).count();
    }

    /**
     * H1: an aborted round leaves a range (B's force fails; {@code drop} says what reaches the disk); A then overwrites
     * its void root; a round of B and C is killed after B's root write. The open decides that round aborted and drops
     * the older range: it must first make durable the B root it saw, or a power loss brings B's void root back.
     */
    static ModelChecker.Script abortedVerdictWithAnOlderRange(PowerLossIo.Drop drop) {
        List<ModelChecker.Step> first = List.of(keys(1, 1, KA, KB, KC), keys(1, 2, KA, KB), keys(1, 3, KA, KC),
                keys(1, 4, KB, KC));
        ModelChecker.Faults f = new ModelChecker.Faults(List.of(),
                List.of(new PowerLossIo.FileForceFault(FILE_B, 2, 1, drop)), Set.of(), -1);
        return new ModelChecker.Script("aborted verdict over an older range (" + drop + ")", first,
                List.of(keys(2, 1, KA)), f, 0, false, false);
    }

    static List<ModelChecker.Script> abortedVerdictScripts() {
        List<ModelChecker.Script> out = new ArrayList<>();
        for (PowerLossIo.Drop d : PowerLossIo.Drop.values()) {
            out.add(abortedVerdictWithAnOlderRange(d));
        }
        return out;
    }

    /** A manifest holds one range at most in a session, and every writer open compacts (section 6.4.8). */
    static final ModelChecker.Setup COMPACTING = ModelChecker.Setup.PLAIN
            .tweak(b -> b.maxRangesForTests(1).compactAtForTests(0));

    /**
     * Two aborted rounds that each create a file which never commits again (B's force fails, then C's), so that both
     * ranges keep a holder: the second note compacts the first range in the session, and the clean reopen compacts
     * the second.
     */
    static ModelChecker.Script compaction(PowerLossIo.Drop drop) throws IOException {
        List<ModelChecker.Step> steps = List.of(keys(1, 1, KA, KB, KC), keys(1, 2, KB, KN1), keys(1, 3, KB),
                keys(1, 4, KC, KN2), keys(1, 5, KC), ModelChecker.Step.REOPEN, keys(1, 6, KA));
        int b = forcesOf(FILE_B, steps.subList(0, 1), COMPACTING);
        int c = forcesOf(FILE_C, steps.subList(0, 3), COMPACTING);
        ModelChecker.Faults f = new ModelChecker.Faults(List.of(), List.of(
                new PowerLossIo.FileForceFault(FILE_B, b, 1, drop), new PowerLossIo.FileForceFault(FILE_C, c, 1, drop)),
                Set.of(), -1);
        return new ModelChecker.Script("compaction (" + drop + ")", steps, List.of(keys(2, 1, KA, KC)), f, 0, false,
                false);
    }

    static List<ModelChecker.Script> compactionScripts() throws IOException {
        List<ModelChecker.Script> out = new ArrayList<>();
        for (PowerLossIo.Drop d : PowerLossIo.Drop.values()) {
            out.add(compaction(d));
        }
        return out;
    }

    /** Round 3 fails and its note too (abort pending); then a clean close and an open, and more rounds. */
    static ModelChecker.Script closeWhileAnAbortIsPending(PowerLossIo.Drop drop, int noteForces) throws IOException {
        List<ModelChecker.Step> steps = new ArrayList<>(threeFiles());
        steps.add(3, ModelChecker.Step.REOPEN);
        List<PowerLossIo.FileForceFault> f = List.of(new PowerLossIo.FileForceFault(FILE_B, B_ROUND_3_FORCE, 1, drop),
                new PowerLossIo.FileForceFault(MANIFEST, manifestForcesBeforeRound3(), noteForces,
                        PowerLossIo.Drop.NONE));
        return new ModelChecker.Script("clean close with an abort pending (" + drop + ", " + noteForces
                + " manifest forces fail)", steps, threeFilesSecond(), new ModelChecker.Faults(List.of(), f, Set.of(),
                -1), 0, false, false);
    }

    static List<ModelChecker.Script> pendingCloseScripts() throws IOException {
        List<ModelChecker.Script> out = new ArrayList<>();
        for (PowerLossIo.Drop d : PowerLossIo.Drop.values()) {
            out.add(closeWhileAnAbortIsPending(d, 1));
            out.add(closeWhileAnAbortIsPending(d, 2));
        }
        return out;
    }

    /**
     * The refused round of {@link AtomicRoundsTest#truncatedRoundWithMediaDamage}, accepted file by file with
     * {@code recoverPerFile(epoch)}: the open makes each file's choice durable before its manifest write.
     */
    static ModelChecker.Setup perFile() throws Exception {
        PowerLossIo probe = AtomicRoundsTest.truncatedRoundWithMediaDamage();
        long epoch;
        try {
            Fx.open(probe.copy()).close();
            throw new AssertionError("the damaged group opened");
        } catch (UnsafeRecoveryException e) {
            epoch = e.epoch();
        }
        long accept = epoch;
        return DAMAGED.tweak(b -> b.recoverPerFile(accept));
    }

    /** The group of {@link AtomicRoundsTest#truncatedRoundWithMediaDamage}, whose last round rule 5 refuses. */
    static final ModelChecker.Setup DAMAGED = ModelChecker.Setup.PLAIN.from(new ModelChecker.World(
            AtomicRoundsTest::truncatedRoundWithMediaDamage, List.of(AtomicRoundsTest.KA, AtomicRoundsTest.KA2,
            AtomicRoundsTest.KB), List.of()));

    static ModelChecker.Script perFileScript() {
        return new ModelChecker.Script("per-file recovery of a refused round", List.of(
                keys(1, 1, AtomicRoundsTest.KA2, AtomicRoundsTest.KB), ModelChecker.Step.REOPEN,
                keys(1, 2, AtomicRoundsTest.KA)), List.of(keys(2, 1, AtomicRoundsTest.KB)), null);
    }

    @Test
    void abortedVerdictsCompactionAndThePerFileSwitchKeepWholeRounds() throws Exception {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 4);
        ModelChecker.Report a = run(c, abortedVerdictScripts(), false);
        System.out.println("model check, aborted verdict over an older range: " + a);
        assertTrue(a.clean(), a.toString());
        ModelChecker.Report k = run(new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 2, COMPACTING,
                false), compactionScripts(), false);
        System.out.println("model check, compaction in a session and at an open: " + k);
        assertTrue(k.clean(), k.toString());
        ModelChecker.Report p = run(narrow(ModelChecker.Setup.PLAIN), pendingCloseScripts(), false);
        System.out.println("model check, clean close with an abort pending: " + p);
        assertTrue(p.clean(), p.toString());
        ModelChecker.Report f = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 4, perFile(), false)
                .run(perFileScript());
        System.out.println("model check, per-file recovery of a refused round: " + f);
        assertTrue(f.clean(), f.toString());
        assertTrue(f.crashPoints > 20, f.toString());
    }

    @Test
    void findsRangesDroppedFromThePageCache() throws IOException {
        assertFalse(planted(PlantedBug.DROP_RANGE_FROM_CACHE, ModelChecker.Setup.PLAIN, abortedVerdictScripts())
                .clean(), "the checker missed an aborted verdict that drops a range on what the page cache shows");
    }

    @Test
    void findsARollbackWithoutProofAfterMediaDamage() throws IOException {
        assertFalse(planted(PlantedBug.ROLLBACK_WITHOUT_PROOF, DAMAGED, List.of(perFileScript())).clean(),
                "the checker missed a rollback that rule 5 forbids");
    }

    @Test
    void findsACompactionThatZeroesWithoutAVoidMark() throws IOException {
        assertFalse(planted(PlantedBug.ZERO_WITHOUT_VOID_MARK, COMPACTING, compactionScripts()).clean(),
                "the checker missed a compaction whose zero a later scan reads from the page cache");
    }

    @Test
    void atomicRoundsKeepWholeRoundsAcrossCrashesFaultsAndReopens() throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 4);
        ModelChecker.Report r = run(c, List.of(creation(), reopen(), threeFilesScript("no fault",
                ModelChecker.Faults.NONE)), false);
        System.out.println("model check, creation, clean close, 3-file: " + r);
        assertTrue(r.clean(), r.toString());
        ModelChecker.Report f = run(narrow(ModelChecker.Setup.PLAIN), failedRound3Scripts(), false);
        System.out.println("model check, 3-file with a failed force and failed notes: " + f);
        assertTrue(f.clean(), f.toString());
        ModelChecker.Report p = run(narrow(ModelChecker.Setup.PLAIN), publishErrors(), false);
        System.out.println("model check, errors in publish: " + p);
        assertTrue(p.clean(), p.toString());
    }

    @Test
    void anUpgradedV1GroupKeepsOldOrNew() throws IOException {
        ModelChecker c = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 4, ModelChecker.Setup.V1,
                true);
        ModelChecker.Report r = c.run(upgradedV1());
        System.out.println("model check, upgraded 1.0 group: " + r);
        assertTrue(r.clean(), r.toString());
        assertTrue(r.crashPoints > 20, r.toString());
    }

    private static ModelChecker.Report planted(PlantedBug bug, ModelChecker.Setup setup, List<ModelChecker.Script> s)
            throws IOException {
        ModelChecker.Report r = run(new ModelChecker(bug, StorageConfig.WriteCodec.STORED, 4, setup, true), s, true);
        System.out.println("planted " + bug + ": " + r);
        return r;
    }

    @Test
    void findsTheScanCountingCreationRoots() throws IOException {
        assertFalse(planted(PlantedBug.COUNT_CREATION_ROOT, ModelChecker.Setup.PLAIN, List.of(creation())).clean(),
                "the checker missed a creation root counted as a file of the round");
    }

    @Test
    void findsADecisionMadeFromThePageCache() throws IOException {
        assertFalse(planted(PlantedBug.DECIDE_FROM_CACHE, ModelChecker.Setup.PLAIN,
                List.of(twoCommits(), threeCommits())).clean(), "the checker missed W passing a round still in cache");
    }

    @Test
    void findsAnAbortAfterTheCommitPoint() throws IOException {
        assertFalse(planted(PlantedBug.ABORT_AFTER_COMMIT_POINT, ModelChecker.Setup.PLAIN, publishErrors()).clean(),
                "the checker missed an Error in publish that aborted a committed round");
    }

    @Test
    void findsZeroedRootsInsteadOfARange() throws IOException {
        assertFalse(planted(PlantedBug.ZERO_INSTEAD_OF_RANGE, ModelChecker.Setup.PLAIN, failedRound3Scripts()).clean(),
                "the checker missed an abort that relies on zeroed roots");
    }

    @Test
    void findsRecoveryThatIgnoresTheRanges() throws IOException {
        assertFalse(planted(PlantedBug.IGNORE_RANGES, ModelChecker.Setup.PLAIN, failedRound3Scripts()).clean(),
                "the checker missed a void root that recovery chose");
    }

    @Test
    void findsAPerFileVerdict() throws IOException {
        assertFalse(planted(PlantedBug.PUBLISH_PER_FILE, ModelChecker.Setup.PLAIN, failedRound3Scripts()).clean(),
                "the checker missed a round that published the files whose force succeeded");
    }

    @Test
    void findsAnOpenThatDecidesPerFile() throws IOException {
        assertFalse(planted(PlantedBug.DECIDE_PER_FILE, ModelChecker.Setup.PLAIN, List.of(twoCommits(),
                threeCommits())).clean(), "the checker missed an unclean open that recovers each file alone");
    }

    @Test
    void findsARoundWrittenWhileAnAbortIsPending() throws IOException {
        assertFalse(planted(PlantedBug.ROUND_AFTER_PENDING_ABORT, ModelChecker.Setup.PLAIN,
                List.of(failedRound3(PowerLossIo.Drop.ALL, true))).clean(),
                "the checker missed a round that went ahead of a pending abort note");
    }

    @Test
    void findsSpaceReleasedBeforeTheCommitPoint() throws IOException {
        List<String> ops = new ModelChecker(PlantedBug.NONE, StorageConfig.WriteCodec.STORED, 0, MIXED, false)
                .operations(mixedScript());
        int forces = (int) ops.stream().filter(o -> o.startsWith("force ")).count();
        List<ModelChecker.Script> faults = new ArrayList<>();
        for (int f = 0; f < forces; f++) {
            faults.add(new ModelChecker.Script("mixed, force " + f + " fails", mixedScript().first(),
                    mixedScript().second(), new PowerLossIo.ForceFault(f, PowerLossIo.Drop.NONE)));
        }
        assertFalse(planted(PlantedBug.RELEASE_BEFORE_DECIDE, MIXED, faults).clean(),
                "the checker missed old space released before the round's commit point");
    }

    // ---------------------------------------------------------------- a full disk and reviving (section 9.2)

    /**
     * The disk fills up after the first round and stays full for four rounds, as {@code full} says (and the manifest
     * with it, when {@code manifest}), then gets room again; with {@code revive}, the dead files are revived then.
     */
    static ModelChecker.Script fullDisk(PowerLossIo.Full full, boolean manifest, boolean revive) {
        return fullDisk(full, manifest, revive, Set.of("write"), false);
    }

    /**
     * As {@link #fullDisk(PowerLossIo.Full, boolean, boolean)}, the full disk failing the operations {@code ops}; with
     * {@code newRegion}, every round from the second also writes a key of a region file that does not exist yet, so
     * that the full disk meets its creation and its folder's sync.
     */
    static ModelChecker.Script fullDisk(PowerLossIo.Full full, boolean manifest, boolean revive, Set<String> ops,
            boolean newRegion) {
        List<ModelChecker.Step> steps = new ArrayList<>(List.of(all(1, 1), ModelChecker.Step.fill(full, manifest, ops)));
        for (int r = 2; r <= 5; r++) {
            steps.add(newRegion ? withNewRegion(1, r) : all(1, r));
        }
        steps.add(ModelChecker.Step.ROOM);
        if (revive) {
            steps.add(ModelChecker.Step.REVIVE);
        }
        steps.add(newRegion ? withNewRegion(1, 6) : all(1, 6));
        boolean live = revive || full == PowerLossIo.Full.TEXT || full == PowerLossIo.Full.FREE_SPACE;
        return new ModelChecker.Script("full disk (" + full + ", " + new java.util.TreeSet<>(ops)
                + (manifest ? ", manifest too" : "") + (newRegion ? ", a new region" : "") + ")"
                + (revive ? ", revived" : ""), steps, List.of(all(2, 1)), ModelChecker.Faults.NONE, 0, live, true);
    }

    /** Every key of {@link #all}, and {@link #KC} in region (2, 0, 0). */
    static ModelChecker.Step withNewRegion(int phase, int round) {
        Map<Key, byte @Nullable []> m = new LinkedHashMap<>(all(phase, round).changes());
        m.putAll(keys(phase, round, KC).changes());
        return new ModelChecker.Step(m);
    }

    /** A dead file revived and then the group closed and opened again before its next round. */
    static ModelChecker.Script reviveBeforeReopen() {
        return new ModelChecker.Script("revived, then reopened", List.of(all(1, 1),
                ModelChecker.Step.fill(PowerLossIo.Full.UNRECOGNISED, false), all(1, 2), all(1, 3), all(1, 4),
                ModelChecker.Step.ROOM, ModelChecker.Step.REVIVE, ModelChecker.Step.REOPEN, all(1, 5)),
                List.of(all(2, 1)), ModelChecker.Faults.NONE, 0, true, true);
    }

    /**
     * Probation: a file the unrecognised full disk killed is revived while the disk is still full, fails once more
     * and is dead again, is refused once there is room, and commits after a second revive.
     */
    static ModelChecker.Script probation() {
        return new ModelChecker.Script("revived while still full", List.of(all(1, 1),
                ModelChecker.Step.fill(PowerLossIo.Full.UNRECOGNISED, false), all(1, 2), all(1, 3), all(1, 4),
                ModelChecker.Step.REVIVE, all(1, 5), ModelChecker.Step.ROOM, all(1, 6), ModelChecker.Step.REVIVE,
                all(1, 7)), List.of(all(2, 1)), ModelChecker.Faults.NONE, 0, true, true);
    }

    static List<ModelChecker.Script> fullDiskScripts() {
        return List.of(fullDisk(PowerLossIo.Full.TEXT, false, false), fullDisk(PowerLossIo.Full.FREE_SPACE, false,
                false), fullDisk(PowerLossIo.Full.TEXT, true, false), fullDisk(PowerLossIo.Full.UNRECOGNISED, false,
                false), fullDisk(PowerLossIo.Full.UNRECOGNISED, false, true), fullDisk(PowerLossIo.Full.UNRECOGNISED,
                true, true), probation(), reviveBeforeReopen(),
                fullDisk(PowerLossIo.Full.TEXT, false, false, Set.of("force"), false),
                fullDisk(PowerLossIo.Full.FREE_SPACE, false, false, Set.of("create"), true),
                fullDisk(PowerLossIo.Full.TEXT, false, false, Set.of("sync"), true),
                fullDisk(PowerLossIo.Full.UNRECOGNISED, false, true, Set.of("write", "force", "create", "sync"), true));
    }

    /**
     * A full disk that the library recognises fails rounds without killing a file, one it cannot recognise kills it
     * after three, and a revived file commits again; every crash point of each keeps whole rounds.
     */
    @Test
    void aFullDiskKillsNoFileAndARevivedFileKeepsWholeRounds() throws IOException {
        ModelChecker.Report r = run(narrow(ModelChecker.Setup.PLAIN), fullDiskScripts(), false);
        System.out.println("model check, full disk and revive, " + fullDiskScripts().size() + " scripts: " + r);
        assertTrue(r.clean(), r.toString());
        assertTrue(r.crashPoints > 100, r.toString());
    }

    @Test
    void findsAFullDiskThatCountsTowardsTheThree() throws IOException {
        assertFalse(planted(PlantedBug.NO_SPACE_COUNTS, ModelChecker.Setup.PLAIN,
                List.of(fullDisk(PowerLossIo.Full.TEXT, false, false))).clean(),
                "the checker missed a full disk that made a file dead");
    }

    @Test
    void findsARevivedFileThatForgetsItsOwnRoots() throws IOException {
        assertFalse(planted(PlantedBug.REVIVE_FORGETS_OWN_ROOTS, ModelChecker.Setup.PLAIN,
                List.of(fullDisk(PowerLossIo.Full.UNRECOGNISED, false, true))).clean(),
                "the checker missed a revived file that takes its own roots for foreign ones");
    }
}
