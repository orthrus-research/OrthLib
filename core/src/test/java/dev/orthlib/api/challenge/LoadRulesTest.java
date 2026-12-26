package dev.orthlib.api.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.ticks.ParticipantKey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import org.junit.jupiter.api.Test;

class LoadRulesTest {

    private static final double EXACT = 1e-12;
    private static final Reading HARMFUL = Reading.of(0.026, 0.01);
    private static final Reading HARMLESS = Reading.of(45, 0);
    private static final BiFunction<Cover, Double, Cover> ITSELF = (cover, reaching) -> cover;

    @Test
    void theLoadGrowsByRateTimesUncoveredTimesTimeAndStopsAtOne() {
        assertEquals(0.21, LoadRules.next(0.2, HARMFUL, 1, 20, 0.05), EXACT);
        assertEquals(0.205, LoadRules.next(0.2, HARMFUL, 0.5, 20, 0.05), EXACT);
        assertEquals(0.205, LoadRules.next(0.2, HARMFUL, 1, 10, 0.05), EXACT);
        assertEquals(1, LoadRules.next(0.999, HARMFUL, 1, 20, 0.05));
    }

    @Test
    void theLoadFallsWhereNothingHarmsAndStopsAtZero() {
        assertEquals(0.15, LoadRules.next(0.2, Reading.nothing(), 1, 20, 0.05), EXACT);
        assertEquals(0.15, LoadRules.next(0.2, HARMLESS, 1, 20, 0.05), EXACT);
        assertEquals(0.15, LoadRules.next(0.2, HARMFUL, 0, 20, 0.05), EXACT);
        assertEquals(0, LoadRules.next(0.01, Reading.nothing(), 1, 20, 0.05));
    }

    @Test
    void holdKeepsTheLoad() {
        assertEquals(0.2, LoadRules.next(0.2, Reading.hold(), 1, 20, 0.05));
    }

    @Test
    void twoHalvesBlockThreeQuarters() {
        var halves = List.of(Cover.blocks(0.5), Cover.blocks(0.5));
        assertEquals(0.25, LoadRules.uncovered(HARMFUL, halves, ITSELF), EXACT);
    }

    @Test
    void theSameCoversLeaveTheSameShareInAnyOrder() {
        Cover a = Cover.blocks(0.5);
        Cover b = Cover.blocks(0.2);
        Cover c = Cover.blocks(0.9);
        double expected = 0.5 * 0.8 * 0.1;
        for (var order : List.of(List.of(a, b, c), List.of(a, c, b), List.of(b, a, c), List.of(b, c, a),
                List.of(c, a, b), List.of(c, b, a))) {
            assertEquals(expected, LoadRules.uncovered(HARMFUL, order, ITSELF), EXACT);
        }
    }

    @Test
    void eachAnswerIsToldWhatStillReachesItAndNoneIsAskedOnceNothingDoes() {
        var reached = new ArrayList<Double>();
        double uncovered = LoadRules.uncovered(HARMFUL, List.of(Cover.blocks(0.5), Cover.full(), Cover.none()),
            (cover, reaching) -> {
                reached.add(reaching);
                return cover;
            });
        assertEquals(0, uncovered);
        assertEquals(List.of(1.0, 0.5), reached);
    }

    @Test
    void noAnswerIsAskedOnNothingHereOrHold() {
        for (var reading : List.of(Reading.nothing(), Reading.hold())) {
            double uncovered = LoadRules.uncovered(reading, List.of(Cover.full()),
                (cover, reaching) -> fail("asked at " + reading));
            assertEquals(1, uncovered);
        }
    }

    @Test
    void answersAreAskedAtRateZero() {
        var asked = new ArrayList<Cover>();
        LoadRules.uncovered(HARMLESS, List.of(Cover.none()), (cover, reaching) -> {
            asked.add(cover);
            return cover;
        });
        assertEquals(1, asked.size());
    }

    @Test
    void aNullReplyIsRefused() {
        assertThrows(NullPointerException.class,
            () -> LoadRules.uncovered(HARMFUL, List.of("mask"), (answer, reaching) -> null));
    }

    @Test
    void outOfRangeNumbersAreRefused() {
        for (double bad : new double[] {-0.001, 1.001, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> Cover.blocks(bad), "cover " + bad);
            assertThrows(IllegalArgumentException.class, () -> Stage.at(bad), "stage " + bad);
            assertThrows(IllegalArgumentException.class, () -> LoadRules.next(bad, HARMFUL, 1, 20, 0.05));
            assertThrows(IllegalArgumentException.class, () -> LoadRules.next(0.5, HARMFUL, bad, 20, 0.05));
        }
        assertEquals(0, Cover.blocks(0).share());
        assertEquals(1, Cover.blocks(1).share());
        for (double bad : new double[] {-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> Reading.of(1, bad), "rate " + bad);
            assertThrows(IllegalArgumentException.class, () -> LoadRules.next(0.5, HARMFUL, 1, 20, bad));
        }
        assertThrows(IllegalArgumentException.class, () -> Reading.of(Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> LoadRules.next(0.5, HARMFUL, 1, -1, 0.05));
    }

    @Test
    void onlyAReadingWithALevelHasOne() {
        assertEquals(45, HARMLESS.level());
        assertThrows(IllegalStateException.class, () -> Reading.nothing().level());
        assertThrows(IllegalStateException.class, () -> Reading.hold().rate());
    }

    @Test
    void aStageAppliesFromItsThresholdOn() {
        assertThrows(IllegalArgumentException.class, () -> Stage.at(0));
        assertThrows(IllegalArgumentException.class, () -> Stage.at(-0.0));
        assertEquals(1, Stage.at(1).threshold());
        assertEquals(Double.MIN_VALUE, Stage.at(Double.MIN_VALUE).threshold());
        Stage stage = Stage.at(0.4);
        assertFalse(stage.appliesAt(0.39));
        assertTrue(stage.appliesAt(0.4));
        assertTrue(stage.appliesAt(1));
    }

    @Test
    void sourcesRankByWhatTheyDoToTheLoadInBothOrders() {
        Reading faster = Reading.of(0.01, 0.02);
        beats(faster, HARMFUL);
        beats(HARMFUL, Reading.hold());
        beats(HARMFUL, HARMLESS);
        beats(HARMFUL, Reading.nothing());
        beats(Reading.hold(), HARMLESS);
        beats(Reading.hold(), Reading.nothing());
        beats(HARMLESS, Reading.nothing());
    }

    @Test
    void amongEqualSourcesTheFirstNameWinsInAnyOrder() {
        for (Reading reading : List.of(Reading.of(1, 0.01), Reading.of(1, 0), Reading.hold())) {
            var a = source("a", reading);
            var b = source("b", reading);
            var c = source("c", reading);
            for (var order : List.of(List.of(a, b, c), List.of(a, c, b), List.of(b, a, c), List.of(b, c, a),
                    List.of(c, a, b), List.of(c, b, a))) {
                assertSame(a, LoadRules.strongest(order).orElseThrow(), reading.toString());
            }
        }
    }

    @Test
    void noSourceWinsWhereNoneSpeaks() {
        assertEquals(Optional.empty(), LoadRules.strongest(List.of()));
        assertEquals(Optional.empty(),
            LoadRules.strongest(List.of(source("a", Reading.nothing()), source("b", Reading.nothing()))));
    }

    @Test
    void nullSourcesAndReadingsAreRefused() {
        assertThrows(NullPointerException.class, () -> LoadRules.strongest(null));
        assertThrows(NullPointerException.class,
            () -> LoadRules.strongest(Arrays.asList(source("a", HARMFUL), null)));
        assertThrows(NullPointerException.class, () -> source("a", null));
    }

    private static ChallengeRegistry.Entry<Reading> source(String path, Reading reading) {
        return new ChallengeRegistry.Entry<>(new ParticipantKey("test:" + path), reading);
    }

    /** The winner takes the later name, so that it cannot win by name. */
    private static void beats(Reading winner, Reading loser) {
        var won = source("z", winner);
        var lost = source("a", loser);
        assertSame(won, LoadRules.strongest(List.of(won, lost)).orElseThrow(), winner + " over " + loser);
        assertSame(won, LoadRules.strongest(List.of(lost, won)).orElseThrow(), winner + " over " + loser);
    }
}
