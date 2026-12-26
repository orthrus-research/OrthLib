package dev.orthlib.api.geometry;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.*;

/** Composition and inverse residuals of {@link Affine3}, checked against sequential application of the maps. */
class Affine3CompositionTest {
    private static final double RESIDUAL = 1e-12;

    /** A well-conditioned map: diagonally dominant, each diagonal entry of either sign, with any translation. */
    private static Affine3 sample(SplittableRandom random) {
        double[] c = new double[12];
        for (int r = 0; r < 3; r++) {
            for (int col = 0; col < 3; col++) c[r * 4 + col] = random.nextDouble(-1, 1);
            c[r * 4 + r] = (random.nextBoolean() ? 1 : -1) * random.nextDouble(2.5, 4);
            c[r * 4 + 3] = random.nextDouble(-16, 16);
        }
        return Affine3.of(c);
    }

    private static Point3 point(SplittableRandom random) {
        return new Point3(random.nextDouble(-8, 8), random.nextDouble(-8, 8), random.nextDouble(-8, 8));
    }

    private static void assertClose(Point3 expected, Point3 actual, double scale) {
        double tolerance = RESIDUAL * Math.max(1, scale);
        assertEquals(expected.x(), actual.x(), tolerance);
        assertEquals(expected.y(), actual.y(), tolerance);
        assertEquals(expected.z(), actual.z(), tolerance);
    }

    private static double magnitude(Point3 p) {
        return Math.max(Math.abs(p.x()), Math.max(Math.abs(p.y()), Math.abs(p.z())));
    }

    @Test void thenAppliesThisFirstAndTheArgumentSecond() {
        var random = new SplittableRandom(0x0151L);
        for (int trial = 0; trial < 2_000; trial++) {
            Affine3 first = sample(random), second = sample(random);
            Point3 p = point(random);
            Point3 sequential = second.toQuery(first.toQuery(p));
            assertClose(sequential, first.then(second).toQuery(p), magnitude(sequential) * 100);
        }
        Affine3 translate = Affine3.translation(1, 0, 0);
        Affine3 scale = Affine3.scale(2, 2, 2);
        assertEquals(new Point3(2, 0, 0), translate.then(scale).toQuery(new Point3(0, 0, 0)));
        assertEquals(new Point3(1, 0, 0), scale.then(translate).toQuery(new Point3(0, 0, 0)));
    }

    @Test void compositionIsAssociativeWithinResidual() {
        var random = new SplittableRandom(0x0152L);
        for (int trial = 0; trial < 1_000; trial++) {
            Affine3 a = sample(random), b = sample(random), c = sample(random);
            Point3 p = point(random);
            Point3 left = a.then(b).then(c).toQuery(p);
            Point3 right = a.then(b.then(c)).toQuery(p);
            assertClose(left, right, magnitude(left) * 1_000);
        }
    }

    @Test void inverseUndoesTheMapWithinResidual() {
        var random = new SplittableRandom(0x0153L);
        for (int trial = 0; trial < 2_000; trial++) {
            Affine3 map = sample(random);
            Affine3 inverse = map.inverse();
            Point3 p = point(random);
            assertClose(p, inverse.toQuery(map.toQuery(p)), magnitude(map.toQuery(p)) * 1_000);
            assertClose(p, map.toQuery(inverse.toQuery(p)), magnitude(inverse.toQuery(p)) * 1_000);
            assertClose(map.toLocal(p), inverse.toQuery(p), magnitude(p) * 1_000);
            double[] product = map.then(inverse).coefficients();
            for (int r = 0; r < 3; r++) for (int col = 0; col < 3; col++) {
                assertEquals(r == col ? 1 : 0, product[r * 4 + col], 1e-10);
            }
        }
    }

    @Test void identityIsNeutralAndSelfInverse() {
        Affine3 map = Affine3.of(2, 1, 0, 3, 0, 1, 0, -1, 0, 0, 4, 0.5);
        assertSame(map, Affine3.identity().then(map));
        assertSame(map, map.then(Affine3.identity()));
        assertSame(Affine3.identity(), Affine3.identity().inverse());
        assertEquals(Affine3.identity(), Affine3.translation(1, 2, 3).then(Affine3.translation(-1, -2, -3)));
    }

    @Test void exactMapsComposeAndInvertExactly() {
        Affine3 translate = Affine3.translation(0.5, -0.25, 3);
        Affine3 scale = Affine3.scale(2, 0.5, -4);
        assertEquals(Affine3.of(2, 0, 0, 1, 0, 0.5, 0, -0.125, 0, 0, -4, -12), translate.then(scale));
        assertEquals(Affine3.translation(-0.5, 0.25, -3), translate.inverse());
        assertEquals(Affine3.scale(0.5, 2, -0.25), scale.inverse());
        assertEquals(translate, translate.inverse().inverse());
    }

    @Test void negativeZeroIsStoredAsZero() {
        Affine3 negative = Affine3.of(1, -0.0, 0, -0.0, -0.0, 1, 0, 0, 0, 0, 1, -0.0);
        assertEquals(Affine3.identity(), negative);
        assertEquals(Affine3.identity().hashCode(), negative.hashCode());
        for (double c : negative.coefficients()) assertNotEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(c));
        // -1 * 0 terms appear when a half turn is composed with itself.
        Affine3 half = Affine3.of(-1, 0, 0, 0, 0, 1, 0, 0, 0, 0, -1, 0);
        assertEquals(Affine3.identity(), half.then(half));
        assertEquals(half, half.inverse());
    }

    @Test void compositionThatIsNotAdmittedRejects() {
        Affine3 tiny = Affine3.scale(1e-200, 1e-200, 1e-200);
        assertThrows(IllegalArgumentException.class, () -> tiny.then(tiny));
        Affine3 huge = Affine3.scale(1e200, 1e200, 1e200);
        assertThrows(IllegalArgumentException.class, () -> huge.then(huge));
        assertThrows(IllegalArgumentException.class, () -> Affine3.translation(1e308, 0, 0).then(Affine3.translation(1e308, 0, 0)));
        assertThrows(NullPointerException.class, () -> tiny.then(null));
    }

    @Test void normalsOfComposedMapsAgreeWithSequentialNormals() {
        for (Orientation a : List.of(Orientation.quarterTurn(BoxFace.MAX_X, 1), Orientation.quarterTurn(BoxFace.MIN_Z, 3))) {
            Affine3 composed = a.affine().then(Affine3.scale(2, 3, 4)).then(Affine3.translation(1, 1, 1));
            for (BoxFace face : BoxFace.values()) {
                BoxFace turned = a.apply(face);
                double[] expected = new double[3];
                expected[turned.axis()] = turned.sign();
                Point3 normal = composed.normal(face);
                assertEquals(expected[0], normal.x(), 1e-15);
                assertEquals(expected[1], normal.y(), 1e-15);
                assertEquals(expected[2], normal.z(), 1e-15);
            }
        }
    }

    @Test void eachCoefficientReadsTheCopyAndAllocatesNothing() {
        SplittableRandom random = new SplittableRandom(41);
        Affine3 map = sample(random);
        double[] copy = map.coefficients();
        for (int index = 0; index < 12; index++) assertEquals(copy[index], map.coefficient(index));
        assertThrows(IndexOutOfBoundsException.class, () -> map.coefficient(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> map.coefficient(12));
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        double sink = 0;
        for (int round = 0; round < 4; round++) {
            long before = threads.getCurrentThreadAllocatedBytes();
            for (int repeat = 0; repeat < 100_000; repeat++) sink += map.coefficient(repeat % 12);
            long after = threads.getCurrentThreadAllocatedBytes();
            if (round == 3) assertEquals(0, after - before);
        }
        assertTrue(Double.isFinite(sink));
    }
}
