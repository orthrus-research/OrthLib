package dev.orthlib.api.ticks;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.world.BlockPosition;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RandomTickPassTest {

    private static final PassIdentity PASS = new PassIdentity(42L, 0, 600L);
    private static final SectionPosition SECTION = new SectionPosition(2, -5, 7);
    private static final String WORLD = "world";

    private static ParticipantKey key(String name) {
        return new ParticipantKey("orthlib_test:" + name);
    }

    private static RandomTickPass<String, String> open(RandomTickRegistry<String, String> registry) {
        return RandomTickPass.open(registry, WORLD, PASS, () -> {});
    }

    @Test
    void anEmptyPassIsInactiveAndAdmitsEverything() {
        var pass = open(new RandomTickRegistry<>());
        assertFalse(pass.active());
        assertTrue(pass.section(SECTION));
        assertTrue(pass.draw(SECTION.block(0, 0, 0), "stone"));
        assertEquals(List.of(), pass.statistics());
    }

    @Test
    void anyPolicyDenialDeniesTheSectionAndSkipsWork() {
        var registry = new RandomTickRegistry<String, String>();
        var asked = new ArrayList<String>();
        var work = new AtomicInteger();
        registry.register(RandomTickParticipant.<String, String>builder(key("a"))
            .policy((w, s) -> { asked.add("a"); return false; }).build());
        registry.register(RandomTickParticipant.<String, String>builder(key("b"))
            .policy((w, s) -> { asked.add("b"); return true; })
            .work(4, (w, s, d) -> work.incrementAndGet()).build());
        var pass = open(registry);
        assertFalse(pass.section(SECTION));
        assertEquals(List.of("a", "b"), asked, "Every policy is asked");
        assertEquals(0, work.get());
        assertThrows(IllegalStateException.class, () -> pass.draw(SECTION.block(1, 1, 1), "stone"));
        var stats = pass.statistics();
        assertEquals(1, stats.get(0).sectionsDenied());
        assertEquals(0, stats.get(1).sectionsDenied());
    }

    @Test
    void anySuppressionSuppressesTheTickButEveryHandlerSeesTheDraw() {
        var registry = new RandomTickRegistry<String, String>();
        var seen = new ArrayList<String>();
        registry.register(RandomTickParticipant.<String, String>builder(key("fluids"))
            .draws((w, p, s, stream) -> { seen.add("fluids " + s); return true; }).build());
        registry.register(RandomTickParticipant.<String, String>builder(key("planets"))
            .draws((w, p, s, stream) -> { seen.add("planets " + s); return !s.equals("sapling"); }).build());
        var pass = open(registry);
        assertTrue(pass.section(SECTION));
        assertTrue(pass.draw(SECTION.block(0, 0, 0), "stone"));
        assertFalse(pass.draw(SECTION.block(15, 15, 15), "sapling"));
        assertEquals(List.of("fluids stone", "planets stone", "fluids sapling", "planets sapling"), seen);
        assertThrows(IllegalArgumentException.class, () -> pass.draw(new SectionPosition(3, -5, 7).block(0, 0, 0), "stone"));
        var planets = pass.statistics().get(1);
        assertEquals(2, planets.draws());
        assertEquals(1, planets.drawsSuppressed());
    }

    @Test
    void workRunsOnceBeforeDrawsWithinItsBudgetAndSection() {
        var registry = new RandomTickRegistry<String, String>();
        var order = new ArrayList<String>();
        var positions = new ArrayList<BlockPosition>();
        registry.register(RandomTickParticipant.<String, String>builder(key("seasons"))
            .work(3, (w, s, draws) -> {
                order.add("work");
                while (draws.remaining() > 0) positions.add(draws.next());
                assertThrows(IllegalStateException.class, draws::next);
            })
            .draws((w, p, s, stream) -> { order.add("draw"); return true; }).build());
        var pass = open(registry);
        assertTrue(pass.section(SECTION));
        pass.draw(SECTION.block(4, 4, 4), "stone");
        assertEquals(List.of("work", "draw"), order);
        assertEquals(3, positions.size());
        for (var position : positions) assertTrue(SECTION.contains(position));
        assertEquals(3, pass.statistics().get(0).workDraws());
    }

    @Test
    void aParticipantsStreamDoesNotDependOnTheOthers() {
        List<Long> alone = drawValues(false);
        List<Long> withNeighbour = drawValues(true);
        assertEquals(alone, withNeighbour);
    }

    private static List<Long> drawValues(boolean neighbour) {
        var registry = new RandomTickRegistry<String, String>();
        var values = new ArrayList<Long>();
        if (neighbour) {
            registry.register(RandomTickParticipant.<String, String>builder(key("aaa"))
                .draws((w, p, s, stream) -> { stream.nextLong(); stream.nextLong(); return true; })
                .work(16, (w, s, d) -> { while (d.remaining() > 0) d.next(); }).build());
        }
        registry.register(RandomTickParticipant.<String, String>builder(key("zzz"))
            .draws((w, p, s, stream) -> { values.add(stream.nextLong()); return true; })
            .work(2, (w, s, d) -> values.add((long) d.next().hashCode())).build());
        var pass = open(registry);
        pass.section(SECTION);
        for (int i = 0; i < 3; i++) pass.draw(SECTION.block(i, i, i), "stone");
        return values;
    }

    @Test
    void theStreamContinuesAcrossDrawsInASectionAndRestartsInTheNext() {
        var registry = new RandomTickRegistry<String, String>();
        var values = new ArrayList<Long>();
        registry.register(RandomTickParticipant.<String, String>builder(key("a"))
            .draws((w, p, s, stream) -> { values.add(stream.nextLong()); return true; }).build());
        var pass = open(registry);
        pass.section(SECTION);
        pass.draw(SECTION.block(0, 0, 0), "s");
        pass.draw(SECTION.block(0, 0, 1), "s");
        pass.section(SECTION);
        pass.draw(SECTION.block(0, 0, 2), "s");
        var expected = TickStream.of(PASS, SECTION, key("a"), TickStream.DRAW_SALT);
        long first = expected.nextLong();
        assertEquals(List.of(first, expected.nextLong(), first), values);
    }

    @Test
    void theHostThreadAssertionGuardsEveryCall() {
        var registry = new RandomTickRegistry<String, String>();
        registry.register(RandomTickParticipant.<String, String>builder(key("a")).policy((w, s) -> true).build());
        var calls = new AtomicInteger();
        var pass = RandomTickPass.open(registry, WORLD, PASS, calls::incrementAndGet);
        pass.section(SECTION);
        pass.draw(SECTION.block(0, 0, 0), "s");
        assertEquals(3, calls.get());
        assertThrows(IllegalStateException.class, () -> RandomTickPass.open(registry, WORLD, PASS, () -> {
            throw new IllegalStateException("Wrong thread");
        }));
    }

    @Test
    void participantsNeedARoleAndWorkNeedsABudget() {
        assertThrows(IllegalArgumentException.class, () -> RandomTickParticipant.<String, String>builder(key("a")).build());
        assertThrows(IllegalArgumentException.class,
            () -> RandomTickParticipant.<String, String>builder(key("a")).work(0, (w, s, d) -> {}).build());
        assertThrows(IllegalArgumentException.class,
            () -> RandomTickParticipant.<String, String>builder(key("a")).work(4097, (w, s, d) -> {}).build());
        assertThrows(IllegalArgumentException.class,
            () -> new RandomTickParticipant<String, String>(key("a"), (w, s) -> true, null, 5, null));
    }
}
