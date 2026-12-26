package dev.orthlib.storage;

import static dev.orthlib.storage.Fx.assertAbsent;
import static dev.orthlib.storage.Fx.assertCommitted;
import static dev.orthlib.storage.Fx.assertValue;
import static dev.orthlib.storage.Fx.commit;
import static dev.orthlib.storage.Fx.cubeFile;
import static dev.orthlib.storage.Fx.value;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.orthlib.storage.io.IoEvent;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Format 1.1 (section 6.4): the cases the model checker's scripts do not build, each with the planted bug it must
 * find, plus the upgrade of a golden format 1.0 group and the cost of the common path.
 */
class AtomicRoundsTest {
    static final Key KA = Key.of(0, 0, 0);
    static final Key KA2 = Key.of(1, 0, 0);
    static final Key KB = Key.of(16, 0, 0);
    static final Key KC = Key.of(32, 0, 0);
    static final Key KD = Key.of(48, 0, 0);
    static final Path FA = cubeFile(0, 0, 0);
    static final Path FB = cubeFile(1, 0, 0);
    static final Path FC = cubeFile(2, 0, 0);
    static final Path MANIFEST = Fx.WORLD.resolve(StorageGroup.MANIFEST);

    // ---------------------------------------------------------------- the golden 1.0 group

    /** The golden group's contents, as the v1 library wrote them (test resources, golden-v1). */
    static void assertGolden(StorageGroup g) throws IOException {
        Store cubes = g.store("cubes");
        Store columns = g.store("columns");
        assertValue(cubes, Key.of(0, 0, 0), value("cube 0 0 0 r2 ", 650));
        assertAbsent(cubes, Key.of(1, 2, 3));
        assertValue(cubes, Key.of(16, 0, 0), value("cube 16 0 0 r1 ", 900));
        assertValue(cubes, Key.of(-1, 5, -7), value("cube -1 5 -7 r1 ", 400));
        assertValue(columns, Key.of(0, 0), value("column 0 0 r2 ", 2100));
        assertValue(columns, Key.of(40, -3), value("column 40 -3 r1 ", 1200));
    }

    static ManifestBlock newest(byte[] m) {
        ManifestBlock best = null;
        for (int s = 0; s < 2; s++) {
            try {
                ManifestBlock x = ManifestBlock.decode(java.util.Arrays.copyOfRange(m, s * Format.SLOT_BYTES,
                        (s + 1) * Format.SLOT_BYTES), Format.SLOT_BYTES);
                if (best == null || x.sequence() > best.sequence()) {
                    best = x;
                }
            } catch (FormatException e) {
                // an empty slot
            }
        }
        assertNotNull(best, "no valid manifest slot");
        return best;
    }

    static StorageConfig.Builder disk() {
        return StorageConfig.builder("test:regions").store(Fx.CUBES, null).store(Fx.COLUMNS, null)
                .writeCodec(StorageConfig.WriteCodec.STORED);
    }

    /**
     * A golden format 1.0 group opens read-only as it is, and the first writer open upgrades it in place with one
     * manifest write behind GROUP_ATOMIC (section 6.4.9): no region file is written, W starts at the old reservation,
     * and every value reads as the v1 library wrote it. Set {@code orthlib.upgradedV1Out} to keep the upgraded copy
     * there (the v1 library must then refuse it, by the incompat bit).
     */
    @Test
    void aGoldenV1GroupUpgradesInPlace(@TempDir Path dir) throws IOException {
        Path world = dir.resolve("world");
        Files.createDirectories(world.resolve("cubes"));
        Files.createDirectories(world.resolve("columns"));
        Map<String, byte[]> before = new LinkedHashMap<>();
        for (String f : ModelChecker.GOLDEN_V1) {
            byte[] b = ModelChecker.golden(f);
            before.put(f, b);
            Files.write(world.resolve(f), b);
        }
        ManifestBlock v1 = newest(before.get("regions.manifest"));
        assertEquals(0, v1.incompat(), "the golden group is not a 1.0 group");
        assertTrue(v1.ranges().isEmpty());
        try (StorageGroup g = StorageGroup.open(world, disk().readOnly(true).build())) {
            assertGolden(g);
            assertEquals(0, g.counters().scans(), "a 1.0 group was scanned");
        }
        assertArrayEquals(before.get("regions.manifest"), Files.readAllBytes(world.resolve("regions.manifest")),
                "a read-only open changed the manifest");
        Map<Path, AtomicInteger> writes = new ConcurrentHashMap<>();
        StorageConfig c = disk().listener(e -> {
            if (e.op() == IoEvent.Op.WRITE) {
                writes.computeIfAbsent(e.path(), k -> new AtomicInteger()).incrementAndGet();
            }
        }).build();
        try (StorageGroup g = StorageGroup.open(world, c)) {
            assertEquals(java.util.Set.of(world.resolve("regions.manifest")), writes.keySet(),
                    "the upgrade wrote more than the manifest: " + writes);
            assertEquals(0, g.counters().scans(), "a 1.0 group was scanned");
            ManifestBlock up = newest(Files.readAllBytes(world.resolve("regions.manifest")));
            assertEquals(Format.GROUP_ATOMIC, up.incompat());
            assertEquals(Format.MINOR, up.minor());
            assertEquals(v1.epochReservation(), up.decidedEpoch(), "W does not start at the 1.0 reservation");
            assertEquals(v1.group(), up.group());
            assertEquals(v1.stores(), up.stores());
            for (String f : ModelChecker.GOLDEN_V1) {
                if (!f.equals("regions.manifest")) {
                    assertArrayEquals(before.get(f), Files.readAllBytes(world.resolve(f)), f + " was rewritten");
                }
            }
            assertGolden(g);
        }
        ManifestBlock closed = newest(Files.readAllBytes(world.resolve("regions.manifest")));
        assertEquals(closed.epochReservation(), closed.decidedEpoch(), "a clean close did not set W = R");
        assertEquals(v1.epochReservation(), closed.decidedEpoch(), "W = R is not the next unused epoch");
        String out = System.getProperty("orthlib.upgradedV1Out");
        if (out != null) {
            copyTree(world, Path.of(out));
        }
        // An upgraded group commits rounds, survives a kill and reads back.
        try (StorageGroup g = StorageGroup.open(world, disk().build())) {
            assertCommitted(commit(g, Map.of(Key.of(0, 0, 0), value("after upgrade ", 500), KC,
                    value("new file ", 300))));
        }
        try (StorageGroup g = StorageGroup.open(world, disk().build())) {
            assertValue(g.store("cubes"), Key.of(0, 0, 0), value("after upgrade ", 500));
            assertValue(g.store("cubes"), KC, value("new file ", 300));
            assertValue(g.store("cubes"), Key.of(16, 0, 0), value("cube 16 0 0 r1 ", 900));
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var s = Files.walk(from)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path t = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(p, t, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ---------------------------------------------------------------- rule 5: no rollback without proof

    /**
     * A completed round whose file A released and truncated the space its older root named, and media damage in the
     * round's other file B; then an unclean open. Rolling the round back would leave A with no whole root, so a
     * writer open refuses (rule 5), a read-only open reads each file alone, and {@code recoverPerFile} recovers each
     * file alone. Returns the damaged state.
     */
    static PowerLossIo truncatedRoundWithMediaDamage() throws Exception {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io, b -> b.truncateMin(0));
        assertCommitted(commit(g, Map.of(KA, value("a big r1 ", 20_000), KB, value("b r1 ", 300))));
        Map<Key, byte[]> r2 = new HashMap<>();
        r2.put(KA, null);
        r2.put(KA2, value("a2 r2 ", 300));
        r2.put(KB, value("b r2 ", 300));
        assertCommitted(commit(g, r2));
        long afterR2 = io.cacheBytes(FA).length;
        assertCommitted(commit(g, Map.of(KA2, value("a2 r3 ", 300), KB, value("b r3 ", 300))));
        long afterR3 = io.cacheBytes(FA).length;
        assertTrue(afterR3 < afterR2, "round 3 did not truncate A: " + afterR2 + " -> " + afterR3);
        PowerLossIo state = io.afterKill();
        g.close();
        // B's root of round 3 is damaged on the medium.
        int slot = Fx.root(state, FB, 0).sequence > Fx.root(state, FB, 1).sequence ? 0 : 1;
        state.corrupt(FB, (long) slot * Format.SLOT_BYTES + 40, new byte[] {0x55, 0x55});
        return state;
    }

    @Test
    void mediaDamageInATruncatedCompletedRoundRefusesTheRollback() throws Exception {
        PowerLossIo state = truncatedRoundWithMediaDamage();
        UnsafeRecoveryException e = assertThrows(UnsafeRecoveryException.class, () -> Fx.open(state.copy()));
        assertTrue(e.files().containsKey(FA), () -> "the refusal does not name A: " + e.files());
        try (StorageGroup g = Fx.open(state.copy(), b -> b.readOnly(true))) {
            assertValue(g.store("cubes"), KA2, value("a2 r3 ", 300));
            assertValue(g.store("cubes"), KB, value("b r2 ", 300));
            assertEquals(1, g.counters().refusedRollbacks());
        }
        PowerLossIo per = state.copy();
        try (StorageGroup g = Fx.open(per, b -> b.recoverPerFile(e.epoch()))) {
            assertEquals(1, g.counters().refusedRollbacks());
            assertValue(g.store("cubes"), KA2, value("a2 r3 ", 300));
            assertValue(g.store("cubes"), KB, value("b r2 ", 300));
            assertCommitted(commit(g, Map.of(KA2, value("a2 r4 ", 300), KB, value("b r4 ", 300))));
        }
        try (StorageGroup g = Fx.open(per.afterPowerLoss(new java.util.BitSet(), false))) {
            assertValue(g.store("cubes"), KA2, value("a2 r4 ", 300));
            assertValue(g.store("cubes"), KB, value("b r4 ", 300));
        }
    }

    @Test
    void findsARollbackWithoutProof() throws Exception {
        PowerLossIo state = truncatedRoundWithMediaDamage();
        try (StorageGroup g = Fx.open(state, b -> b.plantBug(PlantedBug.ROLLBACK_WITHOUT_PROOF))) {
            ReadResult r = g.store("cubes").read(KA2);
            boolean lost = !(r instanceof ReadResult.Present p && java.util.Arrays.equals(p.value(),
                    value("a2 r3 ", 300)));
            System.out.println("planted ROLLBACK_WITHOUT_PROOF: A reads " + r);
            assertTrue(lost, "the rollback without proof kept A whole; the test does not reach rule 5");
        }
    }

    // ---------------------------------------------------------------- files from different moments

    /**
     * Two processes go on from the same unclean state with different rounds of the same epoch: one writes A and B,
     * the other C and D. A copied folder then holds A from the first, C from the second, and B and D from before. Both
     * A and C carry the round's epoch and a count of 2. With {@code sameTag} the two processes also take the same
     * session tag, so only the digest tells that they are not one round; otherwise the tags tell first.
     */
    static PowerLossIo filesFromDifferentMoments() throws Exception {
        return filesFromDifferentMoments(true);
    }

    static PowerLossIo filesFromDifferentMoments(boolean sameTag) throws Exception {
        java.util.function.UnaryOperator<StorageConfig.Builder> tags = sameTag ? b -> b.sessionTagsForTests(() -> 77)
                : b -> b;
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        assertCommitted(commit(g, Map.of(KA, value("a r1 ", 300), KB, value("b r1 ", 300), KC, value("c r1 ", 300),
                KD, value("d r1 ", 300))));
        PowerLossIo base = io.afterKill();
        g.close();
        PowerLossIo x = base.copy();
        StorageGroup gx = Fx.open(x, tags);
        assertCommitted(commit(gx, Map.of(KA, value("a x ", 300), KB, value("b x ", 300))));
        PowerLossIo xs = x.afterKill();
        gx.close();
        PowerLossIo y = base.copy();
        StorageGroup gy = Fx.open(y, tags);
        assertCommitted(commit(gy, Map.of(KC, value("c y ", 300), KD, value("d y ", 300))));
        PowerLossIo ys = y.afterKill();
        gy.close();
        RootBlock ax = newestRoot(xs, FA);
        RootBlock cy = newestRoot(ys, FC);
        assertEquals(ax.epoch, cy.epoch, "the two rounds did not take the same epoch");
        assertEquals(ax.roundFiles, cy.roundFiles);
        assertNotEquals(ax.roundDigest, cy.roundDigest);
        PowerLossIo z = xs.copy();
        z.transplant(base, FB);
        z.transplant(ys, FC);
        return z;
    }

    static RootBlock newestRoot(PowerLossIo io, Path f) throws FormatException {
        RootBlock a = null;
        for (int s = 0; s < 2; s++) {
            try {
                RootBlock r = Fx.root(io, f, s);
                if (a == null || r.sequence > a.sequence) {
                    a = r;
                }
            } catch (FormatException e) {
                // empty slot
            }
        }
        if (a == null) {
            throw new FormatException("no root in " + f);
        }
        return a;
    }

    @Test
    void filesFromDifferentSessionsAreForeign() throws Exception {
        PowerLossIo z = filesFromDifferentMoments(false);
        assertThrows(ForeignEpochException.class, () -> Fx.open(z.copy()));
        try (StorageGroup g = Fx.open(z.copy(), b -> b.readOnly(true))) {
            assertEquals(1, g.counters().foreignRefusals());
            assertEquals(0, g.counters().refusedRollbacks());
        }
    }

    @Test
    void filesFromDifferentMomentsRefuseTheOpen() throws Exception {
        PowerLossIo z = filesFromDifferentMoments();
        UnsafeRecoveryException e = assertThrows(UnsafeRecoveryException.class, () -> Fx.open(z.copy()));
        assertFalse(e.files().isEmpty());
        try (StorageGroup g = Fx.open(z.copy(), b -> b.recoverPerFile(e.epoch()))) {
            // Each file alone: what each holds.
            assertValue(g.store("cubes"), KA, value("a x ", 300));
            assertValue(g.store("cubes"), KB, value("b r1 ", 300));
            assertValue(g.store("cubes"), KC, value("c y ", 300));
            assertValue(g.store("cubes"), KD, value("d r1 ", 300));
        }
    }

    @Test
    void findsACountWithoutTheDigest() throws Exception {
        PowerLossIo z = filesFromDifferentMoments();
        try (StorageGroup g = Fx.open(z, b -> b.plantBug(PlantedBug.COUNT_WITHOUT_DIGEST))) {
            System.out.println("planted COUNT_WITHOUT_DIGEST: the open decided a round of A and C, with B and D old");
            assertValue(g.store("cubes"), KA, value("a x ", 300));
            assertValue(g.store("cubes"), KC, value("c y ", 300));
            assertValue(g.store("cubes"), KB, value("b r1 ", 300));
        }
    }

    // ---------------------------------------------------------------- rule 6: a manifest restored alone

    /** The files after six rounds, with the manifest of the moment after the first (an epoch block of two). */
    static PowerLossIo manifestRestoredAlone(boolean cleanOld) throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io, b -> b.epochBlock(2));
        assertCommitted(commit(g, Map.of(KA, value("a r1 ", 300), KB, value("b r1 ", 300))));
        PowerLossIo old;
        if (cleanOld) {
            g.close();
            old = io.afterKill();
            g = Fx.open(io, b -> b.epochBlock(2));
        } else {
            old = io.afterKill();
        }
        for (int i = 2; i <= 6; i++) {
            assertCommitted(commit(g, Map.of(KA, value("a r" + i + " ", 300), KB, value("b r" + i + " ", 300))));
        }
        g.close();
        PowerLossIo now = io.afterKill();
        now.transplant(old, MANIFEST);
        return now;
    }

    @Test
    void aManifestRestoredAloneRefusesWriting() throws IOException {
        // Unclean: the scan meets roots at or above R, and a writer open refuses with the file named.
        PowerLossIo unclean = manifestRestoredAlone(false);
        ForeignEpochException e = assertThrows(ForeignEpochException.class, () -> Fx.open(unclean.copy(),
                b -> b.epochBlock(2)));
        assertNotNull(e.file());
        try (StorageGroup g = Fx.open(unclean.copy(), b -> b.readOnly(true))) {
            assertValue(g.store("cubes"), KA, value("a r6 ", 300));
        }
        // Clean: no scan; the first file that recovers a root from the future makes the group refuse writing, and
        // reads go on.
        PowerLossIo clean = manifestRestoredAlone(true);
        try (StorageGroup g = Fx.open(clean, b -> b.epochBlock(2))) {
            assertValue(g.store("cubes"), KA, value("a r6 ", 300));
            RoundResult r = commit(g, Map.of(KA, value("a r7 ", 300)));
            assertFalse(r.allCommitted());
            Throwable t = r.files().get(0).failure();
            assertInstanceOf(RoundRefusedException.class, t, () -> "not refused: " + t);
            assertInstanceOf(ForeignEpochException.class, t.getCause());
            assertValue(g.store("cubes"), KA, value("a r6 ", 300));
            assertValue(g.store("cubes"), KB, value("b r6 ", 300));
            RoundResult again = commit(g, Map.of(KC, value("c ", 300)));
            assertFalse(again.allCommitted(), "a later round wrote after rule 6");
        }
    }

    /**
     * A clean manifest restored alone, rounds on files that hold no foreign root (C alone, then C
     * and D), and a kill after C's root write in the second. The foreign roots of A and B reuse no epoch silently: a
     * root carries its session's tag, so the unclean open refuses (rule 6) instead of deciding the old round of A and
     * B and leaving C torn. Returns what the next open sees, or the refusal.
     */
    static Object restoredManifestThenATornRound(PlantedBug bug) throws Exception {
        PowerLossIo base = manifestRestoredAlone(true);
        // The default epoch block: R then lies past the foreign epochs.
        java.util.function.UnaryOperator<StorageConfig.Builder> cfg = b -> b.plantBug(bug);
        PowerLossIo dry = base.copy();
        tornRun(dry, cfg);
        int lastC = -1;
        for (int i = 0; i < dry.ops().size(); i++) {
            if (dry.ops().get(i).equals("write " + FC)) {
                lastC = i;
            }
        }
        assertTrue(lastC > 0);
        PowerLossIo io = base.copy();
        io.crashAt(lastC + 1);
        assertThrows(PowerLossIo.Crash.class, () -> tornRun(io, cfg));
        PowerLossIo state = io.afterKill();
        try (StorageGroup g = Fx.open(state, cfg)) {
            Store s = g.store("cubes");
            return java.util.List.of(s.read(KC), s.read(KD));
        } catch (ForeignEpochException e) {
            return e;
        }
    }

    private static void tornRun(PowerLossIo io, java.util.function.UnaryOperator<StorageConfig.Builder> cfg)
            throws IOException {
        StorageGroup g = Fx.open(io, cfg);
        assertCommitted(commit(g, Map.of(KC, value("c s3a ", 300))));
        Map<Key, byte[]> cd = new LinkedHashMap<>();
        cd.put(KC, value("c s3b ", 300));
        cd.put(KD, value("d s3b ", 300));
        commit(g, cd);
        g.close();
    }

    @Test
    void aCleanManifestRestoredAloneRefusesBeforeATornRoundIsHidden() throws Exception {
        Object seen = restoredManifestThenATornRound(PlantedBug.NONE);
        assertInstanceOf(ForeignEpochException.class, seen, () -> "the open did not refuse: " + seen);
        assertTrue(((ForeignEpochException) seen).getMessage().contains("session"), () -> "" + seen);
    }

    @Test
    void findsRule6WithoutTheSessionTags() throws Exception {
        Object seen = restoredManifestThenATornRound(PlantedBug.IGNORE_SESSION_TAGS);
        assertInstanceOf(java.util.List.class, seen, () -> "the planted open refused: " + seen);
        java.util.List<?> cd = (java.util.List<?>) seen;
        ReadResult c = (ReadResult) cd.get(0);
        ReadResult d = (ReadResult) cd.get(1);
        // Torn: C has the second round, D has nothing.
        assertInstanceOf(ReadResult.Present.class, c);
        assertTrue(new String(((ReadResult.Present) c).value(), 0, 6).equals("c s3b "), "C: " + c);
        assertInstanceOf(ReadResult.Absent.class, d);
        System.out.println("planted IGNORE_SESSION_TAGS: a torn round of C and D after a manifest restored alone");
    }

    static final Key KE = Key.of(64, 0, 0);

    /**
     * File E holds a round-1 root, then a foreign root of epoch 6 from a session the restored manifest never saw. The
     * first session after the restore reuses epochs from 2 and aborts a round of C and D at epoch 6. The range must
     * not void E's foreign root silently: recovery applies rule 6 before the ranges.
     */
    static StorageGroup abortAtAForeignEpoch(PlantedBug bug) throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        assertCommitted(commit(g, Map.of(KA, value("a r1 ", 300), KE, value("e r1 ", 300))));
        g.close();
        PowerLossIo old = io.afterKill();
        g = Fx.open(io);
        for (int i = 2; i <= 5; i++) {
            assertCommitted(commit(g, Map.of(KA, value("a r" + i + " ", 300))));
        }
        assertCommitted(commit(g, Map.of(KA, value("a r6 ", 300), KE, value("e r6 ", 300))));
        g.close();
        PowerLossIo now = io.afterKill();
        now.transplant(old, MANIFEST);
        StorageGroup h = Fx.open(now, b -> b.plantBug(bug));
        // D exists first, so that its failed force fails a data commit, not its creation.
        assertCommitted(commit(h, Map.of(KC, value("c2 ", 300), KD, value("d2 ", 300))));
        for (int i = 3; i <= 5; i++) {
            assertCommitted(commit(h, Map.of(KC, value("c" + i + " ", 300))));
        }
        now.failForcesOf(cubeFile(3, 0, 0));
        assertFalse(commit(h, Map.of(KC, value("c6 ", 300), KD, value("d6 ", 300))).allCommitted());
        now.healForces(cubeFile(3, 0, 0));
        assertEquals(List.of(new ManifestBlock.Range(6, 7)), newest(now.cacheBytes(MANIFEST)).ranges());
        return h;
    }

    @Test
    void anAbortNeverVoidsAForeignRootSilently() throws Exception {
        try (StorageGroup g = abortAtAForeignEpoch(PlantedBug.NONE)) {
            g.store("cubes").read(KE);
            assertEquals(1, g.counters().foreignRefusals(), "recovery did not refuse E's foreign root");
            RoundResult r = commit(g, Map.of(KC, value("c7 ", 300)));
            assertInstanceOf(RoundRefusedException.class, r.files().get(0).failure());
        }
        try (StorageGroup g = abortAtAForeignEpoch(PlantedBug.VOID_BEFORE_RULE_6)) {
            assertValue(g.store("cubes"), KE, value("e r1 ", 300));
            assertEquals(0, g.counters().foreignRefusals());
            assertCommitted(commit(g, Map.of(KC, value("c7 ", 300))));
            System.out.println("planted VOID_BEFORE_RULE_6: this session's range voided E's foreign root of epoch 6");
        }
    }

    /**
     * Once a session after a restore has taken epochs past the foreign ones and closed cleanly, R lies past every
     * foreign epoch, so the epoch rule
     * cannot tell them any more. The session tag still does.
     */
    @Test
    void aForeignRootIsFoundInALaterSessionByItsTag() throws Exception {
        for (PlantedBug bug : new PlantedBug[] {PlantedBug.NONE, PlantedBug.IGNORE_SESSION_TAGS}) {
            PowerLossIo io = manifestRestoredAlone(true);
            try (StorageGroup g = Fx.open(io, b -> b.plantBug(bug))) {
                // Past the foreign epochs 5 and 6: the clean close then writes R = 8.
                for (int i = 2; i <= 7; i++) {
                    assertCommitted(commit(g, Map.of(KC, value("c" + i + " ", 300))));
                }
            }
            try (StorageGroup g = Fx.open(io, b -> b.plantBug(bug))) {
                assertValue(g.store("cubes"), KA, value("a r6 ", 300));
                RoundResult r = commit(g, Map.of(KC, value("c2 ", 300)));
                if (bug == PlantedBug.NONE) {
                    assertEquals(1, g.counters().foreignRefusals());
                    assertInstanceOf(RoundRefusedException.class, r.files().get(0).failure());
                } else {
                    assertEquals(0, g.counters().foreignRefusals());
                    assertTrue(r.allCommitted());
                    System.out.println("planted IGNORE_SESSION_TAGS: a later session takes A's foreign root as its own");
                }
            }
        }
    }

    // ---------------------------------------------------------------- the session list

    @Test
    void aFullSessionListIsCheckedByOneScanAndStartsAgain() throws IOException {
        PowerLossIo io = Fx.memory();
        int max = 3;
        for (int i = 0; i < 2 * max + 1; i++) {
            try (StorageGroup g = Fx.open(io, b -> b.maxSessionsForTests(max))) {
                ManifestBlock m = newest(io.cacheBytes(MANIFEST));
                int expectScans = m.sessions().size() == 1 && i > 0 ? 1 : 0;
                assertEquals(expectScans, g.counters().scans(), "open " + i + ": " + m.sessions());
                assertTrue(m.sessions().size() <= max);
                assertCommitted(commit(g, Map.of(KA, value("a" + i + " ", 300))));
            }
        }
        try (StorageGroup g = Fx.open(io)) {
            assertValue(g.store("cubes"), KA, value("a" + (2 * max) + " ", 300));
        }
    }

    @Test
    void aFullSessionListFindsAForeignRootByItsScan() throws IOException {
        PowerLossIo io = manifestRestoredAlone(true);
        // The restored manifest lists the first session alone; with room for one, the writer open scans.
        assertThrows(ForeignEpochException.class, () -> Fx.open(io, b -> b.epochBlock(2).maxSessionsForTests(1)));
    }

    /**
     * The limit of the session tags (section 6.4.7, rule 6): two copies of one clean group diverge, and in the original
     * the session list starts again (with room for one session, each open finds it full). A file of the other copy put
     * into the original afterwards has a root below the first listed session and below R, so neither its epoch nor its
     * tag is checked: the group takes it as its own. The control, whose list never started again, refuses it.
     */
    @Test
    void aFileFromADivergedCopyIsTrustedOnceTheSessionListStartsAgain() throws Exception {
        for (boolean again : new boolean[] {true, false}) {
            String label = again ? "list started again" : "control, full list";
            PowerLossIo io = Fx.memory();
            StorageGroup g = Fx.open(io);
            assertCommitted(commit(g, Map.of(KA, value("a r1 ", 300), KB, value("b r1 ", 300))));
            g.close();
            PowerLossIo base = io.afterKill();
            PowerLossIo other = base.copy();
            try (StorageGroup gx = Fx.open(other)) {
                assertCommitted(commit(gx, Map.of(KA, value("a other ", 300))));
            }
            PowerLossIo otherState = other.afterKill();
            PowerLossIo orig = base.copy();
            java.util.function.UnaryOperator<StorageConfig.Builder> cfg = again ? b -> b.maxSessionsForTests(1)
                    : b -> b;
            try (StorageGroup g1 = Fx.open(orig, cfg)) {
                assertCommitted(commit(g1, Map.of(KB, value("b r2 ", 300))));
            }
            Fx.open(orig, cfg).close();
            PowerLossIo z = orig.afterKill();
            z.transplant(otherState, FA);
            ManifestBlock m = newest(z.cacheBytes(MANIFEST));
            long first = m.sessions().get(0).from();
            assertTrue(newestRoot(z, FA).epoch < first == again, label + ": A's root against the first session");
            try (StorageGroup h = Fx.open(z)) {
                assertValue(h.store("cubes"), KA, value("a other ", 300));
                assertValue(h.store("cubes"), KB, value("b r2 ", 300));
                RoundResult r = commit(h, Map.of(KA, value("a next ", 300)));
                if (again) {
                    assertTrue(r.allCommitted(), label);
                    assertEquals(0, h.counters().foreignRefusals(), label);
                } else {
                    assertInstanceOf(RoundRefusedException.class, r.files().get(0).failure(), label);
                    assertEquals(1, h.counters().foreignRefusals(), label);
                }
            }
        }
    }

    // ---------------------------------------------------------------- close, the override

    /**
     * A clean close whose manifest write fails leaves the group unclean, and counts in {@code closeFailures}: on the
     * force executor, and inline when that executor is already shut down.
     */
    @Test
    void aFailedCleanCloseIsCounted() throws IOException {
        for (boolean shutDown : new boolean[] {false, true}) {
            PowerLossIo io = Fx.memory();
            java.util.concurrent.ExecutorService forces = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                StorageGroup g = Fx.open(io, b -> b.forceExecutor(forces));
                assertCommitted(commit(g, Map.of(KA, value("a ", 300))));
                if (shutDown) {
                    forces.shutdown();
                }
                io.failWritesOf(MANIFEST);
                g.close();
                assertEquals(1, g.counters().closeFailures(), "shut down " + shutDown);
                io.healWrites(MANIFEST);
                try (StorageGroup h = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false))) {
                    assertEquals(1, h.counters().scans(), "the failed close left the group clean");
                    assertEquals(0, h.counters().closeFailures());
                    assertValue(h.store("cubes"), KA, value("a ", 300));
                }
            } finally {
                forces.shutdownNow();
            }
        }
    }

    @Test
    void aCloseWithTheForceExecutorShutDownStillClosesCleanly() throws IOException {
        PowerLossIo io = Fx.memory();
        java.util.concurrent.ExecutorService forces = java.util.concurrent.Executors.newFixedThreadPool(2);
        StorageGroup g = Fx.open(io, b -> b.forceExecutor(forces));
        assertCommitted(commit(g, Map.of(KA, value("a ", 300))));
        forces.shutdown();
        g.close();
        ManifestBlock m = newest(io.cacheBytes(MANIFEST));
        assertEquals(m.epochReservation(), m.decidedEpoch(), "the clean close was dropped");
        try (StorageGroup h = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false))) {
            assertEquals(0, h.counters().scans(), "the next open was unclean");
        }
    }

    @Test
    void theOverrideAppliesToTheRefusedEpochOnly() throws Exception {
        PowerLossIo state = truncatedRoundWithMediaDamage();
        UnsafeRecoveryException e = assertThrows(UnsafeRecoveryException.class, () -> Fx.open(state.copy()));
        assertThrows(UnsafeRecoveryException.class, () -> Fx.open(state.copy(),
                b -> b.recoverPerFile(e.epoch() + 1)));
        try (StorageGroup g = Fx.open(state.copy(), b -> b.recoverPerFile(e.epoch()))) {
            assertEquals(1, g.counters().refusedRollbacks());
        }
    }

    // ---------------------------------------------------------------- limits and costs

    @Test
    void aRoundOverTheFileLimitIsRefusedBeforeAnythingIsWritten() throws IOException {
        PowerLossIo io = Fx.memory();
        try (StorageGroup g = Fx.open(io)) {
            int before = io.ops().size();
            Store s = g.store("cubes");
            Map<Key, byte[]> puts = new LinkedHashMap<>();
            for (int i = 0; i <= Format.MAX_ROUND_FILES; i++) {
                puts.put(Key.of(16 * (i % 256), 16 * (i / 256), 0), value("v ", 10));
            }
            RoundResult r = commit(g, s, puts);
            assertEquals(Format.MAX_ROUND_FILES + 1, r.files().size());
            assertTrue(r.files().stream().noneMatch(RoundResult.FileResult::committed));
            assertInstanceOf(RoundRefusedException.class, r.files().get(0).failure());
            assertEquals(before, io.ops().size(), "a refused round wrote: " + io.ops().subList(before,
                    io.ops().size()));
        }
    }

    /**
     * The common path costs no extra force: a round of n files that exist forces each once, and writes neither the
     * manifest nor anything else; a clean close writes the manifest once.
     */
    @Test
    void aRoundCostsOneForcePerFileAndNothingMore() throws IOException {
        PowerLossIo io = Fx.memory();
        Map<String, AtomicInteger> ops = new ConcurrentHashMap<>();
        boolean[] counting = {false};
        StorageGroup g = Fx.open(io, b -> b.listener(e -> {
            if (counting[0]) {
                String k = e.op() + " " + (e.path().getFileName().toString().endsWith(".region") ? "region"
                        : e.path().getFileName().toString());
                ops.computeIfAbsent(k, x -> new AtomicInteger()).incrementAndGet();
            }
        }));
        assertCommitted(commit(g, Map.of(KA, value("a0 ", 300), KB, value("b0 ", 300), KC, value("c0 ", 300))));
        counting[0] = true;
        int rounds = 20;
        for (int i = 1; i <= rounds; i++) {
            assertCommitted(commit(g, Map.of(KA, value("a" + i + " ", 300), KB, value("b" + i + " ", 300), KC,
                    value("c" + i + " ", 300))));
        }
        counting[0] = false;
        Map<String, Integer> seen = new java.util.TreeMap<>();
        ops.forEach((k, v) -> seen.put(k, v.get()));
        System.out.println("ops of " + rounds + " rounds of 3 files: " + seen);
        assertEquals(3 * rounds, seen.getOrDefault("FORCE region", 0), seen.toString());
        assertEquals(0, seen.keySet().stream().filter(k -> k.contains(StorageGroup.MANIFEST)).count(),
                "a round touched the manifest: " + seen);
        assertEquals(0, seen.getOrDefault("SYNC_DIRECTORY " + "cubes", 0));
        StorageGroup.Counters c = g.counters();
        assertEquals(0, c.abortedRounds());
        assertEquals(0, c.pendingAborts());
        assertEquals(0, c.scans());
        g.close();
    }

    /** An unclean open scans once, and counts it. */
    @Test
    void anUncleanOpenScansOnceAndACleanOneNever() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        assertCommitted(commit(g, Map.of(KA, value("a ", 300), KB, value("b ", 300))));
        PowerLossIo killed = io.afterKill();
        g.close();
        try (StorageGroup h = Fx.open(killed)) {
            assertEquals(1, h.counters().scans());
            assertValue(h.store("cubes"), KA, value("a ", 300));
        }
        try (StorageGroup h = Fx.open(killed)) {
            assertEquals(0, h.counters().scans(), "a cleanly closed group was scanned");
        }
    }

    /** A note that cannot be written leaves the abort pending; the next round writes it first, then commits. */
    @Test
    void aPendingAbortIsWrittenByTheNextRound() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        assertCommitted(commit(g, Map.of(KA, value("a1 ", 300), KB, value("b1 ", 300))));
        io.failWritesOf(FB);
        io.failWritesOf(MANIFEST);
        RoundResult r = commit(g, Map.of(KA, value("a2 ", 300), KB, value("b2 ", 300)));
        assertFalse(r.allCommitted());
        StorageGroup.Counters c = g.counters();
        assertEquals(1, c.abortedRounds());
        assertEquals(1, c.pendingAborts());
        assertTrue(g.abortPending());
        RoundResult refused = commit(g, Map.of(KA, value("a3 ", 300)));
        assertInstanceOf(RoundRefusedException.class, refused.files().get(0).failure());
        io.healWrites(MANIFEST);
        io.healWrites(FB);
        assertCommitted(commit(g, Map.of(KA, value("a4 ", 300))));
        assertFalse(g.abortPending());
        assertValue(g.store("cubes"), KB, value("b1 ", 300));
        ManifestBlock m = newest(io.cacheBytes(MANIFEST));
        assertEquals(1, m.ranges().size(), "the note is not in the manifest: " + m.ranges());
        g.close();
        try (StorageGroup h = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false))) {
            assertValue(h.store("cubes"), KA, value("a4 ", 300));
            assertValue(h.store("cubes"), KB, value("b1 ", 300));
        }
    }

    // ---------------------------------------------------------------- bounding the ranges (section 6.4.8)

    /**
     * Aborts {@code n} rounds that each create a file which never commits again, so that every range keeps a holder,
     * with a committed round between them so that the ranges do not touch and merge. File B exists first, so that its
     * failed force fails a data commit and not its creation.
     */
    static void abortRoundsThatKeepTheirRanges(PowerLossIo io, StorageGroup g, int n) throws IOException {
        assertCommitted(commit(g, Map.of(KB, value("b ", 300))));
        for (int i = 0; i < n; i++) {
            io.failForcesOf(FB);
            RoundResult r = commit(g, Map.of(KB, value("b" + i + " ", 300), Key.of(16 * (i + 3), 0, 0),
                    value("n" + i + " ", 300)));
            assertFalse(r.allCommitted(), "round " + i + " committed with a failed force");
            io.healForces(FB);
            assertFalse(g.abortPending(), "the note of round " + i + " is pending");
            assertCommitted(commit(g, Map.of(KB, value("k" + i + " ", 300))));
            int ranges = newest(io.cacheBytes(MANIFEST)).ranges().size();
            assertTrue(ranges <= Format.MAX_RANGES, ranges + " ranges after round " + i);
        }
    }

    static void assertAbortedRounds(StorageGroup g, int n) throws IOException {
        Store cubes = g.store("cubes");
        assertValue(cubes, KB, value("k" + (n - 1) + " ", 300));
        for (int i = 0; i < n; i++) {
            assertAbsent(cubes, Key.of(16 * (i + 3), 0, 0));
        }
    }

    @Test
    void aFullListOfRangesIsCompactedInTheSession() throws IOException {
        PowerLossIo io = Fx.memory();
        StorageGroup g = Fx.open(io);
        int n = Format.MAX_RANGES + 12;
        abortRoundsThatKeepTheirRanges(io, g, n);
        StorageGroup.Counters c = g.counters();
        assertEquals(n, c.abortedRounds());
        assertTrue(c.scans() >= 1, "the full list was not compacted by a scan");
        assertTrue(newest(io.cacheBytes(MANIFEST)).ranges().size() < 64, "the compaction kept the ranges");
        assertAbortedRounds(g, n);
        for (PowerLossIo after : new PowerLossIo[] {io.afterPowerLoss(new java.util.BitSet(), false), io.afterKill()}) {
            try (StorageGroup h = Fx.open(after)) {
                assertAbortedRounds(h, n);
                assertCommitted(commit(h, Map.of(KA, value("a ", 300))));
            }
        }
        g.close();
    }

    @Test
    void aWriterOpenCompactsMoreThan64Ranges() throws IOException {
        PowerLossIo io = Fx.memory();
        int n = StorageGroup.COMPACT_AT + 6;
        try (StorageGroup g = Fx.open(io)) {
            abortRoundsThatKeepTheirRanges(io, g, n);
            assertEquals(n, newest(io.cacheBytes(MANIFEST)).ranges().size());
        }
        try (StorageGroup g = Fx.open(io)) {
            assertEquals(1, g.counters().scans(), "a clean open with too many ranges did not scan");
            assertTrue(newest(io.cacheBytes(MANIFEST)).ranges().isEmpty(), "the open kept the ranges");
            assertAbortedRounds(g, n);
        }
        try (StorageGroup h = Fx.open(io.afterPowerLoss(new java.util.BitSet(), false))) {
            assertAbortedRounds(h, n);
        }
    }

    /**
     * A compaction at a writer open that cannot make a file durable counts in {@code compactionFailures} and keeps the
     * ranges that file may hide; once the file heals, the next open compacts them.
     */
    @Test
    void aFailedCompactionAtOpenIsCounted() throws IOException {
        PowerLossIo io = Fx.memory();
        int n = StorageGroup.COMPACT_AT + 6;
        try (StorageGroup g = Fx.open(io)) {
            abortRoundsThatKeepTheirRanges(io, g, n);
        }
        Path first = cubeFile(3, 0, 0); // created by the first aborted round, which voids its only root
        io.failForcesOf(first);
        try (StorageGroup g = Fx.open(io)) {
            assertEquals(1, g.counters().compactionFailures(), "the failed compaction was silent");
            assertFalse(newest(io.cacheBytes(MANIFEST)).ranges().isEmpty(), "the ranges the file may hide were dropped");
            assertAbortedRounds(g, n);
        }
        io.healForces(first);
        try (StorageGroup g = Fx.open(io)) {
            assertEquals(0, g.counters().compactionFailures());
            assertTrue(newest(io.cacheBytes(MANIFEST)).ranges().isEmpty(), "the open kept the ranges");
            assertAbortedRounds(g, n);
        }
    }
}
