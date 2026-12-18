package dev.orthlib.api.ticks;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import org.junit.jupiter.api.Test;

class TickStreamTest {

    private static final PassIdentity PASS = new PassIdentity(8675309L, 0, 1200L);
    private static final SectionPosition SECTION = new SectionPosition(-3, 270, 41);
    private static final ParticipantKey KEY = new ParticipantKey("orthlib_test:seasons");

    private static long[] first(TickStream stream, int n) {
        long[] values = new long[n];
        for (int i = 0; i < n; i++) values[i] = stream.nextLong();
        return values;
    }

    @Test
    void theSameInputsGiveTheSameValues() {
        assertArrayEquals(first(TickStream.of(PASS, SECTION, KEY, TickStream.DRAW_SALT), 8),
            first(TickStream.of(PASS, SECTION, KEY, TickStream.DRAW_SALT), 8));
    }

    @Test
    void theStreamFunctionIsFixed() {
        // Changing these values changes every participant's positions in every world.
        var stream = TickStream.of(new PassIdentity(0, 0, 0), new SectionPosition(0, 0, 0), new ParticipantKey("a:b"), 0);
        assertArrayEquals(new long[] {7143799856654737067L, 5034530596094944056L, 2000420955719770583L}, first(stream, 3));
    }

    @Test
    void everyInputMovesTheStream() {
        long base = TickStream.of(PASS, SECTION, KEY, TickStream.DRAW_SALT).nextLong();
        var others = new long[] {
            TickStream.of(new PassIdentity(8675310L, 0, 1200L), SECTION, KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(new PassIdentity(8675309L, -1, 1200L), SECTION, KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(new PassIdentity(8675309L, 0, 1201L), SECTION, KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(PASS, new SectionPosition(-2, 270, 41), KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(PASS, new SectionPosition(-3, 271, 41), KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(PASS, new SectionPosition(-3, 270, 42), KEY, TickStream.DRAW_SALT).nextLong(),
            TickStream.of(PASS, SECTION, new ParticipantKey("orthlib_test:fluids"), TickStream.DRAW_SALT).nextLong(),
            TickStream.of(PASS, SECTION, KEY, TickStream.WORK_SALT).nextLong(),
        };
        var seen = new HashSet<Long>();
        seen.add(base);
        for (long value : others) assertTrue(seen.add(value), "An input did not move the stream");
    }

    @Test
    void boundedValuesStayInRangeAndCoverIt() {
        var stream = TickStream.of(PASS, SECTION, KEY, TickStream.WORK_SALT);
        int[] buckets = new int[16];
        for (int i = 0; i < 16_000; i++) buckets[stream.nextInt(16)]++;
        for (int count : buckets) assertTrue(count > 800 && count < 1200, "Bucket count " + count);
        assertThrows(IllegalArgumentException.class, () -> stream.nextInt(0));
        for (int i = 0; i < 1000; i++) {
            double d = stream.nextDouble();
            assertTrue(d >= 0 && d < 1);
        }
        assertFalse(stream.chance(0));
        assertTrue(stream.chance(1));
        assertThrows(IllegalArgumentException.class, () -> stream.chance(1.5));
        assertThrows(IllegalArgumentException.class, () -> stream.chance(Double.NaN));
    }

    @Test
    void keysAreBoundedAndNamespaced() {
        assertThrows(IllegalArgumentException.class, () -> new ParticipantKey("seasons"));
        assertThrows(IllegalArgumentException.class, () -> new ParticipantKey("Mod:Seasons"));
        assertThrows(IllegalArgumentException.class, () -> new ParticipantKey("m:" + "x".repeat(127)));
        assertNotEquals(new ParticipantKey("a:b").fingerprint(), new ParticipantKey("a:c").fingerprint());
    }

    @Test
    void sectionsCoverTheIntBlockRange() {
        var top = new SectionPosition(SectionPosition.MAX, SectionPosition.MAX, SectionPosition.MAX);
        assertEquals(Integer.MAX_VALUE, top.block(15, 15, 15).y());
        var bottom = new SectionPosition(SectionPosition.MIN, SectionPosition.MIN, SectionPosition.MIN);
        assertEquals(Integer.MIN_VALUE, bottom.block(0, 0, 0).y());
        assertEquals(bottom, SectionPosition.of(bottom.block(7, 3, 9)));
        assertThrows(IllegalArgumentException.class, () -> new SectionPosition(SectionPosition.MAX + 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> top.block(16, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> top.block(-1, 0, 0));
    }
}
