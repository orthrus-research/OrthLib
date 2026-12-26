package dev.orthlib.storage;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * A region file's free map, in units (docs/region-storage-format.md, section 5.3). It is rebuilt from the durable root
 * at open and never stored. Space below {@link #tail()} is used unless it is in a free extent; everything from the
 * tail on is free.
 *
 * <p>The commit protocol keeps the rule "never overwrite what the durable root names" by the order of its calls: a
 * commit {@linkplain #allocate allocates} first, and {@linkplain #release releases} the space its old versions held
 * only after its force has succeeded. A failed commit releases nothing; its allocator is discarded and rebuilt from
 * the durable root.
 */
final class Allocator {
    /** The largest unit any extent may reach: offsets are u32 units, so a file is at most 256 GiB. */
    private static final long LIMIT = 0xFFFF_FFFFL;

    /**
     * Free extents below the tail: start unit to length in units, never adjacent to each other or to the tail. Units
     * are unsigned 32-bit values in the format; they are held as longs here.
     */
    private final TreeMap<Long, Long> free = new TreeMap<>();
    /** The same extents by size: length in the high 32 bits, start in the low, ordered as unsigned values. */
    private final TreeSet<Long> bySize = new TreeSet<>(Long::compareUnsigned);
    private long tail = Format.DATA_START_UNIT;

    private Allocator() {
    }

    /**
     * Builds the free map of a root from the extents it names (each {@code [start, start + length)} in units, packed
     * by {@link #extent}).
     *
     * @throws FormatException when two extents overlap, one starts inside the root slots, or one passes the limit
     */
    static Allocator rebuild(long[] extents, int count) throws FormatException {
        long[] e = Arrays.copyOf(extents, count);
        // Order by unsigned start: flip the sign bit, sort as signed, flip back. A start of 2^31 units or more has the
        // sign bit set, so a plain signed sort would put it first.
        for (int i = 0; i < e.length; i++) {
            e[i] ^= Long.MIN_VALUE;
        }
        Arrays.sort(e);
        for (int i = 0; i < e.length; i++) {
            e[i] ^= Long.MIN_VALUE;
        }
        Allocator a = new Allocator();
        long at = Format.DATA_START_UNIT;
        for (long x : e) {
            long start = x >>> 32;
            long len = x & LIMIT;
            if (start < at) {
                throw new FormatException("records or pages overlap at unit " + start);
            }
            if (start > at) {
                a.add(at, start - at);
            }
            at = start + len;
            if (at > LIMIT) {
                throw new FormatException("an extent reaches past the largest file");
            }
        }
        a.tail = at;
        return a;
    }

    /** Packs an extent: its unsigned start in the high 32 bits, its length in the low. */
    static long extent(int start, int length) {
        return Integer.toUnsignedLong(start) << 32 | Integer.toUnsignedLong(length);
    }

    /** The first unit past every used extent, as the unsigned 32-bit value a root stores. */
    int tail() {
        return (int) tail;
    }

    long tailUnits() {
        return tail;
    }

    /** Free units below the tail. */
    long freeBelowTail() {
        long n = 0;
        for (long len : free.values()) {
            n += len;
        }
        return n;
    }

    int freeExtents() {
        return free.size();
    }

    private void add(long start, long length) {
        free.put(start, length);
        bySize.add(length << 32 | start);
    }

    private void remove(long start, long length) {
        free.remove(start);
        bySize.remove(length << 32 | start);
    }

    /**
     * Takes {@code units} contiguous units (section 5.1, step 3): the smallest free extent large enough, the lowest of
     * those that tie, else the tail. Best fit keeps the small holes that released records and pages leave usable.
     *
     * @return the first unit, as an unsigned 32-bit value
     */
    int allocate(int units) {
        if (units <= 0) {
            throw new IllegalArgumentException("allocate " + units);
        }
        Long fit = bySize.ceiling((long) units << 32);
        if (fit != null) {
            long start = fit & LIMIT;
            long length = fit >>> 32;
            remove(start, length);
            if (length > units) {
                add(start + units, length - units);
            }
            return (int) start;
        }
        long start = tail;
        if (start + units > LIMIT) {
            throw new IllegalStateException("the region file would pass 256 GiB");
        }
        tail = start + units;
        return (int) start;
    }

    /** Returns an extent (an unsigned start) to the free map, joining it with its neighbours and the tail. */
    void release(int unsignedStart, int units) {
        long start = Integer.toUnsignedLong(unsignedStart);
        if (units <= 0 || start < Format.DATA_START_UNIT || start + units > tail) {
            throw new IllegalStateException("release of [" + start + ", +" + units + ") outside the used space");
        }
        Map.Entry<Long, Long> below = free.floorEntry(start);
        if (below != null && below.getKey() + below.getValue() > start) {
            throw new IllegalStateException("double release at unit " + start);
        }
        Map.Entry<Long, Long> above = free.ceilingEntry(start);
        if (above != null && above.getKey() < start + units) {
            throw new IllegalStateException("double release at unit " + start);
        }
        long s = start;
        long l = units;
        // Read both entries before removing either: TreeMap may reuse a removed entry for its successor.
        boolean joinBelow = below != null && below.getKey() + below.getValue() == start;
        boolean joinAbove = above != null && above.getKey() == start + units;
        long bs = joinBelow ? below.getKey() : 0;
        long bl = joinBelow ? below.getValue() : 0;
        long as = joinAbove ? above.getKey() : 0;
        long al = joinAbove ? above.getValue() : 0;
        if (joinBelow) {
            s = bs;
            l += bl;
            remove(bs, bl);
        }
        if (joinAbove) {
            l += al;
            remove(as, al);
        }
        if (s + l == tail) {
            tail = s;
        } else {
            add(s, l);
        }
    }

    /** Whether any unit of {@code [start, start + units)} (an unsigned start) is free. For tests. */
    boolean anyFree(int unsignedStart, int units) {
        long start = Integer.toUnsignedLong(unsignedStart);
        if (start + units > tail) {
            return true;
        }
        Map.Entry<Long, Long> below = free.floorEntry(start + units - 1);
        return below != null && below.getKey() + below.getValue() > start;
    }
}
