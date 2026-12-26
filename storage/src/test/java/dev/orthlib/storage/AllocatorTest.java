package dev.orthlib.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The free map of a region file: rebuilding it from a root's extents, best-fit allocation, release with coalescing,
 * and a seeded property test that the commit protocol (allocate, then commit or fail and rebuild) never hands out a
 * unit the durable root names.
 */
class AllocatorTest {
    private static final int START = Format.DATA_START_UNIT;

    private static Allocator rebuild(long... extents) throws FormatException {
        return Allocator.rebuild(extents, extents.length);
    }

    // ---- Rebuild ----

    @Test
    void rebuildWithNoExtentsIsAnEmptyDataArea() throws FormatException {
        Allocator a = rebuild();
        assertEquals(START, a.tail());
        assertEquals(0, a.freeBelowTail());
        assertEquals(0, a.freeExtents());
    }

    @Test
    void rebuildTakesGapsAsFreeAndTheEndOfTheLastExtentAsTheTail() throws FormatException {
        // Used: [128, 138), [140, 145), [150, 151). Free: [138, 140) and [145, 150).
        Allocator a = rebuild(Allocator.extent(150, 1), Allocator.extent(128, 10), Allocator.extent(140, 5));
        assertEquals(151, a.tail());
        assertEquals(2, a.freeExtents());
        assertEquals(7, a.freeBelowTail());
        assertTrue(a.anyFree(138, 2));
        assertTrue(a.anyFree(139, 1));
        assertTrue(a.anyFree(147, 1));
        assertFalse(a.anyFree(128, 10));
        assertFalse(a.anyFree(140, 5));
        assertFalse(a.anyFree(150, 1));
        assertTrue(a.anyFree(151, 1));
        assertTrue(a.anyFree(149, 5));
    }

    @Test
    void rebuildFromAdjacentExtentsHasNoGap() throws FormatException {
        Allocator a = rebuild(Allocator.extent(128, 13), Allocator.extent(141, 13), Allocator.extent(154, 1));
        assertEquals(155, a.tail());
        assertEquals(0, a.freeExtents());
    }

    @Test
    void rebuildFromAGapAtTheFirstDataUnit() throws FormatException {
        Allocator a = rebuild(Allocator.extent(130, 3));
        assertEquals(133, a.tail());
        assertEquals(2, a.freeBelowTail());
        assertEquals(START, a.allocate(2));
    }

    @Test
    void rebuildReadsOnlyTheFirstCountExtents() throws FormatException {
        long[] e = {Allocator.extent(128, 4), Allocator.extent(128, 4)};
        assertEquals(132, Allocator.rebuild(e, 1).tail());
        assertThrows(FormatException.class, () -> Allocator.rebuild(e, 2));
    }

    @Test
    void rebuildRefusesOverlappingExtents() {
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(128, 10), Allocator.extent(137, 10)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(128, 10), Allocator.extent(128, 1)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(128, 10), Allocator.extent(128, 10)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(140, 20), Allocator.extent(150, 2)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(200, 5), Allocator.extent(150, 51)));
    }

    @Test
    void rebuildRefusesExtentsBelowTheDataArea() {
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(START - 1, 2)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(0, 5)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(100, 5), Allocator.extent(200, 5)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(1, 1)));
    }

    @Test
    void rebuildRefusesAnExtentPastTheLargestFile() {
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(0xFFFF_FFF0, 0x20)));
        assertThrows(FormatException.class, () -> rebuild(Allocator.extent(0xFFFF_FFFF, 2)));
    }

    @Test
    void extentPacksStartAndLength() {
        assertEquals(1L << 32 | 2, Allocator.extent(1, 2));
        assertEquals(128L << 32 | 0xFFFF_FFFFL, Allocator.extent(128, -1));
    }

    // ---- Allocate ----

    @Test
    void allocateTakesTheSmallestFreeExtentThatFits() throws FormatException {
        // Free: [138, 140) and [145, 150); tail 151.
        Allocator a = rebuild(Allocator.extent(128, 10), Allocator.extent(140, 5), Allocator.extent(150, 1));
        assertEquals(145, a.allocate(3));
        assertEquals(2, a.freeExtents());
        assertEquals(4, a.freeBelowTail());
        assertEquals(138, a.allocate(2));
        assertEquals(148, a.allocate(2));
        assertEquals(0, a.freeBelowTail());
        assertEquals(0, a.freeExtents());
        assertEquals(151, a.tail());
        assertEquals(151, a.allocate(1));
        assertEquals(152, a.tail());
    }

    @Test
    void allocateIsBestFitNotFirstFit() throws FormatException {
        // Free: [138, 148) (10 units) and [150, 152) (2 units). A 2-unit request takes the higher, exact extent.
        Allocator a = rebuild(Allocator.extent(128, 10), Allocator.extent(148, 2), Allocator.extent(152, 1));
        assertEquals(150, a.allocate(2));
        assertEquals(138, a.allocate(8));
        assertEquals(146, a.allocate(2));
        assertEquals(0, a.freeExtents());
    }

    @Test
    void allocateBreaksASizeTieByTheLowestStart() throws FormatException {
        // Free: [133, 136), [140, 143) and [146, 149), all 3 units; tail 150.
        Allocator a = rebuild(Allocator.extent(128, 5), Allocator.extent(136, 4), Allocator.extent(143, 3),
                Allocator.extent(149, 1));
        assertEquals(133, a.allocate(3));
        assertEquals(140, a.allocate(2));
        // [142, 143) is now the smallest free extent; a 1-unit request takes it, not the lower part of [146, 149).
        assertEquals(142, a.allocate(1));
        assertEquals(146, a.allocate(3));
        assertEquals(150, a.allocate(1));
    }

    @Test
    void allocateFallsBackToTheTailWhenNoGapFits() throws FormatException {
        Allocator a = rebuild(Allocator.extent(128, 10), Allocator.extent(140, 5));
        assertEquals(145, a.tail());
        assertEquals(145, a.allocate(3));
        assertEquals(148, a.tail());
        assertEquals(2, a.freeBelowTail());
        assertEquals(148, a.allocate(3));
        assertEquals(138, a.allocate(2));
        assertEquals(151, a.tail());
    }

    @Test
    void allocateFromAnEmptyFileStartsAtTheDataArea() throws FormatException {
        Allocator a = rebuild();
        assertEquals(START, a.allocate(13));
        assertEquals(START + 13, a.allocate(1));
        assertEquals(START + 14, a.tail());
    }

    @Test
    void allocateRefusesANonPositiveSize() throws FormatException {
        Allocator a = rebuild();
        assertThrows(IllegalArgumentException.class, () -> a.allocate(0));
        assertThrows(IllegalArgumentException.class, () -> a.allocate(-1));
    }

    @Test
    void allocateKeepsTheRightRemainderOfAnInnerFreeExtent() throws FormatException {
        // Free: [138, 139) 1 unit, [145, 150) 5 units, [160, 170) 10 units. The tree root is the middle extent.
        Allocator a = rebuild(Allocator.extent(128, 10), Allocator.extent(139, 6), Allocator.extent(150, 10),
                Allocator.extent(170, 5));
        assertEquals(16, a.freeBelowTail());
        assertEquals(145, a.allocate(2));
        assertEquals(14, a.freeBelowTail());
        assertFalse(a.anyFree(150, 10), "the extent [150, 160) is used");
        assertTrue(a.anyFree(147, 3));
    }

    @Test
    void aFileBeyondTwoToTheThirtyFirstUnitsKeepsUnsignedOffsets() throws FormatException {
        Allocator a = rebuild(Allocator.extent(0xF000_0000, 1));
        assertEquals(0xF000_0001L, Integer.toUnsignedLong(a.tail()));
        assertEquals(0xF000_0000L - START, a.freeBelowTail());
        assertEquals(START, a.allocate(1));
        // A file whose extents reach the last unit, with no free extent: nothing more fits.
        Allocator b = rebuild(Allocator.extent(START, 0xFFFF_FFFF - START));
        assertEquals(0, b.freeBelowTail());
        assertThrows(IllegalStateException.class, () -> b.allocate(1));
    }

    @Test
    void rebuildOrdersStartsAsUnsignedUnits() throws FormatException {
        // A start at unit 2^31 is negative as a signed int; it must still sort after unit 200.
        Allocator a = rebuild(Allocator.extent(0x8000_0000, 1), Allocator.extent(200, 1));
        assertEquals(0x8000_0001L, a.tailUnits());
        assertFalse(a.anyFree(200, 1));
        assertFalse(a.anyFree(0x8000_0000, 1));
        assertEquals(0x8000_0000L - START - 1, a.freeBelowTail());
    }

    // ---- Release ----

    private static Allocator fiveBlocks() throws FormatException {
        return rebuild(Allocator.extent(128, 10), Allocator.extent(138, 10), Allocator.extent(148, 10),
                Allocator.extent(158, 10), Allocator.extent(168, 10));
    }

    @Test
    void releaseCoalescesWithBothNeighbours() throws FormatException {
        Allocator a = fiveBlocks();
        assertEquals(178, a.tail());
        a.release(138, 10);
        a.release(158, 10);
        assertEquals(2, a.freeExtents());
        assertEquals(20, a.freeBelowTail());
        a.release(148, 10);
        assertEquals(1, a.freeExtents());
        assertEquals(30, a.freeBelowTail());
        assertTrue(a.anyFree(138, 30));
        assertEquals(178, a.tail());
        assertEquals(138, a.allocate(30));
    }

    @Test
    void releaseCoalescesWithTheLowerNeighbourOnly() throws FormatException {
        Allocator a = fiveBlocks();
        a.release(138, 10);
        a.release(148, 5);
        assertEquals(1, a.freeExtents());
        assertEquals(15, a.freeBelowTail());
        assertFalse(a.anyFree(153, 5));
        assertTrue(a.anyFree(138, 15));
    }

    @Test
    void releaseCoalescesWithTheUpperNeighbourOnly() throws FormatException {
        Allocator a = fiveBlocks();
        a.release(148, 10);
        a.release(143, 5);
        assertEquals(1, a.freeExtents());
        assertEquals(15, a.freeBelowTail());
        assertTrue(a.anyFree(143, 15));
        assertFalse(a.anyFree(138, 5));
    }

    @Test
    void releaseNextToTheTailMovesTheTailDown() throws FormatException {
        Allocator a = fiveBlocks();
        a.release(168, 10);
        assertEquals(168, a.tail());
        assertEquals(0, a.freeBelowTail());
        assertEquals(0, a.freeExtents());
        a.release(138, 10);
        assertEquals(1, a.freeExtents());
        // The block above the gap ends at the tail, so the tail drops to its start and the gap stays free.
        a.release(158, 10);
        assertEquals(158, a.tail());
        assertEquals(1, a.freeExtents());
        a.release(148, 10);
        assertEquals(138, a.tail());
        assertEquals(0, a.freeExtents());
        assertEquals(0, a.freeBelowTail());
        a.release(128, 10);
        assertEquals(START, a.tail());
    }

    @Test
    void releaseOfAPartOfAnExtentIsAllowed() throws FormatException {
        Allocator a = fiveBlocks();
        a.release(140, 3);
        a.release(143, 3);
        assertEquals(1, a.freeExtents());
        assertEquals(6, a.freeBelowTail());
        assertTrue(a.anyFree(140, 6));
        assertFalse(a.anyFree(138, 2));
        assertFalse(a.anyFree(146, 2));
    }

    @Test
    void doubleReleaseThrows() throws FormatException {
        Allocator a = fiveBlocks();
        a.release(138, 10);
        assertThrows(IllegalStateException.class, () -> a.release(138, 10));
        assertThrows(IllegalStateException.class, () -> a.release(140, 2));
        assertThrows(IllegalStateException.class, () -> a.release(130, 10));
        assertThrows(IllegalStateException.class, () -> a.release(145, 10));
        assertThrows(IllegalStateException.class, () -> a.release(120 + 8, 20));
        assertEquals(10, a.freeBelowTail());
        a.release(168, 10);
        assertThrows(IllegalStateException.class, () -> a.release(168, 10));
    }

    @Test
    void releasePastTheTailOrOutsideTheDataAreaThrows() throws FormatException {
        Allocator a = fiveBlocks();
        assertThrows(IllegalStateException.class, () -> a.release(170, 20));
        assertThrows(IllegalStateException.class, () -> a.release(178, 1));
        assertThrows(IllegalStateException.class, () -> a.release(200, 1));
        assertThrows(IllegalStateException.class, () -> a.release(START - 1, 2));
        assertThrows(IllegalStateException.class, () -> a.release(0, 1));
        assertThrows(IllegalStateException.class, () -> a.release(140, 0));
        assertThrows(IllegalStateException.class, () -> a.release(140, -1));
        assertEquals(0, a.freeBelowTail());
        assertEquals(178, a.tail());
    }

    // ---- Property: never allocate what the durable root names ----

    private record Block(int start, int units) {
    }

    private static boolean overlaps(Block a, Block b) {
        return a.start < b.start + b.units && b.start < a.start + a.units;
    }

    private static Allocator rebuildFrom(List<Block> durable) throws FormatException {
        long[] e = new long[durable.size()];
        List<Block> shuffled = new ArrayList<>(durable);
        Collections.shuffle(shuffled, new Random(durable.size()));
        for (int i = 0; i < e.length; i++) {
            e[i] = Allocator.extent(shuffled.get(i).start, shuffled.get(i).units);
        }
        return Allocator.rebuild(e, e.length);
    }

    /**
     * Best fit over a bitmap of the used units: the start of the smallest free run below the tail that holds
     * {@code units}, the lowest of those that tie, else the tail.
     */
    private static int bestFit(boolean[] used, int units) {
        int tail = START;
        for (int u = used.length - 1; u >= START; u--) {
            if (used[u]) {
                tail = u + 1;
                break;
            }
        }
        int best = -1;
        int bestLen = Integer.MAX_VALUE;
        int u = START;
        while (u < tail) {
            if (used[u]) {
                u++;
                continue;
            }
            int start = u;
            while (u < tail && !used[u]) {
                u++;
            }
            int len = u - start;
            if (len >= units && len < bestLen) {
                best = start;
                bestLen = len;
            }
        }
        return best >= 0 ? best : tail;
    }

    private static void mark(boolean[] used, Block b, boolean value) {
        for (int u = b.start; u < b.start + b.units; u++) {
            used[u] = value;
        }
    }

    private static int blockSize(Random r) {
        return switch (r.nextInt(10)) {
            case 0 -> 40 + r.nextInt(160);
            case 1, 2, 3 -> 13 + r.nextInt(8);
            default -> 1 + r.nextInt(14);
        };
    }

    @Test
    void neverAllocatesWhatTheDurableRootNames() throws FormatException {
        int commits = 0;
        int failures = 0;
        int reusedGap = 0;
        int splits = 0;
        for (long seed = 1; seed <= 24; seed++) {
            Random r = new Random(seed * 0x9E3779B97F4A7C15L);
            List<Block> durable = new ArrayList<>();
            Allocator a = rebuildFrom(durable);
            boolean[] used = new boolean[1 << 17];
            for (int step = 0; step < 1500; step++) {
                // One commit: a few new records and pages, allocated before anything is released.
                List<Block> fresh = new ArrayList<>();
                int blocks = 1 + r.nextInt(4);
                for (int k = 0; k < blocks; k++) {
                    int units = blockSize(r);
                    int expected = bestFit(used, units);
                    int tailBefore = a.tail();
                    int extentsBefore = a.freeExtents();
                    int start = a.allocate(units);
                    Block b = new Block(start, units);
                    assertEquals(expected, start, "seed " + seed + " step " + step + ": not the best fit");
                    assertTrue(start >= START, "allocated inside the root slots");
                    for (Block d : durable) {
                        assertFalse(overlaps(b, d), "seed " + seed + " step " + step + ": " + b + " overlaps the "
                                + "durable " + d);
                    }
                    for (Block f : fresh) {
                        assertFalse(overlaps(b, f), "seed " + seed + " step " + step + ": " + b + " overlaps " + f);
                    }
                    if (start + units <= tailBefore) {
                        reusedGap++;
                        // A free extent larger than the request, with other free extents around it, is split.
                        if (extentsBefore >= 2 && start + units < tailBefore && !used[start + units]) {
                            splits++;
                        }
                    }
                    fresh.add(b);
                    mark(used, b, true);
                }
                if (r.nextInt(4) != 0) {
                    commits++;
                    // Durable: some old versions are replaced by the new blocks, or by pieces of them.
                    List<Block> keep = new ArrayList<>();
                    List<Block> gone = new ArrayList<>();
                    for (Block d : durable) {
                        (r.nextInt(3) == 0 ? gone : keep).add(d);
                    }
                    for (Block f : fresh) {
                        int at = f.start;
                        int left = f.units;
                        while (left > 0) {
                            int len = r.nextInt(3) == 0 && left > 1 ? 1 + r.nextInt(left) : left;
                            keep.add(new Block(at, len));
                            at += len;
                            left -= len;
                        }
                    }
                    durable = keep;
                    for (Block g : gone) {
                        a.release(g.start, g.units);
                        mark(used, g, false);
                    }
                } else {
                    failures++;
                    // A failed commit: nothing is released, and the allocator is rebuilt from the durable root.
                    for (Block f : fresh) {
                        mark(used, f, false);
                    }
                    a = rebuildFrom(durable);
                }
                checkInvariants(a, durable, seed, step);
            }
        }
        assertTrue(commits > 1000 && failures > 1000, commits + " commits, " + failures + " failures");
        assertTrue(reusedGap > 1000, "the test must exercise gap reuse, got " + reusedGap);
        assertTrue(splits > 500, "the test must split free extents among others, got " + splits);
    }

    private static void checkInvariants(Allocator a, List<Block> durable, long seed, int step) {
        String at = "seed " + seed + " step " + step;
        long durableUnits = 0;
        int end = START;
        for (Block d : durable) {
            assertFalse(a.anyFree(d.start, d.units), at + ": durable " + d + " is free");
            durableUnits += d.units;
            end = Math.max(end, d.start + d.units);
        }
        assertEquals(a.tail() - START, a.freeBelowTail() + durableUnits, at + ": free + durable != tail - 128");
        assertEquals(end, a.tail(), at + ": the tail is not the end of the last durable extent");
    }
}
