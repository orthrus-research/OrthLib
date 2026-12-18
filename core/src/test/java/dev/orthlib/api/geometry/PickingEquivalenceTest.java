package dev.orthlib.api.geometry;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

/**
 * The picking equals {@link PickingReference}, the picking as it was before, bit for bit: the same shape, value,
 * fraction, point, normal and face, the same misses, and a refusal where it refused. Coordinates are mostly on a
 * lattice of eighths, so corners, edges, shared and coplanar faces, starts on a face and equal shapes are common.
 */
class PickingEquivalenceTest {
    private static final List<Affine3> MAPS = maps();

    private static List<Affine3> maps() {
        var maps = new ArrayList<Affine3>();
        maps.add(Affine3.identity());
        maps.add(Affine3.of(1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0)); // the identity, not its shared instance
        maps.add(Affine3.translation(0.5, -1, 0.25));
        maps.add(Affine3.translation(-30_000_000, 64, 29_999_999.5));
        maps.add(Affine3.scale(2, 0.5, -1));
        maps.add(Affine3.scale(-0.25, 4, 1));
        maps.add(Affine3.of(2, 1, 0, 4, 0, 3, 0, -2, 0, 0, -4, 8));
        maps.add(Affine3.of(1, 0.5, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0));
        maps.add(Affine3.of(0, 0, -1, 3, 1, 0, 0, -7, 0, -1, 0, 11));
        maps.add(Affine3.of(0.6, -0.8, 0, 0, 0.8, 0.6, 0, 0, 0, 0, 1, 0));
        for (Orientation orientation : Orientation.all()) maps.add(orientation.aboutBlockCentre());
        return List.copyOf(maps);
    }

    private static double lattice(SplittableRandom random) { return (random.nextInt(41) - 16) / 8.0; }

    private static double coordinate(SplittableRandom random) {
        int kind = random.nextInt(20);
        if (kind == 0) return -0.0;
        if (kind == 1) return random.nextDouble(-3, 3);
        return lattice(random);
    }

    private static Bounds3 box(SplittableRandom random) {
        double x = lattice(random), y = lattice(random), z = lattice(random);
        return Bounds3.of(x, y, z, x + (1 + random.nextInt(16)) / 8.0, y + (1 + random.nextInt(16)) / 8.0,
            z + (1 + random.nextInt(16)) / 8.0);
    }

    private static List<IndexedShape<Integer>> shapes(SplittableRandom random, boolean identityOnly) {
        int count = 1 + random.nextInt(6);
        var shapes = new ArrayList<IndexedShape<Integer>>(count);
        for (int index = 0; index < count; index++) {
            if (index > 0 && random.nextInt(5) == 0) {
                IndexedShape<Integer> earlier = shapes.get(random.nextInt(index));
                shapes.add(new IndexedShape<>(index, earlier.bounds(), earlier.localToQuery()));
                continue;
            }
            Affine3 map = identityOnly || random.nextInt(3) > 0 ? Affine3.identity() : MAPS.get(random.nextInt(MAPS.size()));
            shapes.add(new IndexedShape<>(index, box(random), map));
        }
        return shapes;
    }

    /** A lattice point of eighths from low to high, the ends included. */
    private static double within(SplittableRandom random, double low, double high) {
        int steps = (int) Math.round((high - low) * 8);
        return low + random.nextInt(steps + 1) / 8.0;
    }

    private static Point3 point(SplittableRandom random, Affine3 near) {
        Point3 local = new Point3(coordinate(random), coordinate(random), coordinate(random));
        return random.nextInt(4) == 0 ? near.toQuery(local) : local;
    }

    private record Outcome(PickResult<Integer> result, Class<?> refusal) {}

    private static Outcome run(java.util.function.Supplier<PickResult<Integer>> pick) {
        try {
            return new Outcome(pick.get(), null);
        } catch (RuntimeException refused) {
            return new Outcome(null, refused.getClass());
        }
    }

    @Test void pickingEqualsTheReferenceBitForBit() {
        var random = new SplittableRandom(0x0a71b_06L);
        int hits = 0, boundaryStarts = 0, ties = 0, mapped = 0;
        for (int sample = 0; sample < 200_000; sample++) {
            List<IndexedShape<Integer>> shapes = shapes(random, sample % 2 == 0);
            Affine3 near = shapes.get(0).localToQuery();
            Point3 start = point(random, near), end = point(random, near);
            if (random.nextBoolean()) {
                // aim through a lattice point of one shape, so most segments meet something
                IndexedShape<Integer> target = shapes.get(random.nextInt(shapes.size()));
                Bounds3 b = target.bounds();
                Point3 aim = target.localToQuery().toQuery(new Point3(within(random, b.minimum().x(), b.maximum().x()),
                    within(random, b.minimum().y(), b.maximum().y()), within(random, b.minimum().z(), b.maximum().z())));
                end = new Point3(2 * aim.x() - start.x(), 2 * aim.y() - start.y(), 2 * aim.z() - start.z());
            }
            int axisAligned = random.nextInt(4);
            if (axisAligned > 0) {
                // keep one or two coordinates: segments along faces, edges and axes
                end = new Point3(axisAligned == 1 ? start.x() : end.x(), axisAligned == 2 ? start.y() : end.y(),
                    axisAligned == 3 ? start.z() : end.z());
            }
            Segment3 segment;
            try {
                segment = new Segment3(start, end);
            } catch (IllegalArgumentException empty) {
                continue;
            }
            ShapeSet<Integer> set = ShapeSet.of(shapes, ShapeSet.MAX_SHAPES);
            Outcome expected = run(() -> PickingReference.pick(shapes, segment));
            Outcome actual = run(() -> set.pick(segment));
            int at = sample;
            assertEquals(expected, actual, () -> "sample " + at + ": " + shapes + " along " + segment);
            if (expected.result() instanceof PickResult.Hit<Integer>(ShapeHit<Integer> hit)) {
                hits++;
                if (hit.fraction() == 0) boundaryStarts++;
                if (PickingReference.ties(shapes, segment) > 1) ties++;
                if (shapes.get(hit.shapeIndex()).localToQuery() != Affine3.identity()) mapped++;
            }
        }
        assertTrue(hits > 40_000, "hits " + hits);
        assertTrue(boundaryStarts > 1_000, "starts on a face " + boundaryStarts);
        assertTrue(ties > 2_000, "ties " + ties);
        assertTrue(mapped > 5_000, "hits on mapped shapes " + mapped);
    }

    /**
     * A set of one shape, which a pick reads without its loop when the shape has the shared identity map, equals the
     * reference, and the same shape picked through the loop (the set of the shape twice, whose tie keeps the first),
     * bit for bit at the edge cases: starts strictly inside, starts on a face, segments along a face, contacts on an
     * edge or a corner, segments ending on the surface, segments wholly inside, and misses. A set of one shape with
     * another identity instance or another map takes the loop, and is held to the reference as well.
     */
    @Test void oneShapeSetsEqualTheReferenceBitForBit() {
        var random = new SplittableRandom(0x0a71b_09L);
        int insideStarts = 0, faceStarts = 0, alongFaces = 0, edges = 0, endsOnSurface = 0, contained = 0, misses = 0;
        int looped = 0;
        for (int sample = 0; sample < 200_000; sample++) {
            Bounds3 box = box(random);
            Affine3 map = sample % 8 == 7 ? MAPS.get(1 + random.nextInt(MAPS.size() - 1)) : Affine3.identity();
            int kind = random.nextInt(8);
            Point3 start, end;
            switch (kind) {
                case 0 -> { // from strictly inside
                    start = inside(random, box);
                    end = point(random, map);
                }
                case 1 -> { // from a face
                    start = onFace(random, box);
                    end = point(random, map);
                }
                case 2 -> { // along a face: on its plane at both ends
                    start = onFace(random, box);
                    Point3 other = point(random, map);
                    int axis = planeAxis(box, start);
                    end = new Point3(axis == 0 ? start.x() : other.x(), axis == 1 ? start.y() : other.y(),
                        axis == 2 ? start.z() : other.z());
                }
                case 3 -> { // through an edge or a corner
                    start = point(random, map);
                    Point3 aim = onFace(random, box);
                    aim = new Point3(random.nextBoolean() ? box.minimum().x() : aim.x(), aim.y(),
                        random.nextBoolean() ? box.maximum().z() : aim.z());
                    end = new Point3(2 * aim.x() - start.x(), 2 * aim.y() - start.y(), 2 * aim.z() - start.z());
                }
                case 4 -> { // ending on the surface
                    start = point(random, map);
                    end = onFace(random, box);
                }
                case 5 -> { // wholly inside
                    start = inside(random, box);
                    end = inside(random, box);
                }
                default -> {
                    start = point(random, map);
                    end = point(random, map);
                }
            }
            Segment3 segment;
            try {
                segment = new Segment3(start, end);
            } catch (IllegalArgumentException empty) {
                continue;
            }
            var shape = new IndexedShape<>(sample, box, map);
            Outcome expected = run(() -> PickingReference.pick(List.of(shape), segment));
            Outcome actual = run(() -> ShapeSet.of(List.of(shape), 1).pick(segment));
            Outcome looping = run(() -> ShapeSet.of(List.of(shape, shape), 2).pick(segment));
            int at = sample;
            assertEquals(expected, actual, () -> "sample " + at + ": " + shape + " along " + segment);
            assertEquals(looping, actual, () -> "sample " + at + ", through the loop: " + shape + " along " + segment);
            if (map != Affine3.identity()) {
                looped++;
                continue;
            }
            if (actual.result() instanceof PickResult.Hit<Integer>(ShapeHit<Integer> hit)) {
                if (box.strictlyContains(start)) insideStarts++;
                if (hit.fraction() == 0) faceStarts++;
                if (kind == 2) alongFaces++;
                if (planes(box, hit.position()) > 1) edges++;
                if (hit.fraction() == 1) endsOnSurface++;
            } else if (actual.result() != null) {
                misses++;
                if (kind == 5) contained++;
            }
        }
        assertTrue(insideStarts > 10_000, "starts strictly inside " + insideStarts);
        assertTrue(faceStarts > 10_000, "starts on a face " + faceStarts);
        assertTrue(alongFaces > 10_000, "segments along a face " + alongFaces);
        assertTrue(edges > 10_000, "contacts on an edge or corner " + edges);
        assertTrue(endsOnSurface > 5_000, "segments ending on the surface " + endsOnSurface);
        assertTrue(contained > 10_000, "segments wholly inside " + contained);
        assertTrue(misses > 40_000, "misses " + misses);
        assertTrue(looped > 20_000, "one shape through the loop " + looped);
    }

    /** A lattice point of sixteenths strictly inside the box. */
    private static Point3 inside(SplittableRandom random, Bounds3 box) {
        Point3 min = box.minimum(), max = box.maximum();
        return new Point3(strictly(random, min.x(), max.x()), strictly(random, min.y(), max.y()),
            strictly(random, min.z(), max.z()));
    }

    private static double strictly(SplittableRandom random, double low, double high) {
        int steps = (int) Math.round((high - low) * 16);
        return low + (1 + random.nextInt(steps - 1)) / 16.0;
    }

    /** A lattice point of eighths on one of the box's faces, edges and corners included. */
    private static Point3 onFace(SplittableRandom random, Bounds3 box) {
        Point3 min = box.minimum(), max = box.maximum();
        double x = within(random, min.x(), max.x()), y = within(random, min.y(), max.y());
        double z = within(random, min.z(), max.z());
        double plane = random.nextBoolean() ? 0 : 1;
        return switch (random.nextInt(3)) {
            case 0 -> new Point3(plane == 0 ? min.x() : max.x(), y, z);
            case 1 -> new Point3(x, plane == 0 ? min.y() : max.y(), z);
            default -> new Point3(x, y, plane == 0 ? min.z() : max.z());
        };
    }

    /** The first axis on whose bounding planes the point lies. */
    private static int planeAxis(Bounds3 box, Point3 point) {
        if (point.x() == box.minimum().x() || point.x() == box.maximum().x()) return 0;
        if (point.y() == box.minimum().y() || point.y() == box.maximum().y()) return 1;
        return 2;
    }

    /** How many of the box's six planes the point lies on. */
    private static int planes(Bounds3 box, Point3 point) {
        int count = 0;
        if (point.x() == box.minimum().x() || point.x() == box.maximum().x()) count++;
        if (point.y() == box.minimum().y() || point.y() == box.maximum().y()) count++;
        if (point.z() == box.minimum().z() || point.z() == box.maximum().z()) count++;
        return count;
    }

    @Test void pointsAlongASegmentEqualTheReferenceBitForBit() {
        var random = new SplittableRandom(0x0a71b_08L);
        double[] fractions = {0, -0.0, 1, Double.MIN_VALUE, Math.nextDown(1.0), 0.5, 1e-300, -Double.MIN_VALUE,
            Math.nextUp(1.0), Double.NaN, Double.POSITIVE_INFINITY};
        int points = 0;
        for (int sample = 0; sample < 50_000; sample++) {
            Point3 start = new Point3(component(random), component(random), component(random));
            Point3 end = new Point3(component(random), component(random), component(random));
            if (sample % 3 == 0) end = new Point3(start.x(), end.y(), sample % 2 == 0 ? start.z() : end.z());
            Segment3 segment;
            try {
                segment = new Segment3(start, end);
            } catch (IllegalArgumentException empty) {
                continue;
            }
            double fraction = sample < fractions.length ? fractions[sample] : random.nextDouble();
            Object expected, actual;
            try {
                expected = PickingReference.pointAt(segment, fraction);
            } catch (RuntimeException refused) {
                expected = refused.getClass();
            }
            try {
                actual = segment.pointAt(fraction);
            } catch (RuntimeException refused) {
                actual = refused.getClass();
            }
            assertEquals(expected, actual, segment + " at " + fraction);
            if (expected instanceof Point3) points++;
        }
        assertTrue(points > 40_000, "points " + points);
    }

    /** A coordinate on the lattice of eighths, a signed zero, or any double of a range that can lose bits. */
    private static double component(SplittableRandom random) {
        return switch (random.nextInt(4)) {
            case 0 -> random.nextInt(-64, 65) / 8.0;
            case 1 -> random.nextBoolean() ? 0.0 : -0.0;
            case 2 -> random.nextDouble(-3e7, 3e7);
            default -> random.nextDouble(-1, 1) * Math.pow(2, random.nextInt(-60, 60));
        };
    }

    @Test void refusalsEqualTheReference() {
        var cases = new ArrayList<Object[]>();
        Bounds3 unit = Bounds3.of(0, 0, 0, 1, 1, 1);
        cases.add(new Object[] {List.of(new IndexedShape<>(0, unit)), new Segment3(new Point3(-Double.MIN_VALUE, .5, .5), new Point3(2, .5, .5))});
        cases.add(new Object[] {List.of(new IndexedShape<>(0, unit), new IndexedShape<>(1, unit, Affine3.translation(-Double.MAX_VALUE, 0, 0))),
            new Segment3(new Point3(1, .5, .5), new Point3(Double.MAX_VALUE, .5, .5))});
        cases.add(new Object[] {List.of(new IndexedShape<>(0, Bounds3.of(1e-310, 0, 0, 2e-310, 1, 1))),
            new Segment3(new Point3(0, .5, .5), new Point3(3e-310, .5, .5))});
        cases.add(new Object[] {List.of(new IndexedShape<>(0, Bounds3.of(-Double.MAX_VALUE, 0, 0, Double.MAX_VALUE, 1, 1))),
            new Segment3(new Point3(-1, .5, .5), new Point3(1, .5, .5))});
        cases.add(new Object[] {List.of(new IndexedShape<>(0, Bounds3.of(0x1p1022, 0, 0, 0x1.8p1022, 1, 1))),
            new Segment3(new Point3(-Double.MIN_VALUE, .5, .5), new Point3(0x1p1023, .5, .5))});
        // A start on a face of the box hits there at zero, without dividing by the other planes, one of which
        // would underflow here.
        cases.add(new Object[] {List.of(new IndexedShape<>(0, Bounds3.of(-1e-300, 0, 0, 1, 1, 1))),
            new Segment3(new Point3(0, 0, .5), new Point3(1e300, .5, .5))});
        // A set of one shape: the distance to a plane overflows, and a fraction on the y axis underflows.
        cases.add(new Object[] {List.of(new IndexedShape<>(0, Bounds3.of(0x1.8p1023, 0, 0, Double.MAX_VALUE, 1, 1))),
            new Segment3(new Point3(-0x1p1023, .5, .5), new Point3(0, .5, .5))});
        cases.add(new Object[] {List.of(new IndexedShape<>(0, unit)),
            new Segment3(new Point3(.5, -Double.MIN_VALUE, .5), new Point3(.5, 2, .5))});
        int refused = 0, refusedAlone = 0;
        for (Object[] c : cases) {
            @SuppressWarnings("unchecked") var shapes = (List<IndexedShape<Integer>>) c[0];
            var segment = (Segment3) c[1];
            Outcome expected = run(() -> PickingReference.pick(shapes, segment));
            Outcome actual = run(() -> ShapeSet.of(shapes, ShapeSet.MAX_SHAPES).pick(segment));
            assertEquals(expected, actual, shapes + " along " + segment);
            if (expected.refusal() != null) refused++;
            if (shapes.size() == 1) {
                // a set of one shape refuses where the same shape refuses through the loop
                IndexedShape<Integer> shape = shapes.get(0);
                Outcome looping = run(() -> ShapeSet.of(List.of(shape, shape), 2).pick(segment));
                assertEquals(looping, actual, shapes + " along " + segment);
                if (expected.refusal() != null) refusedAlone++;
            }
        }
        assertTrue(refused >= 2, "refusals exercised: " + refused);
        assertTrue(refusedAlone >= 2, "refusals of a set of one shape exercised: " + refusedAlone);
    }

    @Test void normalsEqualTheReferenceForEveryMapAndFace() {
        for (Affine3 map : MAPS) {
            for (BoxFace face : BoxFace.values()) {
                assertEquals(PickingReference.normal(map, face), map.normal(face), map + " " + face);
            }
        }
        Point3 west = Affine3.identity().normal(BoxFace.MIN_X);
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(west.y()), "a negative zero is kept");
    }

    @Test void unitNormalCheckEqualsTheReference() {
        var random = new SplittableRandom(0x0a71b_07L);
        var normals = new ArrayList<Point3>();
        for (int axis = 0; axis < 3; axis++) {
            for (double sign : new double[] {-1, 1, -0.0, 0.0, Math.nextUp(1.0), Math.nextDown(1.0), 1 + 1e-12, 1 - 2e-12}) {
                double[] c = {-0.0, 0.0, -0.0};
                c[axis] = sign;
                normals.add(new Point3(c[0], c[1], c[2]));
            }
        }
        for (int i = 0; i < 20_000; i++) {
            double x = random.nextDouble(-1, 1), y = random.nextDouble(-1, 1), z = random.nextDouble(-1, 1);
            double length = Math.sqrt(x * x + y * y + z * z);
            double off = random.nextInt(3) == 0 ? 0 : random.nextDouble(-3e-12, 3e-12);
            normals.add(new Point3(x / length + off, y / length, z / length));
        }
        for (Point3 normal : normals) {
            boolean accepted;
            try {
                new ShapeHit<>(0, "v", 0.5, new Point3(0, 0, 0), normal, BoxFace.MIN_X);
                accepted = true;
            } catch (IllegalArgumentException refused) {
                accepted = false;
            }
            assertEquals(PickingReference.unit(normal), accepted, normal.toString());
        }
    }
}
