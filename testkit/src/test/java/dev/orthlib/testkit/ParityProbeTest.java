package dev.orthlib.testkit;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class ParityProbeTest {
    private static final Function<int[], String> FINGERPRINT = input -> Integer.toString(input[0]);
    private static ParityProbe.Observation observed(int value) {
        return new ParityProbe.Observation("recipe-" + value, Integer.toString(value * 2), List.of("match", "prepare"));
    }
    @Test void comparesIdentityLifecycleAndInputBeforeTiming() {
        var input = new int[] {7};
        var corpus = List.of(new ParityProbe.Case<>("case-7", input));
        var good = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(i[0]), i -> observed(i[0]), 3);
        assertEquals(ParityProbe.Status.MEASURED, good.status()); assertEquals(3, good.timing().orElseThrow().operationsPerLane());
        var mismatch = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(i[0]),
                i -> new ParityProbe.Observation("wrong identity", "14", List.of("match", "prepare")), 3);
        assertEquals(ParityProbe.Status.REJECTED, mismatch.status()); assertTrue(mismatch.timing().isEmpty());
        var lifecycle = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(i[0]),
                i -> new ParityProbe.Observation("recipe-7", "14", List.of("prepare", "match")), 3);
        assertEquals(ParityProbe.Status.REJECTED, lifecycle.status());
        var mutated = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(i[0]), i -> observed(i[0]++), 3);
        assertEquals("input_changed", mutated.reason()); assertEquals(7, input[0]);
    }
    @Test void orderedCorporaRemainDistinct() {
        var a = new ParityProbe.Case<>("a", new int[] {1}); var b = new ParityProbe.Case<>("b", new int[] {2});
        var one = ParityProbe.run(List.of(a, b), int[]::clone, FINGERPRINT, i -> observed(i[0]), i -> observed(i[0]), 1);
        var two = ParityProbe.run(List.of(b, a), int[]::clone, FINGERPRINT, i -> observed(i[0]), i -> observed(i[0]), 1);
        assertNotEquals(one.corpusDigest(), two.corpusDigest());
        assertThrows(IllegalArgumentException.class, () -> ParityProbe.run(List.of(a, a), int[]::clone, FINGERPRINT, i -> observed(1), i -> observed(1), 1));
    }
    @Test void driftDuringTimingDiscardsMeasurements() {
        AtomicInteger candidateCalls = new AtomicInteger();
        var result = ParityProbe.run(List.of(new ParityProbe.Case<>("a", new int[] {1})), int[]::clone, FINGERPRINT,
                i -> observed(1), i -> observed(candidateCalls.incrementAndGet() == 1 ? 1 : 2), 1);
        assertEquals("measurement_drift", result.reason()); assertTrue(result.timing().isEmpty());
    }
    @Test void callbackFailureIsAbortedAndFatalErrorIsUnchanged() {
        var corpus = List.of(new ParityProbe.Case<>("a", new int[] {1}));
        var result = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(1), i -> { throw new IllegalStateException(); }, 1);
        assertEquals(ParityProbe.Status.ABORTED, result.status()); assertTrue(result.timing().isEmpty());
        Error fatal = new AssertionError();
        assertSame(fatal, assertThrows(AssertionError.class, () -> ParityProbe.run(corpus, int[]::clone, FINGERPRINT,
                i -> { throw fatal; }, i -> observed(1), 1)));
    }
    @Test void detectsMutationOfPreviouslyVisitedCorpusEntry() {
        int[] first = {1};
        var corpus = List.of(new ParityProbe.Case<>("a", first), new ParityProbe.Case<>("b", new int[] {2}));
        var result = ParityProbe.run(corpus, int[]::clone, FINGERPRINT, i -> observed(i[0]), i -> {
            if (i[0] == 2) first[0] = 99;
            return observed(i[0]);
        }, 1);
        assertEquals("input_changed", result.reason()); assertTrue(result.timing().isEmpty());
    }
}
