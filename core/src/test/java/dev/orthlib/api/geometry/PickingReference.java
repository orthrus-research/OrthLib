package dev.orthlib.api.geometry;

import java.lang.reflect.Field;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The picking as it was before it was made cheaper on a cold trace (ShapeSet.pick, its intersection,
 * Segment3's point along it and Affine3.normal), copied unchanged as the reference the current picking must equal
 * bit for bit. Only the inverse map is read reflectively, since it is private to Affine3.
 */
final class PickingReference {
    private PickingReference() {}

    static <T> PickResult<T> pick(List<IndexedShape<T>> shapes, Segment3 segment) {
        double bestFraction = Double.POSITIVE_INFINITY;
        int bestIndex = -1;
        BoxFace bestFace = BoxFace.MIN_X;
        for (int index = 0; index < shapes.size(); index++) {
            IndexedShape<T> shape = shapes.get(index);
            Crossing crossing = intersect(shape.bounds(), shape.localToQuery().toLocal(segment));
            if (crossing != null && crossing.fraction < bestFraction) {
                bestFraction = crossing.fraction;
                bestIndex = index;
                bestFace = crossing.face;
            }
        }
        if (bestIndex < 0) return new PickResult.Miss<>();
        IndexedShape<T> shape = shapes.get(bestIndex);
        return new PickResult.Hit<>(new ShapeHit<>(bestIndex, shape.value(), bestFraction,
            pointAt(segment, bestFraction), normal(shape.localToQuery(), bestFace), bestFace));
    }

    /** How many shapes cross at exactly the nearest fraction: more than one is a tie the input order decides. */
    static <T> int ties(List<IndexedShape<T>> shapes, Segment3 segment) {
        double best = Double.POSITIVE_INFINITY;
        int count = 0;
        for (IndexedShape<T> shape : shapes) {
            Crossing crossing = intersect(shape.bounds(), shape.localToQuery().toLocal(segment));
            if (crossing == null) continue;
            if (crossing.fraction < best) {
                best = crossing.fraction;
                count = 1;
            } else if (crossing.fraction == best) {
                count++;
            }
        }
        return count;
    }

    private record Crossing(double fraction, BoxFace face) {}

    private static @Nullable Crossing intersect(Bounds3 bounds, Segment3 ray) {
        Point3 origin = ray.start();
        if (bounds.contains(origin)) {
            for (int axis = 0; axis < 3; axis++) {
                if (origin.coordinate(axis) == bounds.minimum().coordinate(axis)) return new Crossing(0, BoxFace.lower(axis));
                if (origin.coordinate(axis) == bounds.maximum().coordinate(axis)) return new Crossing(0, BoxFace.upper(axis));
            }
        }
        double near = Double.NEGATIVE_INFINITY, far = Double.POSITIVE_INFINITY;
        BoxFace nearFace = BoxFace.MIN_X, farFace = BoxFace.MIN_X;
        for (int axis = 0; axis < 3; axis++) {
            double position = origin.coordinate(axis), direction = direction(ray, axis);
            double minimum = bounds.minimum().coordinate(axis), maximum = bounds.maximum().coordinate(axis);
            if (direction == 0) {
                if (position < minimum || position > maximum) return null;
                continue;
            }
            double lower = fraction(minimum, position, direction);
            double upper = fraction(maximum, position, direction);
            double enter = direction > 0 ? lower : upper;
            double exit = direction > 0 ? upper : lower;
            if (enter > near) {
                near = enter;
                nearFace = direction > 0 ? BoxFace.lower(axis) : BoxFace.upper(axis);
            }
            if (exit < far) {
                far = exit;
                farFace = direction > 0 ? BoxFace.upper(axis) : BoxFace.lower(axis);
            }
            if (near > far) return null;
        }
        boolean inside = bounds.strictlyContains(origin);
        double fraction = inside ? far : near;
        if (!(fraction >= 0 && fraction <= 1)) return null;
        BoxFace selected = inside ? farFace : nearFace;
        for (int axis = 0; axis < selected.axis() + 1; axis++) {
            double position = origin.coordinate(axis), direction = direction(ray, axis);
            double minimum = bounds.minimum().coordinate(axis), maximum = bounds.maximum().coordinate(axis);
            if ((direction == 0 && position == minimum) || (direction != 0 && fraction(minimum, position, direction) == fraction)) {
                selected = BoxFace.lower(axis);
                break;
            }
            if ((direction == 0 && position == maximum) || (direction != 0 && fraction(maximum, position, direction) == fraction)) {
                selected = BoxFace.upper(axis);
                break;
            }
        }
        return new Crossing(fraction, selected);
    }

    /** Segment3.pointAt as it was. */
    static Point3 pointAt(Segment3 segment, double fraction) {
        if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1) {
            throw new IllegalArgumentException("Fraction must be in [0, 1]");
        }
        if (fraction == 0) return segment.start();
        if (fraction == 1) return segment.end();
        Point3 start = segment.start();
        return new Point3(Math.fma(fraction, direction(segment, 0), start.x()),
            Math.fma(fraction, direction(segment, 1), start.y()), Math.fma(fraction, direction(segment, 2), start.z()));
    }

    private static double direction(Segment3 segment, int axis) {
        return segment.end().coordinate(axis) - segment.start().coordinate(axis);
    }

    private static double fraction(double bound, double origin, double direction) {
        double distance = Segment3.difference(bound, origin);
        double result = distance / direction;
        if (distance != 0 && result == 0) throw new IllegalArgumentException("Nonzero intersection fraction underflows");
        return result;
    }

    static Point3 normal(Affine3 map, BoxFace localFace) {
        double[] inverse = inverse(map);
        int offset = localFace.axis() * 3;
        double x = inverse[offset] * localFace.sign();
        double y = inverse[offset + 1] * localFace.sign();
        double z = inverse[offset + 2] * localFace.sign();
        double scale = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
        x /= scale;
        y /= scale;
        z /= scale;
        double length = Math.hypot(Math.hypot(x, y), z);
        return new Point3(x / length, y / length, z / length);
    }

    /** The unit-length check ShapeHit made of every normal. */
    static boolean unit(Point3 normal) {
        return !(Math.abs(Math.hypot(Math.hypot(normal.x(), normal.y()), normal.z()) - 1) > 1e-12);
    }

    private static final Field INVERSE;

    static {
        try {
            INVERSE = Affine3.class.getDeclaredField("inverse");
            INVERSE.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static double[] inverse(Affine3 map) {
        try {
            return (double[]) INVERSE.get(map);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }
}
