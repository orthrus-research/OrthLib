package dev.orthlib.client.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLooks.Looks;
import dev.orthlib.client.challenge.ChallengeLooks.Part;
import dev.orthlib.client.challenge.ChallengeMeter.Trend;
import dev.orthlib.minecraft.challenge.ChallengeStatus;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.TreeMap;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;

/** What is shown for which values, without a game. */
class ChallengeDisplayTest {

    private static final ChallengeKey AIR = StandardChallenges.AIR;
    private static final ChallengeKey HEAT = StandardChallenges.HEAT;
    private static final OptionalDouble LEVEL = OptionalDouble.of(0.02);

    private final List<String> logged = new ArrayList<>();
    private long now = 5;
    private final Looks looks = new Looks((Logger) Proxy.newProxyInstance(Logger.class.getClassLoader(),
        new Class<?>[] {Logger.class}, (proxy, method, arguments) -> {
            logged.add(method.getName() + Arrays.deepToString(arguments));
            return null;
        }), () -> now);

    private static ChallengeStatus status(double load, double change, double uncovered, OptionalDouble level) {
        return new ChallengeStatus(load, change, uncovered, level, false);
    }

    @Test
    void theBarIsFullOnlyAtAFullLoadAndEmptyOnlyAtNone() {
        assertEquals(0, ChallengeMeter.of(status(0, 0, 1, LEVEL)).filled());
        assertEquals(1, ChallengeMeter.of(status(0.001, 0, 1, LEVEL)).filled());
        assertEquals(ChallengeMeter.BAR / 2, ChallengeMeter.of(status(0.5, 0, 1, LEVEL)).filled());
        assertEquals(ChallengeMeter.BAR - 1, ChallengeMeter.of(status(0.999, 0, 1, LEVEL)).filled());
        assertEquals(ChallengeMeter.BAR, ChallengeMeter.of(status(1, 0, 1, LEVEL)).filled());
        assertFalse(ChallengeMeter.of(status(0.89, 0, 1, LEVEL)).nearHarm());
        assertTrue(ChallengeMeter.of(status(0.9, 0, 1, LEVEL)).nearHarm());
    }

    @Test
    void theArrowFollowsTheChange() {
        assertEquals(Trend.RISING, ChallengeMeter.of(status(0.5, 0.01, 1, LEVEL)).trend());
        assertEquals(Trend.FALLING, ChallengeMeter.of(status(0.5, -0.01, 1, LEVEL)).trend());
        assertEquals(Trend.STEADY, ChallengeMeter.of(status(0.5, 0, 1, LEVEL)).trend());
    }

    @Test
    void onlyAFullCoverInThePlaceIsMarked() {
        assertTrue(ChallengeMeter.of(status(0, 0, 0, LEVEL)).covered());
        assertFalse(ChallengeMeter.of(status(0.5, 0.1, 0.25, LEVEL)).covered());
        assertFalse(ChallengeMeter.of(status(0.5, -0.1, 0, OptionalDouble.empty())).covered(), "outside nothing was asked");
    }

    @Test
    void aMeterIsShownWithALoadOrInThePlace() {
        assertTrue(ChallengeMeter.isShown(status(0.01, -0.1, 1, OptionalDouble.empty())));
        assertTrue(ChallengeMeter.isShown(status(0, 0, 0, LEVEL)));
        assertTrue(ChallengeMeter.isShown(new ChallengeStatus(0, 0, 1, OptionalDouble.empty(), true)));
        assertFalse(ChallengeMeter.isShown(status(0, 0, 1, OptionalDouble.empty())));
    }

    @Test
    void severalMetersStackUpwardsAndAHiddenOneLeavesNoGap() {
        var other = new ChallengeKey("test:radiation");
        var received = new TreeMap<>(Map.of(AIR, status(0.5, 0, 1, LEVEL), HEAT, status(0.2, 0, 1, LEVEL),
            other, status(0.1, 0, 1, LEVEL)));
        assertEquals(List.of(49, 59, 69), ups(received));
        var hidden = looks.register("test:hidden", HEAT, ChallengeLook.plain().withoutMeter());
        assertEquals(List.of(49, 59), ups(received));
        hidden.close();
        received.put(AIR, status(0, 0, 1, OptionalDouble.empty()));
        assertEquals(List.of(49, 59), ups(received));
        assertEquals(List.of(), ups(Map.of()));
    }

    /** What is received is ordered by key, which the packet's own test shows. */
    @Test
    void theMetersKeepTheOrderReceived() {
        var received = new LinkedHashMap<ChallengeKey, ChallengeStatus>();
        for (var key : List.of(HEAT, AIR)) received.put(key, status(0.5, 0, 1, LEVEL));
        assertEquals(List.of(HEAT, AIR),
            ChallengeMeter.rows(received, looks, 49).stream().map(row -> row.look().challenge).toList());
    }

    private List<Integer> ups(Map<ChallengeKey, ChallengeStatus> received) {
        return ChallengeMeter.rows(received, looks, 49).stream().map(ChallengeMeter.Row::up).toList();
    }

    @Test
    void theShapesFitTheirPlaces() {
        for (var key : List.of(AIR, HEAT, new ChallengeKey("test:radiation"))) square(ChallengeMeter.shape(key), 7);
        square(ChallengeMeter.TICK, 7);
        square(ChallengeMeter.UP, 5);
        square(ChallengeMeter.DOWN, 5);
        assertTrue(ChallengeMeter.MARK_LEFT + 7 < ChallengeMeter.ARROW_LEFT);
        assertTrue(ChallengeMeter.ARROW_LEFT + 5 < ChallengeMeter.BAR_LEFT);
        assertTrue(ChallengeMeter.BAR_LEFT + ChallengeMeter.BAR < ChallengeMeter.SHAPE_LEFT);
        assertTrue(ChallengeMeter.SHAPE_LEFT + 7 < ChallengeMeter.WIDTH);
    }

    private static void square(String[] shape, int side) {
        assertEquals(side, shape.length);
        for (String row : shape) assertEquals(side, row.length());
    }

    @Test
    void theEdgesGrowWithTheLoadAndFollowThePlayersSetting() {
        assertEquals(0, ScreenEdges.strength(0.4, 0.4, 1));
        double before = 0;
        double step = 0;
        for (double load : new double[] {0.55, 0.7, 0.85, 1}) {
            double strength = ScreenEdges.strength(load, 0.4, 1);
            assertTrue(strength - before > step, "faster near harm");
            step = strength - before;
            before = strength;
        }
        assertEquals(1, before, 1e-9);
        assertEquals(0.5, ScreenEdges.strength(1, 0.4, 0.5), 1e-9);
        assertEquals(0, ScreenEdges.strength(1, 0.4, 0));
        assertEquals(1, ScreenEdges.strength(7, 0, 7), 1e-9);
    }

    @Test
    void theMiddleStaysClearAndNothingIsHiddenWhole() {
        for (double across = -1; across <= 1; across += 0.05) {
            for (double down = -1; down <= 1; down += 0.05) {
                double opacity = ScreenEdges.opacity(across, down);
                assertTrue(opacity >= 0 && opacity <= ScreenEdges.STRONGEST);
                if (Math.abs(across) <= 0.45 && Math.abs(down) <= 0.45) assertEquals(0, opacity);
                assertEquals(opacity, ScreenEdges.opacity(-across, -down), 1e-9);
            }
        }
        assertTrue(ScreenEdges.opacity(1, 0) > 0.5);
        assertEquals(ScreenEdges.STRONGEST, ScreenEdges.opacity(1, 1), 1e-9);
    }

    @Test
    void theFirstLookByNameIsUsedUntilItIsRemoved() {
        var second = ChallengeLook.plain().color(0x000002);
        var first = ChallengeLook.plain().color(0x000001);
        looks.register("test:b", AIR, second);
        var handle = looks.register("test:a", AIR, first);
        assertSame(first, looks.of(AIR).look);
        assertSame(ChallengeLook.plain(), looks.of(HEAT).look);
        assertThrows(IllegalArgumentException.class, () -> looks.register("test:a", HEAT, first));
        handle.close();
        assertSame(second, looks.of(AIR).look);
    }

    @Test
    void anIgnoredLookIsLoggedOnce() {
        looks.register("test:b", AIR, ChallengeLook.plain());
        looks.register("test:other", HEAT, ChallengeLook.plain());
        assertEquals(List.of(), logged);
        looks.register("test:c", AIR, ChallengeLook.plain());
        assertEquals(1, logged.size());
        assertTrue(logged.getLast().contains("orthlib:air, test:b, test:c"), logged::toString);
        looks.register("test:a", AIR, ChallengeLook.plain());
        looks.of(AIR);
        assertEquals(2, logged.size());
        assertTrue(logged.getLast().contains("orthlib:air, test:a, test:b"), logged::toString);
    }

    @Test
    void aThrowingPartIsLoggedOnceAndTriedAgainAfterAMinute() {
        looks.register("test:bad", AIR, ChallengeLook.plain());
        var look = looks.of(AIR);
        assertFalse(looks.run(look, Part.METER, () -> {
            throw new IllegalStateException("no");
        }));
        assertFalse(looks.run(look, Part.METER, () -> fail("asked while it is paused")));
        assertTrue(looks.run(look, Part.EDGES, () -> { }), "the other parts go on");
        assertEquals(1, logged.size());
        assertTrue(logged.getFirst().contains("test:bad") && logged.getFirst().contains("orthlib:air"), logged::toString);
        now += 60_000;
        assertFalse(looks.run(look, Part.METER, () -> {
            throw new NoClassDefFoundError("no");
        }));
        now += 60_000;
        assertTrue(looks.run(looks.of(AIR), Part.METER, () -> { }));
        assertEquals(1, logged.size());
    }

    @Test
    void aLookIsACopyWithOneThingChanged() {
        var own = ChallengeLook.plain().edges((status, area) -> { });
        assertNotNull(own.edgesDrawing());
        assertNull(ChallengeLook.plain().edgesDrawing());
        assertNull(own.edges(0xFF0000, 0.7).edgesDrawing());
        assertEquals(new ChallengeLook.Edges(0xFF0000, 0.7),
            own.edges(0xFF0000, 0.7).edgesOr(ScreenEdges.plain(AIR)));
        assertFalse(own.withoutEdges().hasEdges());
        assertTrue(own.withoutEdges().hasMeter());
        assertThrows(IllegalArgumentException.class, () -> own.edges(0, 1));
        assertThrows(IllegalArgumentException.class, () -> own.edges(0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> own.color(0xFF000000));
    }
}
