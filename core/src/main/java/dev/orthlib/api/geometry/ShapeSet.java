package dev.orthlib.api.geometry;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Complete ordered local geometry. Immutable geometry can be queried concurrently;
 * callers remain responsible for opaque payload lifetime. No callback or world read occurs.
 */
public final class ShapeSet<T> {
    public static final int MAX_SHAPES = 65_536;
    private final List<IndexedShape<T>> shapes;

    private ShapeSet(List<IndexedShape<T>> shapes) { this.shapes = shapes; }

    /**
     * Checks the explicit count budget before copying; no admission transfers payload ownership.
     * The caller must keep the list stable during this operation. A changing reported size rejects.
     */
    public static <T> ShapeSet<T> of(List<IndexedShape<T>> shapes, int maximumShapes) {
        Objects.requireNonNull(shapes);
        if (maximumShapes < 0 || maximumShapes > MAX_SHAPES) throw new IllegalArgumentException("Invalid shape budget");
        int count = shapes.size();
        if (count < 0 || count > maximumShapes) throw new IllegalArgumentException("Shape budget exceeded");
        var copy = new ArrayList<IndexedShape<T>>(count);
        var iterator = shapes.iterator();
        for (int index = 0; index < count; index++) {
            if (!iterator.hasNext()) throw new IllegalArgumentException("Shape input changed during admission");
            copy.add(Objects.requireNonNull(iterator.next()));
        }
        if (iterator.hasNext() || shapes.size() != count) throw new IllegalArgumentException("Shape input changed during admission");
        return new ShapeSet<>(List.copyOf(copy));
    }

    public List<IndexedShape<T>> shapes() { return shapes; }

    /**
     * Finds the nearest boundary crossing. Exact ties retain input order; inside
     * starts use the first exit, contained segments miss, boundary starts hit at zero.
     * Numeric conversion failure rejects the query rather than returning partial evidence.
     */
    public PickResult<T> pick(Segment3 segment) {
        Objects.requireNonNull(segment);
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
            segment.pointAt(bestFraction), shape.localToQuery().normal(bestFace), bestFace));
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
            double position = origin.coordinate(axis), direction = ray.direction(axis);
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
        // A boundary contact can include a coplanar face or an exit plane even
        // when another plane determined admission. All incident faces use one order.
        BoxFace selected = inside ? farFace : nearFace;
        for (int axis = 0; axis < selected.axis() + 1; axis++) {
            double position = origin.coordinate(axis), direction = ray.direction(axis);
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

    private static double fraction(double bound, double origin, double direction) {
        double distance = Segment3.difference(bound, origin);
        double result = distance / direction;
        if (distance != 0 && result == 0) throw new IllegalArgumentException("Nonzero intersection fraction underflows");
        return result;
    }
}
