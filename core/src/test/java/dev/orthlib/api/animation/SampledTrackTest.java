package dev.orthlib.api.animation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SampledTrackTest {
    private static SampledTrack<Double> track(List<SampledTrack.Key<Double>> keys) {
        return new SampledTrack<>(keys, (a, b, t) -> a + (b - a) * t);
    }

    @Test void fractionalAndReverseSamplesHaveNoPlaybackHistory() {
        var track = track(List.of(new SampledTrack.Key<>(0, 0d),
                new SampledTrack.Key<>(20, 40d, t -> t * t), new SampledTrack.Key<>(40, 20d)));
        assertEquals(2.5, track.sample(5), 1e-12);
        assertEquals(39.5, track.sample(20.5), 1e-12);
        var random = new Random(1743);
        for (int i = 0; i < 500; i++) {
            double t = random.nextDouble(40);
            double expected = t < 20 ? 40 * (t / 20) * (t / 20) : 40 - (t - 20);
            assertEquals(expected, track.sample(t), 1e-10);
        }
        assertEquals(2.5, track.sample(5), 1e-12);
        // Reverse sweep: strictly descending times, compared with a fresh forward evaluation.
        var forward = new double[161];
        for (int i = 0; i <= 160; i++) forward[i] = track.sample(i * 0.25);
        for (int i = 160; i >= 0; i--) {
            double t = i * 0.25;
            double expected = t < 20 ? 40 * (t / 20) * (t / 20) : 40 - (t - 20);
            assertEquals(expected, track.sample(t), 1e-10, "reverse t=" + t);
            assertEquals(forward[i], track.sample(t), 0d, "reverse equals forward t=" + t);
        }
        assertEquals(0d, track.sample(0), 0d);
        assertEquals(20d, track.sample(40), 0d);
    }

    @Test void keyEqualityIsComponentWiseWithCurveIdentity() {
        assertEquals(new SampledTrack.Key<>(1, 2d), new SampledTrack.Key<>(1, 2d));
        assertEquals(new SampledTrack.Key<>(1, 2d).hashCode(), new SampledTrack.Key<>(1, 2d).hashCode());
        assertNotEquals(new SampledTrack.Key<>(1, 2d), new SampledTrack.Key<>(1, 3d));
        java.util.function.DoubleUnaryOperator curve = t -> t * t;
        assertEquals(new SampledTrack.Key<>(1, 2d, curve), new SampledTrack.Key<>(1, 2d, curve));
        assertNotEquals(new SampledTrack.Key<>(1, 2d, t -> t * t), new SampledTrack.Key<>(1, 2d, t -> t * t));
    }

    @Test void firstKeyCurveIsIgnored() {
        var track = track(List.of(new SampledTrack.Key<>(0, 0d, t -> { throw new AssertionError("first curve"); }),
                new SampledTrack.Key<>(10, 10d)));
        assertEquals(0d, track.sample(0));
        assertEquals(5d, track.sample(5), 1e-12);
    }

    @Test void endpointsHoldAndEqualTimeKeysResolveInInputOrder() {
        var track = track(List.of(new SampledTrack.Key<>(0, 1d), new SampledTrack.Key<>(0, 2d),
                new SampledTrack.Key<>(10, 3d), new SampledTrack.Key<>(10, 4d),
                new SampledTrack.Key<>(20, 5d)));
        assertEquals(1d, track.sample(-100));
        assertEquals(2d, track.sample(0));
        assertEquals(2.95d, track.sample(9.5), 1e-12);
        assertEquals(4d, track.sample(10));
        assertEquals(5d, track.sample(100));
        assertEquals(5, track.keys().size());
    }

    @Test void equalTimeKeysFormAStep() {
        var track = track(List.of(new SampledTrack.Key<>(0, 0d), new SampledTrack.Key<>(10, 100d),
                new SampledTrack.Key<>(10, 0d), new SampledTrack.Key<>(20, 0d)));
        assertEquals(95d, track.sample(9.5), 1e-9);
        assertEquals(99.9d, track.sample(9.99), 1e-9);
        assertEquals(0d, track.sample(10));
        assertEquals(0d, track.sample(15), 1e-12);
        assertEquals(4, track.keys().size());
    }

    @Test void callerCollectionsAreDetachedAndViewsAreImmutable() {
        var keys = new ArrayList<>(List.of(new SampledTrack.Key<>(0, 1d)));
        var track = track(keys);
        keys.clear();
        assertEquals(1d, track.sample(100));
        assertThrows(UnsupportedOperationException.class, () -> track.keys().clear());
    }

    @Test void malformedTimesOrderingAndProgressAreRejected() {
        for (double t : new double[] {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new SampledTrack.Key<>(t, 0d));
            var single = track(List.of(new SampledTrack.Key<>(0, 1d)));
            assertThrows(IllegalArgumentException.class, () -> single.sample(t));
        }
        assertThrows(IllegalArgumentException.class, () -> track(List.of()));
        assertThrows(IllegalArgumentException.class, () -> track(List.of(new SampledTrack.Key<>(1, 0d), new SampledTrack.Key<>(0, 1d))));
        assertThrows(IllegalArgumentException.class, () -> track(List.of(new SampledTrack.Key<>(-Double.MAX_VALUE, 0d),
                new SampledTrack.Key<>(Double.MAX_VALUE, 1d))));
        assertThrows(NullPointerException.class, () -> track(Arrays.asList((SampledTrack.Key<Double>) null)));
        for (double result : new double[] {Double.NaN, Double.POSITIVE_INFINITY, -0.01, 1.01}) {
            var invalid = track(List.of(new SampledTrack.Key<>(0, 0d), new SampledTrack.Key<>(1, 1d, t -> result)));
            assertThrows(IllegalArgumentException.class, () -> invalid.sample(0.5));
        }
    }

    @Test void exactKeysDoNotEvaluateIncomingCurvesAndNullResultsFail() {
        var track = track(List.of(new SampledTrack.Key<>(0, 0d),
                new SampledTrack.Key<>(1, 1d, t -> { throw new AssertionError("endpoint curve"); })));
        assertEquals(1d, track.sample(1));
        var invalid = new SampledTrack<>(List.of(new SampledTrack.Key<>(0, 0d), new SampledTrack.Key<>(1, 1d)),
                (a, b, t) -> null);
        assertThrows(NullPointerException.class, () -> invalid.sample(0.5));
    }
}
