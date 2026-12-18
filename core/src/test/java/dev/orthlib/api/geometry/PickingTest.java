package dev.orthlib.api.geometry;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

class PickingTest {
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);
    private static final ShapeSet<String> CUBE = ShapeSet.of(List.of(new IndexedShape<>("body", UNIT)), 1);

    @Test void sixFacesAndInclusiveEndpoints() {
        Point3[] starts = {point(-1, .5, .5), point(2, .5, .5), point(.5, -1, .5),
            point(.5, 2, .5), point(.5, .5, -1), point(.5, .5, 2)};
        Point3[] ends = {point(0, .5, .5), point(1, .5, .5), point(.5, 0, .5),
            point(.5, 1, .5), point(.5, .5, 0), point(.5, .5, 1)};
        for (int i = 0; i < starts.length; i++) {
            var hit = hit(CUBE.pick(new Segment3(starts[i], ends[i])));
            assertEquals(BoxFace.values()[i], hit.localFace());
            assertEquals(1, hit.fraction());
            assertEquals(ends[i], hit.position());
            assertEquals(0, hit.shapeIndex());
            assertEquals("body", hit.value());
        }
    }

    @Test void insideUsesExitAndContainedSegmentHasNoSurfaceCrossing() {
        var hit = hit(CUBE.pick(segment(.25, .5, .5, 2, .5, .5)));
        assertEquals(BoxFace.MAX_X, hit.localFace());
        assertEquals(3.0 / 7.0, hit.fraction());
        assertEquals(point(1, .5, .5), hit.position());
        assertInstanceOf(PickResult.Miss.class, CUBE.pick(segment(.25, .5, .5, .75, .5, .5)));
    }

    @Test void boundaryStartHitsZeroForInwardOutwardAndTangentDirections() {
        for (Point3 end : List.of(point(1, .5, .5), point(-1, .5, .5), point(0, 2, .5))) {
            var hit = hit(CUBE.pick(new Segment3(point(0, .5, .5), end)));
            assertEquals(0, hit.fraction());
            assertEquals(BoxFace.MIN_X, hit.localFace());
        }
    }

    @Test void parallelSignedZeroAndTangentContacts() {
        var hit = hit(CUBE.pick(segment(-1, -0.0, .5, 2, 0.0, .5)));
        assertEquals(BoxFace.MIN_X, hit.localFace());
        assertEquals(1.0 / 3, hit.fraction());
        assertInstanceOf(PickResult.Miss.class, CUBE.pick(segment(-1, -1, .5, 2, -1, .5)));
        assertEquals(1, hit(CUBE.pick(segment(-1, -1, .5, 0, 0, .5))).fraction());
        assertEquals(BoxFace.MIN_X, hit(CUBE.pick(segment(0, -1, .5, 0, .5, .5))).localFace());
        assertEquals(BoxFace.MAX_X, hit(CUBE.pick(segment(.5, -1, .5, 1.5, 1, .5))).localFace());
    }

    @Test void equalShapeAndCornerTiesAreStableWithoutDistanceEpsilon() {
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("first", UNIT), new IndexedShape<>("second", UNIT)), 2);
        var corner = hit(shapes.pick(segment(-1, -1, -1, 1, 1, 1)));
        assertEquals("first", corner.value());
        assertEquals(BoxFace.MIN_X, corner.localFace());
        assertEquals(BoxFace.MAX_X, hit(CUBE.pick(segment(.5, .5, .5, 2, 2, 2))).localFace());
        var close = ShapeSet.of(List.of(new IndexedShape<>("far", UNIT, Affine3.translation(Math.ulp(1.0), 0, 0)),
            new IndexedShape<>("near", UNIT)), 2);
        assertEquals("near", hit(close.pick(segment(-1, .5, .5, 1, .5, .5))).value());
    }

    @Test void tinyNonzeroDirectionsDoNotUseOverflowingReciprocals() {
        var tiny = ShapeSet.of(List.of(new IndexedShape<>("tiny", Bounds3.of(1e-310, 0, 0, 2e-310, 1, 1))), 1);
        var hit = hit(tiny.pick(segment(0, .5, .5, 3e-310, .5, .5)));
        assertTrue(hit.fraction() > .32 && hit.fraction() < .34);
        assertEquals(BoxFace.MIN_X, hit.localFace());
        assertEquals(1e-310, hit.position().x(), Double.MIN_VALUE);
    }

    @Test void transformsPreserveFractionAndUseInverseTransposeNormals() {
        var map = Affine3.of(2, 1, 0, 4, 0, 3, 0, -2, 0, 0, -4, 8);
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("mapped", UNIT, map)), 1);
        var local = segment(-1, .5, .5, 2, .5, .5);
        var hit = hit(shapes.pick(new Segment3(map.toQuery(local.start()), map.toQuery(local.end()))));
        assertEquals(1.0 / 3.0, hit.fraction(), 1e-12);
        assertEquals(BoxFace.MIN_X, hit.localFace());
        assertPoint(point(-3 / Math.sqrt(10), 1 / Math.sqrt(10), 0), hit.normal(), 1e-12);
        assertPoint(map.toQuery(point(0, .5, .5)), hit.position(), 1e-12);
        var reflected = hit(shapes.pick(new Segment3(map.toQuery(point(.5, .5, -1)), map.toQuery(point(.5, .5, 2)))));
        assertEquals(BoxFace.MIN_Z, reflected.localFace());
        assertPoint(point(0, 0, 1), reflected.normal(), 1e-12);
    }

    @Test void differentShapeScalesDoNotChangeNearestOrdering() {
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("far", UNIT, Affine3.of(.5, 0, 0, 10, 0, 1, 0, 0, 0, 0, 1, 0)),
            new IndexedShape<>("near", UNIT, Affine3.scale(2, 1, 1))), 2);
        assertEquals("near", hit(shapes.pick(segment(-1, .5, .5, 20, .5, .5))).value());
    }

    @Test void coordinatePermutationsAndReflectionsPreserveNormals() {
        for (int x : new int[] {-1, 1}) for (int y : new int[] {-1, 1}) for (int z : new int[] {-1, 1}) {
            var map = Affine3.of(0, 0, z, 3, x, 0, 0, -7, 0, y, 0, 11);
            var shapes = ShapeSet.of(List.of(new IndexedShape<>("mapped", UNIT, map)), 1);
            var hit = hit(shapes.pick(new Segment3(map.toQuery(point(-1, .5, .5)), map.toQuery(point(2, .5, .5)))));
            assertEquals(BoxFace.MIN_X, hit.localFace());
            assertPoint(point(0, -x, 0), hit.normal(), 1e-12);
            assertEquals(1.0 / 3, hit.fraction(), 1e-12);
        }
    }

    @Test void largePositiveAndNegativeTranslationsRetainLocalFractions() {
        for (double origin : new double[] {-30_000_000, 30_000_000, -0x1p40, 0x1p40}) {
            var map = Affine3.translation(origin, origin, origin);
            var shape = ShapeSet.of(List.of(new IndexedShape<>("translated", UNIT, map)), 1);
            var hit = hit(shape.pick(segment(origin - 1, origin + .5, origin + .5, origin + 1, origin + .5, origin + .5)));
            assertEquals(.5, hit.fraction());
            assertEquals(origin, hit.position().x());
        }
    }

    @Test void singularNonfiniteAndUnrepresentableInputsReject() {
        assertThrows(IllegalArgumentException.class, () -> Affine3.scale(1, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> Affine3.of(1, 2, 3, 0, 2, 4, 6, 0, 0, 0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> Affine3.scale(Double.MIN_VALUE, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> Affine3.translation(Double.POSITIVE_INFINITY, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> point(Double.NaN, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Bounds3.of(0, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> segment(0, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> segment(-Double.MAX_VALUE, 0, 0, Double.MAX_VALUE, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Affine3.scale(1e-200, 1, 1).toLocal(point(1e200, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> Segment3.ray(point(0x1p60, 0, 0), point(1, 0, 0), .5));
        assertThrows(IllegalArgumentException.class, () -> CUBE.pick(segment(-Double.MIN_VALUE, .5, .5, 2, .5, .5)));
    }

    @Test void boundedRayMagnitudeAndQueryConversions() {
        var ray = Segment3.ray(point(-2, .5, .5), point(Double.MAX_VALUE, 0, 0), 4);
        assertEquals(point(2, .5, .5), ray.end());
        assertEquals(.5, hit(CUBE.pick(ray)).fraction());
        assertThrows(IllegalArgumentException.class, () -> Segment3.ray(point(0, 0, 0), point(0, 0, 0), 1));
        assertThrows(IllegalArgumentException.class, () -> Segment3.ray(point(0, 0, 0), point(1, 0, 0), Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> ray.pointAt(1.00001));
    }

    @Test void rayNormalizationRejectsLostComponentsAcrossAxesAndSigns() {
        for (int smallAxis = 0; smallAxis < 3; smallAxis++) {
            for (int largeAxis = 0; largeAxis < 3; largeAxis++) {
                if (smallAxis == largeAxis) continue;
                for (int smallSign : new int[] {-1, 1}) for (int largeSign : new int[] {-1, 1}) {
                    double[] start = new double[3], end = new double[3], direction = new double[3];
                    double[] minimum = {-1, -1, -1}, maximum = {1, 1, 1};
                    start[smallAxis] = -smallSign * Double.MIN_VALUE;
                    end[smallAxis] = smallSign * Double.MIN_VALUE;
                    end[largeAxis] = largeSign * 0x1p1023;
                    direction[smallAxis] = smallSign * Double.MIN_VALUE;
                    direction[largeAxis] = largeSign * 0x1p1022;
                    minimum[smallAxis] = smallSign > 0 ? 0 : -1;
                    maximum[smallAxis] = smallSign > 0 ? 1 : 0;
                    minimum[largeAxis] = largeSign > 0 ? 0x1p1022 : -0x1.8p1022;
                    maximum[largeAxis] = largeSign > 0 ? 0x1.8p1022 : -0x1p1022;
                    var shapes = ShapeSet.of(List.of(new IndexedShape<>("crossing",
                        new Bounds3(point(minimum), point(maximum)))), 1);
                    Point3 origin = point(start), heading = point(direction);

                    var explicitHit = hit(shapes.pick(new Segment3(origin, point(end))));
                    assertEquals(.5, explicitHit.fraction());
                    assertEquals(0, explicitHit.position().coordinate(smallAxis));
                    assertEquals(largeSign * 0x1p1022, explicitHit.position().coordinate(largeAxis));
                    assertThrows(IllegalArgumentException.class, () -> Segment3.ray(origin, heading, 0x1p1023));
                }
            }
        }
    }

    @Test void rayNormalizationPreservesRepresentableSubnormalComponentsAndSignedZero() {
        for (int smallAxis = 0; smallAxis < 3; smallAxis++) {
            for (int largeAxis = 0; largeAxis < 3; largeAxis++) {
                if (smallAxis == largeAxis) continue;
                for (int smallSign : new int[] {-1, 1}) for (int largeSign : new int[] {-1, 1}) {
                    double[] direction = {-0.0, -0.0, -0.0}, expected = new double[3];
                    direction[smallAxis] = expected[smallAxis] = smallSign * Double.MIN_VALUE;
                    direction[largeAxis] = expected[largeAxis] = largeSign;
                    assertEquals(point(expected), Segment3.ray(point(0, 0, 0), point(direction), 1).end());
                }
            }
        }
    }

    @Test void admissionCopiesListsAndArraysAndPreservesPayloadIdentity() {
        Object payload = new Object();
        var input = new ArrayList<IndexedShape<Object>>();
        input.add(new IndexedShape<>(payload, UNIT));
        var admitted = ShapeSet.of(input, 1);
        input.clear();
        assertSame(payload, hit(admitted.pick(segment(-1, .5, .5, 2, .5, .5))).value());
        assertThrows(UnsupportedOperationException.class, () -> admitted.shapes().clear());
        double[] coefficients = {1, 0, 0, 3, 0, 1, 0, 4, 0, 0, 1, 5};
        Affine3 transform = Affine3.of(coefficients);
        coefficients[3] = 99;
        transform.coefficients()[3] = 101;
        assertEquals(point(3, 4, 5), transform.toQuery(point(0, 0, 0)));
    }

    @Test void shapeLimitsRejectBeforeCopyAndEmptyGeometryMisses() {
        var inaccessible = new java.util.AbstractList<IndexedShape<String>>() {
            @Override public int size() { return 2; }
            @Override public IndexedShape<String> get(int index) { throw new AssertionError("Must not traverse over-budget input"); }
        };
        assertThrows(IllegalArgumentException.class, () -> ShapeSet.of(inaccessible, 1));
        assertThrows(IllegalArgumentException.class, () -> ShapeSet.of(List.of(), ShapeSet.MAX_SHAPES + 1));
        assertInstanceOf(PickResult.Miss.class, ShapeSet.of(List.of(), 0).pick(segment(0, 0, 0, 1, 0, 0)));
    }

    @Test void overflowInOneShapeCannotReturnAnotherShapesPartialHit() {
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("hit", UNIT),
            new IndexedShape<>("unrepresentable", UNIT, Affine3.translation(-Double.MAX_VALUE, 0, 0))), 2);
        assertThrows(IllegalArgumentException.class, () -> shapes.pick(segment(1, .5, .5, Double.MAX_VALUE, .5, .5)));
    }

    @Test void immutableGeometrySupportsConcurrentQueries() throws Exception {
        try (var workers = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<java.util.concurrent.Future<PickResult<String>>>();
            for (int i = 0; i < 100; i++) tasks.add(workers.submit(() -> CUBE.pick(segment(-1, .5, .5, 2, .5, .5))));
            for (var result : tasks) assertEquals(1.0 / 3, hit(result.get()).fraction());
        }
    }

    @Test void randomizedSlabsMatchIndependentFaceEnumeration() {
        var random = new Random(0x0a71bL);
        for (int sample = 0; sample < 5_000; sample++) {
            double x = random.nextDouble(-10, 10), y = random.nextDouble(-10, 10), z = random.nextDouble(-10, 10);
            Bounds3 box = Bounds3.of(x, y, z, x + random.nextDouble(.1, 4), y + random.nextDouble(.1, 4), z + random.nextDouble(.1, 4));
            Segment3 segment = new Segment3(randomPoint(random), randomPoint(random));
            var actual = ShapeSet.of(List.of(new IndexedShape<>(sample, box)), 1).pick(segment);
            double expected = faceOracle(box, segment);
            if (Double.isInfinite(expected)) assertInstanceOf(PickResult.Miss.class, actual, "sample " + sample);
            else assertEquals(expected, hit(actual).fraction(), 1e-12, "sample " + sample);
        }
    }

    private static double faceOracle(Bounds3 box, Segment3 segment) {
        double best = Double.POSITIVE_INFINITY;
        for (BoxFace face : BoxFace.values()) {
            int axis = face.axis();
            double direction = segment.end().coordinate(axis) - segment.start().coordinate(axis);
            if (direction == 0) continue;
            double plane = (face.sign() < 0 ? box.minimum() : box.maximum()).coordinate(axis);
            double t = (plane - segment.start().coordinate(axis)) / direction;
            if (t < 0 || t > 1) continue;
            Point3 point = segment.pointAt(t);
            boolean contained = true;
            for (int other = 0; other < 3; other++) if (other != axis) {
                if (point.coordinate(other) < box.minimum().coordinate(other) || point.coordinate(other) > box.maximum().coordinate(other)) contained = false;
            }
            if (contained) best = Math.min(best, t);
        }
        return best;
    }

    private static Point3 randomPoint(Random random) { return point(random.nextDouble(-12, 12), random.nextDouble(-12, 12), random.nextDouble(-12, 12)); }
    private static Point3 point(double x, double y, double z) { return new Point3(x, y, z); }
    private static Point3 point(double[] coordinates) { return point(coordinates[0], coordinates[1], coordinates[2]); }
    private static Segment3 segment(double x, double y, double z, double ex, double ey, double ez) { return new Segment3(point(x, y, z), point(ex, ey, ez)); }
    private static <T> ShapeHit<T> hit(PickResult<T> result) {
        if (result instanceof PickResult.Hit<T> found) return found.hit();
        throw new AssertionError("Expected hit: " + result);
    }
    private static void assertPoint(Point3 expected, Point3 actual, double tolerance) {
        assertEquals(expected.x(), actual.x(), tolerance);
        assertEquals(expected.y(), actual.y(), tolerance);
        assertEquals(expected.z(), actual.z(), tolerance);
    }
}
