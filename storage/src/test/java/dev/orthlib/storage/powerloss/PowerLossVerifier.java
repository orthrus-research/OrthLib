package dev.orthlib.storage.powerloss;

import dev.orthlib.storage.ReadResult;
import dev.orthlib.storage.Round;
import dev.orthlib.storage.RoundResult;
import dev.orthlib.storage.StorageException;
import dev.orthlib.storage.StorageGroup;
import dev.orthlib.storage.powerloss.SimGroup.FileId;
import dev.orthlib.storage.powerloss.SimGroup.Ref;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/**
 * The power-loss simulation's verifier (docs/storage-powerloss-sim.md). It runs in a fresh JVM on a folder replayed
 * from the block log, and checks the group against the workload's sidecar at the replay point's last mark:
 *
 * <ol>
 *   <li>The group opens read-only, or, only before any open of it had completed, is refused with a typed error
 *       that gives a reason.
 *   <li>Every key the sidecar names reads as its value after the last completed round, or, for a key of the round
 *       in flight, as that value or the round's new one (a delete reads absent). A key of a later round reads
 *       absent. No read is corrupt: every record that reads passes its CRC and its checks.
 *   <li>The round in flight is all old or all new, across every file it writes (section 6.4 of the format).
 *   <li>The group opens for writing (recovery, with its step 7), reads the same values, commits a probe round that
 *       writes one key in every file, and a read-only reopen reads the probes and every other key unchanged.
 *   <li>The group's corrupt-read and refused-file counters stay at zero.
 * </ol>
 *
 * <p>It prints one line per violation and a last line {@code RESULT pass} or {@code RESULT fail}, and exits with 0
 * on a pass, 1 on a violation and 2 on a usage error.
 *
 * <pre>
 * PowerLossVerifier --group DIR --sidecar FILE --phase MARK|none [--dicts DIR] [--read-only] [--fault NAME] [--aborts]
 * </pre>
 *
 * <p>{@code --fault} plants the control run's engine bug in the verifier's own opens too, since the opens decide.
 * {@code --aborts} configures them as the workload's {@code --aborts} did: compacting as early as they can.
 */
public final class PowerLossVerifier {
    private PowerLossVerifier() {
    }

    /** What a verification found. */
    record Report(List<String> violations, List<String> notes, int keys, int inflight) {
        boolean passed() {
            return violations.isEmpty();
        }
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> a;
        Sidecar.Expectation e;
        SimGroup sim;
        try {
            a = Args.parse(args, "group", "sidecar", "phase", "dicts", "read-only", "fault", "aborts");
            String phase = Args.required(a, "phase");
            e = Sidecar.at(Path.of(Args.required(a, "sidecar")), phase.equals("none") ? "" : phase);
            sim = SimGroup.withDictionaries(a.containsKey("dicts") ? Path.of(a.get("dicts")) : null)
                    .withFault(a.getOrDefault("fault", "none")).compactingEarly(a.containsKey("aborts"));
            Args.required(a, "group");
        } catch (IllegalArgumentException ex) {
            System.err.println("usage: " + ex.getMessage());
            System.exit(2);
            return;
        }
        Report r = verify(Path.of(a.get("group")), e, sim, !a.containsKey("read-only"));
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        r.notes().forEach(n -> out.println("note: " + n));
        r.violations().forEach(v -> out.println("VIOLATION " + v));
        out.println("RESULT " + (r.passed() ? "pass" : "fail") + " phase=" + (e.phase().isEmpty() ? "none" : e.phase())
                + " lastDone=" + e.lastDone() + " inflight=" + e.inflightRound() + " keys=" + r.keys()
                + " inflightKeys=" + r.inflight() + " violations=" + r.violations().size());
        System.exit(r.passed() ? 0 : 1);
    }

    /**
     * Whether a read-only open's failure is an allowed refusal. Before an open of the group has completed, the storage
     * library may refuse the half-made group, but only with one of its own typed errors that gives a reason; any other
     * exception (a NullPointerException, an index out of bounds, a plain IOException), or a typed error that wraps an
     * unchecked one, is an engine failure. After an open has completed, no refusal is allowed. Returns null for an
     * allowed refusal, else the violation.
     */
    static @Nullable String refusalProblem(Throwable ex, boolean groupExists) {
        String why = describe(ex);
        if (groupExists) {
            return "the group is refused read-only after an open of it completed: " + why;
        }
        if (!(ex instanceof StorageException)) {
            return "the read-only open failed with an error that is not a storage refusal: " + why;
        }
        if (ex.getMessage() == null || ex.getMessage().isBlank()) {
            return "the group is refused read-only with no reason: " + why;
        }
        for (Throwable c = ex.getCause(); c != null; c = c.getCause()) {
            if (c instanceof RuntimeException || c instanceof Error) {
                return "the read-only open's refusal wraps an unchecked error: " + why;
            }
        }
        return null;
    }

    static Report verify(Path folder, Sidecar.Expectation e, SimGroup sim, boolean writeCheck) {
        List<String> violations = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (!e.dictionaries().equals(sim.dictionaryTag())) {
            violations.add("usage: the sidecar was written with other dictionaries than the verifier was given");
            return new Report(violations, notes, 0, 0);
        }
        int inflight = e.inflight() == null ? 0 : e.inflight().size();
        ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "powerloss-verifier");
            t.setDaemon(true);
            return t;
        });
        try {
            // 1 and 2: read-only.
            Map<Ref, String> ro = null;
            try (StorageGroup g = StorageGroup.open(folder, sim.config(pool).readOnly(true).build())) {
                ro = readAll(g, e);
                counters(g, "read-only", violations);
            } catch (Exception ex) {
                String problem = refusalProblem(ex, e.groupExists());
                if (problem == null) {
                    notes.add("read-only open refused before the group existed: " + describe(ex));
                } else {
                    violations.add(problem);
                }
            }
            if (ro != null) {
                check("read-only", ro, e, violations);
            }
            if (!writeCheck) {
                return new Report(violations, notes, e.universe().size(), inflight);
            }
            // 4: as a writer, then the probe round and a read-only reopen.
            Map<Ref, String> after;
            try (StorageGroup g = StorageGroup.open(folder, sim.config(pool).build())) {
                Map<Ref, String> rw = readAll(g, e);
                check("writer", rw, e, violations);
                if (ro != null) {
                    for (Ref r : e.universe()) {
                        if (!Objects.equals(ro.get(r), rw.get(r))) {
                            violations.add("writer: " + r + " reads " + name(rw.get(r), e) + " but read-only read "
                                    + name(ro.get(r), e));
                        }
                    }
                }
                after = new LinkedHashMap<>(rw);
                Map<FileId, Ref> probes = new LinkedHashMap<>();
                for (Ref r : e.universe()) {
                    probes.putIfAbsent(r.file(), r);
                }
                RoundResult res;
                try (Round round = g.round()) {
                    for (Ref r : probes.values()) {
                        byte[] v = ("power-loss probe " + r).getBytes(StandardCharsets.US_ASCII);
                        round.put(g.store(r.store()), r.key(), v);
                        after.put(r, Sidecar.sha256(v));
                    }
                    res = round.commit();
                }
                if (!res.allCommitted()) {
                    violations.add("writer: the probe round did not commit: " + res);
                }
                counters(g, "writer", violations);
            } catch (Exception ex) {
                violations.add("writer: the group cannot be opened or committed: " + describe(ex));
                return new Report(violations, notes, e.universe().size(), inflight);
            }
            try (StorageGroup g = StorageGroup.open(folder, sim.config(pool).readOnly(true).build())) {
                Map<Ref, String> again = readAll(g, e);
                for (Ref r : e.universe()) {
                    if (!Objects.equals(after.get(r), again.get(r))) {
                        violations.add("reopen after the probe: " + r + " reads " + name(again.get(r), e)
                                + ", expected " + name(after.get(r), e));
                    }
                }
                counters(g, "reopen", violations);
            } catch (Exception ex) {
                violations.add("reopen after the probe: the group is refused: " + describe(ex));
            }
            return new Report(violations, notes, e.universe().size(), inflight);
        } finally {
            pool.shutdownNow();
        }
    }

    /** Every key the sidecar names: its sha256, {@link Sidecar#ABSENT}, or {@code corrupt:<reason>:<detail>}. */
    private static Map<Ref, String> readAll(StorageGroup g, Sidecar.Expectation e) throws Exception {
        Map<Ref, String> out = new LinkedHashMap<>();
        for (Ref r : e.universe()) {
            ReadResult res = g.store(r.store()).read(r.key());
            out.put(r, switch (res) {
                case ReadResult.Present p -> Sidecar.sha256(p.value());
                case ReadResult.Absent a -> Sidecar.ABSENT;
                case ReadResult.Corrupt c -> "corrupt:" + c.reason() + ":" + c.detail();
            });
        }
        return out;
    }

    private static void check(String stage, Map<Ref, String> seen, Sidecar.Expectation e, List<String> violations) {
        Map<Ref, String> inflight = e.inflight() == null ? Map.of() : e.inflight();
        Map<FileId, int[]> moved = new LinkedHashMap<>();
        int[] round = new int[2];
        for (Ref r : e.universe()) {
            String v = seen.get(r);
            String old = e.expected(r);
            String neu = inflight.get(r);
            if (v.startsWith("corrupt:")) {
                violations.add(stage + ": " + r + " reads " + v);
                continue;
            }
            if (v.equals(old) || v.equals(neu)) {
                if (neu != null && !neu.equals(old)) {
                    moved.computeIfAbsent(r.file(), f -> new int[2])[v.equals(neu) ? 1 : 0]++;
                    round[v.equals(neu) ? 1 : 0]++;
                }
                continue;
            }
            violations.add(stage + ": " + r + " reads " + name(v, e) + "; allowed " + name(old, e)
                    + (neu != null ? " or " + name(neu, e) : "") + " (last completed round " + e.lastDone()
                    + (e.inflightRound() != 0 ? ", round " + e.inflightRound() + " in flight" : "") + ")");
        }
        for (Map.Entry<FileId, int[]> m : moved.entrySet()) {
            int[] c = m.getValue();
            if (c[0] > 0 && c[1] > 0) {
                violations.add(stage + ": " + m.getKey() + " is torn: " + c[1] + " keys of round " + e.inflightRound()
                        + " are new and " + c[0] + " old");
            }
        }
        if (round[0] > 0 && round[1] > 0) {
            List<String> parts = new ArrayList<>();
            moved.forEach((f, c) -> parts.add(f + " " + (c[1] > 0 ? c[0] > 0 ? "torn" : "new" : "old")));
            violations.add(stage + ": round " + e.inflightRound() + " is torn across its files: " + round[1]
                    + " keys new and " + round[0] + " old (" + String.join(", ", parts) + ")");
        }
    }

    private static void counters(StorageGroup g, String stage, List<String> violations) {
        StorageGroup.Counters c = g.counters();
        if (c.corruptReads() != 0 || c.refusedFiles() != 0) {
            violations.add(stage + ": counters show " + c.corruptReads() + " corrupt reads and " + c.refusedFiles()
                    + " refused files");
        }
    }

    /** A value for a message: absent, the round that wrote it, or an unknown hash. */
    private static String name(@Nullable String v, Sidecar.Expectation e) {
        if (v == null) {
            return "nothing";
        }
        if (v.equals(Sidecar.ABSENT)) {
            return "absent";
        }
        Integer round = e.origins().get(v);
        return round != null ? "the value of round " + round : v.startsWith("corrupt:") ? v
                : "an unknown value " + v.substring(0, 12);
    }

    private static String describe(Throwable t) {
        StringBuilder b = new StringBuilder(t.getClass().getName()).append(": ").append(t.getMessage());
        for (Throwable c = t.getCause(); c != null; c = c.getCause()) {
            b.append(" / caused by ").append(c.getClass().getName()).append(": ").append(c.getMessage());
        }
        return b.toString();
    }
}
