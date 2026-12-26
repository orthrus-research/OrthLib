package dev.orthlib.storage.powerloss;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.CorruptFileException;
import dev.orthlib.storage.Key;
import dev.orthlib.storage.Round;
import dev.orthlib.storage.StorageException;
import dev.orthlib.storage.StorageGroup;
import dev.orthlib.storage.powerloss.SimGroup.Ref;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * The power-loss simulation's workload and verifier without a block device: the workload runs on a temporary folder,
 * and copies of the folder taken between runs stand for replay points, checked against the marks around them.
 */
class PowerLossSimTest {
    @TempDir
    Path dir;

    private PowerLossWorkload.Options options(String run, String codec, int rounds, Path markCommand) {
        return new PowerLossWorkload.Options(dir.resolve("group"), dir.resolve("sidecar.tsv"), run, codec, rounds, 7,
                null, null, markCommand, 2, "none");
    }

    private Sidecar.Expectation at(String mark) throws IOException {
        return Sidecar.at(dir.resolve("sidecar.tsv"), mark);
    }

    private Sidecar.Expectation at(Path sidecar, String mark) throws IOException {
        return Sidecar.at(sidecar, mark);
    }

    private static final SimGroup SIM = new SimGroup(null, null);

    @Test
    void aFreshAndAReopenedRunVerifyAtTheirLastMarks() throws Exception {
        assertEquals(4, PowerLossWorkload.run(options("fresh", "deflate", 4, null)));
        Path afterFresh = copy(dir.resolve("group"), dir.resolve("after-fresh"));
        assertEquals(8, PowerLossWorkload.run(options("reopen", "zstd", 4, null)));

        Sidecar.Expectation end = at("close-done-reopen");
        assertEquals(8, end.lastDone());
        assertTrue(end.durable().size() > 20, () -> "only " + end.durable().size() + " keys");
        // The reopen run deleted the large records in its second round and wrote them again in its fourth.
        assertTrue(end.durable().keySet().stream().anyMatch(r -> r.key().x() == 256));
        assertPass(dir.resolve("group"), end, false);
        assertPass(copy(dir.resolve("group"), dir.resolve("end-probe")), end, true);

        // The copy after the fresh run is every point from its close to the reopen run's first commit.
        for (String m : List.of("round-done-4", "close-done-fresh", "open-begin-reopen", "open-done-reopen",
                "round-begin-5")) {
            assertPass(afterFresh, at(m), false);
        }
        assertPass(copy(afterFresh, dir.resolve("probe")), at("round-begin-5"), true);
        // ...and no other: it is too new for round 3, and too old once round 5 completed.
        assertFail(afterFresh, at("round-done-3"), "the value of round 4");
        assertFail(afterFresh, at("round-done-5"), "allowed");
        assertPass(dir.resolve("group"), at("round-begin-8"), false);
        assertFail(dir.resolve("group"), at("round-done-7"), "the value of round 8");
    }

    /** Runs the workload in a child JVM, which {@code --stop halt} ends at once in its last round. */
    private void child(String run, String codec, int rounds, String stop, String... more) throws Exception {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new java.util.ArrayList<>(List.of(java, "-cp", System.getProperty("java.class.path"),
                PowerLossWorkload.class.getName(), "--group", dir.resolve("group").toString(), "--sidecar",
                dir.resolve("sidecar.tsv").toString(), "--run", run, "--codec", codec, "--rounds",
                String.valueOf(rounds), "--seed", "7", "--threads", "2", "--stop", stop));
        cmd.addAll(List.of(more));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), () -> "the " + run + " run failed: " + out);
    }

    /**
     * Two unclean stops in a row, each in the middle of a round with its roots written and not all forced: the next
     * open decides the round, all or nothing, and records it; copies taken after each stop verify, and a probe round
     * commits on them.
     */
    @Test
    void haltedRoundsAreDecidedByTheNextOpen() throws Exception {
        child("fresh", "deflate", 4, "halt");
        Sidecar.Expectation fresh = Sidecar.atEnd(dir.resolve("sidecar.tsv"));
        assertEquals(4, fresh.inflightRound(), "the fresh run did not stop in its last round");
        assertEquals(3, fresh.lastDone());
        Path afterFresh = copy(dir.resolve("group"), dir.resolve("after-fresh"));
        assertPass(afterFresh, at("round-begin-4"), false);
        assertPass(copy(afterFresh, dir.resolve("after-fresh-probe")), at("round-begin-4"), true);
        child("resume", "deflate", 3, "halt");
        List<String> lines = Files.readAllLines(dir.resolve("sidecar.tsv"));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("decided\t4\t")), "the resume run decided nothing");
        Sidecar.Expectation resume = Sidecar.atEnd(dir.resolve("sidecar.tsv"));
        assertEquals(7, resume.inflightRound());
        Path afterResume = copy(dir.resolve("group"), dir.resolve("after-resume"));
        assertPass(afterResume, at("round-begin-7"), false);
        assertPass(copy(afterResume, dir.resolve("after-resume-probe")), at("round-begin-7"), true);
        assertEquals(10, PowerLossWorkload.run(options("reopen", "zstd", 3, null)));
        assertTrue(Files.readAllLines(dir.resolve("sidecar.tsv")).stream().anyMatch(l -> l.startsWith("decided\t7\t")));
        Sidecar.Expectation end = at("close-done-reopen");
        assertEquals(10, end.lastDone());
        assertPass(copy(dir.resolve("group"), dir.resolve("end-probe")), end, true);
    }

    private static final SimGroup EARLY = SIM.compactingEarly(true);

    private static void assertPassEarly(Path group, Sidecar.Expectation e, boolean writeCheck) {
        PowerLossVerifier.Report r = PowerLossVerifier.verify(group, e, EARLY, writeCheck);
        assertTrue(r.passed(), () -> e.phase() + ": " + r.violations());
    }

    /**
     * The aborted side: rounds whose first force fails abort and write their range notes, the second note of a session
     * compacts in the session, and every writer open with a range compacts; the last round of each run halts with one
     * root written, so that the next open decides it aborted.
     */
    @Test
    void abortedRoundsAndPartRoundsAreDecidedAndCompacted() throws Exception {
        child("fresh", "deflate", 10, "halt-mid", "--aborts");
        List<String> lines = Files.readAllLines(dir.resolve("sidecar.tsv"));
        for (int r : List.of(3, 5, 8)) {
            assertTrue(lines.contains("commit\t" + r + "\taborted"), () -> "round " + r + " did not abort: " + lines);
        }
        // The first session's second note compacted (a scan in a clean session), and so did the open halfway.
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("stats\tabort\tscans=1")), lines::toString);
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("stats\topen\tscans=1")), lines::toString);
        Sidecar.Expectation fresh = Sidecar.atEnd(dir.resolve("sidecar.tsv"));
        assertEquals(10, fresh.inflightRound());
        Path afterFresh = copy(dir.resolve("group"), dir.resolve("after-fresh"));
        assertPassEarly(afterFresh, at("round-begin-10"), false);
        assertPassEarly(copy(afterFresh, dir.resolve("after-fresh-probe")), at("round-begin-10"), true);
        for (String m : List.of("round-done-3", "round-done-5", "round-done-8")) {
            assertFalse(at(m).durable().isEmpty(), m);
        }
        child("resume", "deflate", 4, "halt-mid", "--aborts");
        assertTrue(Files.readAllLines(dir.resolve("sidecar.tsv")).contains("decided\t10\taborted"),
                "the resume run did not decide the part round aborted");
        Path afterResume = copy(dir.resolve("group"), dir.resolve("after-resume"));
        assertPassEarly(afterResume, at("round-begin-14"), false);
        assertPassEarly(copy(afterResume, dir.resolve("after-resume-probe")), at("round-begin-14"), true);
        PowerLossWorkload.Options reopen = new PowerLossWorkload.Options(dir.resolve("group"),
                dir.resolve("sidecar.tsv"), "reopen", "zstd", 4, 7, null, null, null, 2, "none", "close", true);
        assertEquals(18, PowerLossWorkload.run(reopen));
        List<String> end = Files.readAllLines(dir.resolve("sidecar.tsv"));
        assertTrue(end.contains("decided\t14\taborted"), end::toString);
        assertTrue(end.contains("commit\t17\taborted"), end::toString);
        assertPassEarly(copy(dir.resolve("group"), dir.resolve("end-probe")), at("close-done-reopen"), true);
    }

    @Test
    void beforeTheGroupExistsARefusalIsAllowedAndAWriterCreatesIt() throws Exception {
        PowerLossWorkload.run(options("fresh", "deflate", 1, null));
        Path empty = Files.createDirectory(dir.resolve("empty"));
        Sidecar.Expectation none = at("");
        PowerLossVerifier.Report r = PowerLossVerifier.verify(empty.resolve("group"), none, SIM, true);
        assertTrue(r.passed(), r::toString);
        assertTrue(r.notes().stream().anyMatch(n -> n.contains("refused before the group existed")), r::toString);
        // Once an open completed, the same refusal is a violation.
        assertFail(dir.resolve("nothing-here"), at("open-done-fresh"), "refused read-only after an open");
    }

    @Test
    void onlyATypedStorageRefusalWithAReasonIsAllowedBeforeTheGroupExists() {
        assertEquals(null, PowerLossVerifier.refusalProblem(new StorageException("no storage group in g"), false));
        assertEquals(null, PowerLossVerifier.refusalProblem(
                new CorruptFileException(Path.of("g", "manifest"), "cut short"), false));
        for (Throwable t : List.of(new NullPointerException("Cannot invoke \"Object.hashCode()\" because \"k\" is null"),
                new ArrayIndexOutOfBoundsException("Index 4 out of bounds for length 4"),
                new IllegalStateException("bad state"), new IOException("plain I/O"), new UncheckedIOException(
                        new IOException("x")), new StorageException("wrapped", new NullPointerException("inner")))) {
            String problem = PowerLossVerifier.refusalProblem(t, false);
            assertTrue(problem != null && problem.contains(t.getClass().getName()), t + " -> " + problem);
        }
        assertTrue(PowerLossVerifier.refusalProblem(new StorageException(" "), false).contains("no reason"));
        assertTrue(PowerLossVerifier.refusalProblem(new StorageException("no storage group in g"), true)
                .contains("after an open of it completed"));
    }

    @Test
    void aFileWhoseKeysMoveApartIsTorn() throws Exception {
        Ref a = new Ref("cubes", Key.of(1, 2, 3));
        Ref b = new Ref("cubes", Key.of(4, 5, 6));
        byte[] va = "a1".getBytes(StandardCharsets.US_ASCII);
        byte[] vb = "b1".getBytes(StandardCharsets.US_ASCII);
        try (StorageGroup g = StorageGroup.open(dir.resolve("group"), SIM.config(Runnable::run).build());
                Round round = g.round()) {
            round.put(g.store("cubes"), a.key(), va).put(g.store("cubes"), b.key(), vb);
            assertTrue(round.commit().allCommitted());
        }
        String ha = Sidecar.sha256(va);
        String hb = Sidecar.sha256(vb);
        // As if a round in flight changed both keys of the file: a reads its new value and b its old one.
        Sidecar.Expectation e = new Sidecar.Expectation("round-begin-2", Map.of(a, "x", b, hb), Map.of(a, ha, b, "y"),
                2, 1, true, Set.of(a, b), "-\t-", Map.of());
        PowerLossVerifier.Report r = PowerLossVerifier.verify(dir.resolve("group"), e, SIM, false);
        assertFalse(r.passed());
        assertTrue(r.violations().stream().anyMatch(v -> v.contains("is torn")), r::toString);
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void theMarkCommandRunsAtEveryMarkInOrder() throws Exception {
        Path log = dir.resolve("marks.txt");
        Path cmd = dir.resolve("mark.sh");
        Files.writeString(cmd, "#!/bin/sh\necho \"$1\" >> '" + log + "'\n");
        Files.setPosixFilePermissions(cmd, PosixFilePermissions.fromString("rwx------"));
        PowerLossWorkload.run(options("fresh", "zstd", 2, cmd));
        assertEquals(List.of("open-begin-fresh", "open-done-fresh", "round-begin-1", "round-done-1",
                "close-done-mid-fresh", "open-done-mid-fresh", "round-begin-2", "round-done-2", "close-done-fresh"),
                Files.readAllLines(log));
        List<String> sidecarMarks = Files.readAllLines(dir.resolve("sidecar.tsv")).stream()
                .filter(l -> l.startsWith("mark\t")).map(l -> l.substring(5)).toList();
        assertEquals(Files.readAllLines(log), sidecarMarks);
    }

    @Test
    void theSidecarRefusesWhatItCannotRead() throws Exception {
        PowerLossWorkload.run(options("fresh", "deflate", 1, null));
        assertThrows(IllegalArgumentException.class, () -> at("round-done-9"));
        Path bad = dir.resolve("bad.tsv");
        Files.writeString(bad, "sidecar\t1\nput\tcubes\t1\n");
        assertThrows(IllegalArgumentException.class, () -> at(bad, ""));
        // A point before the first mark still knows the dictionaries, which the line before the first mark names.
        Files.writeString(bad, "sidecar\t1\ndicts\tc0ffee\tbeef\nmark\topen-begin-fresh\n");
        assertEquals("c0ffee\tbeef", at(bad, "").dictionaries());
        assertEquals("c0ffee\tbeef", at(bad, "open-begin-fresh").dictionaries());
        Files.writeString(bad, "not a sidecar\n");
        assertThrows(IllegalArgumentException.class, () -> at(bad, ""));
        // A fresh run never appends to an existing sidecar.
        assertThrows(IllegalStateException.class, () -> PowerLossWorkload.run(options("fresh", "deflate", 1, null)));
    }

    @Test
    void theControlFaultsLoseNothingWithoutACrash() throws Exception {
        // The controls change only what reaches the disk; with no crash, every value still reads back.
        for (String fault : List.of("no-force", "no-dir-sync", "free-before-durable")) {
            Path d = Files.createDirectory(dir.resolve(fault));
            PowerLossWorkload.run(new PowerLossWorkload.Options(d.resolve("group"), d.resolve("sidecar.tsv"), "fresh",
                    "deflate", 3, 7, null, null, null, 2, fault));
            assertPass(d.resolve("group"), Sidecar.at(d.resolve("sidecar.tsv"), "close-done-fresh"), false);
        }
        assertThrows(IllegalArgumentException.class, () -> new PowerLossWorkload.Options(dir, dir, "fresh",
                "deflate", 1, 1, null, null, null, 1, "no-such-fault"));
    }

    @Test
    void thePlanIsDeterministic() {
        SimValues v = SimValues.generated(3);
        Map<Ref, byte[]> one = PowerLossWorkload.plan(5, 2, false, 3, v, Map.of());
        Map<Ref, byte[]> two = PowerLossWorkload.plan(5, 2, false, 3, v, Map.of());
        assertEquals(one.keySet(), two.keySet());
        for (Ref r : one.keySet()) {
            assertEquals(Sidecar.sha256(one.get(r)), Sidecar.sha256(two.get(r)));
        }
        // Two rounds give every key a different value.
        Ref r = one.keySet().iterator().next();
        assertFalse(Sidecar.sha256(v.value(r.store(), r.key(), 5, 3)).equals(Sidecar.sha256(v.value(r.store(),
                r.key(), 6, 3))));
    }

    private static void assertPass(Path group, Sidecar.Expectation e, boolean writeCheck) {
        PowerLossVerifier.Report r = PowerLossVerifier.verify(group, e, SIM, writeCheck);
        assertTrue(r.passed(), () -> e.phase() + ": " + r.violations());
    }

    private static void assertFail(Path group, Sidecar.Expectation e, String fragment) {
        PowerLossVerifier.Report r = PowerLossVerifier.verify(group, e, SIM, false);
        assertFalse(r.passed(), () -> e.phase() + " passed");
        assertTrue(r.violations().stream().anyMatch(v -> v.contains(fragment)), () -> e.phase() + ": "
                + r.violations());
    }

    private static Path copy(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path t = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(p, t);
                }
            }
        }
        return to;
    }
}
