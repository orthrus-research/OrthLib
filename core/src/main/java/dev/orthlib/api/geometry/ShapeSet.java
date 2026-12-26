package dev.orthlib.api.geometry;

import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Objects;

/**
 * Complete ordered local geometry. Immutable geometry can be queried concurrently;
 * callers remain responsible for opaque payload lifetime. No callback or world read occurs.
 */
public final class ShapeSet<T> {
    public static final int MAX_SHAPES = 65_536;
    private static final PickResult.Miss<?> MISS = new PickResult.Miss<>();
    /** The admitted shapes, in order; never written after admission. */
    private final IndexedShape<T>[] shapes;
    /** The list {@link #shapes()} gives, made on first request; immutable, so a racing second copy is harmless. */
    private @Nullable List<IndexedShape<T>> list;
    /** The only shape of a set of one shape with the identity map, as a block with one box gives; else null. */
    private final @Nullable Alone<T> alone;

    private ShapeSet(IndexedShape<T>[] shapes) {
        this.shapes = shapes;
        alone = shapes.length == 1 && shapes[0].localToQuery() == Affine3.identity() ? new Alone<>(shapes[0]) : null;
    }

    /**
     * The value and box coordinates of a set's only shape, which a pick reads here rather than through the shape, its
     * bounds and their two points. Only a set of one shape makes one, so a set of several, often made for one trace,
     * carries only the null reference.
     */
    private static final class Alone<T> {
        final T value;
        final double minX, minY, minZ, maxX, maxY, maxZ;

        Alone(IndexedShape<T> shape) {
            Point3 min = shape.bounds().minimum(), max = shape.bounds().maximum();
            value = shape.value();
            minX = min.x();
            minY = min.y();
            minZ = min.z();
            maxX = max.x();
            maxY = max.y();
            maxZ = max.z();
        }
    }

    /**
     * Checks the explicit count budget before copying; no admission transfers payload ownership.
     * The caller must keep the list stable during this operation. A changing reported size rejects.
     */
    public static <T> ShapeSet<T> of(List<IndexedShape<T>> shapes, int maximumShapes) {
        Objects.requireNonNull(shapes);
        if (maximumShapes < 0 || maximumShapes > MAX_SHAPES) throw new IllegalArgumentException("Invalid shape budget");
        int count = shapes.size();
        if (count < 0 || count > maximumShapes) throw new IllegalArgumentException("Shape budget exceeded");
        @SuppressWarnings("unchecked")
        IndexedShape<T>[] copy = (IndexedShape<T>[]) new IndexedShape<?>[count];
        var iterator = shapes.iterator();
        for (int index = 0; index < count; index++) {
            if (!iterator.hasNext()) throw new IllegalArgumentException("Shape input changed during admission");
            copy[index] = Objects.requireNonNull(iterator.next());
        }
        if (iterator.hasNext() || shapes.size() != count) throw new IllegalArgumentException("Shape input changed during admission");
        return new ShapeSet<>(copy);
    }

    /** The shapes in order, as an immutable list. */
    public List<IndexedShape<T>> shapes() {
        List<IndexedShape<T>> shapes = list;
        if (shapes == null) list = shapes = List.of(this.shapes);
        return shapes;
    }

    /**
     * Finds the nearest boundary crossing. Exact ties retain input order; inside
     * starts use the first exit, contained segments miss, boundary starts hit at zero.
     * Numeric conversion failure rejects the query rather than returning partial evidence.
     */
    public PickResult<T> pick(Segment3 segment) {
        Objects.requireNonNull(segment);
        Alone<T> alone = this.alone;
        if (alone != null) {
            // The loop below on its one shape, whose segment is the query's: the same steps on the same numbers. It
            // is written here rather than in a method of its own so that it runs in the code every pick runs, which
            // the JIT compiles fully as soon as picks of any set are frequent; the crossing and face are shared too.
            Point3 start = segment.start(), end = segment.end();
            double minX = alone.minX, minY = alone.minY, minZ = alone.minZ;
            double maxX = alone.maxX, maxY = alone.maxY, maxZ = alone.maxZ;
            double fraction = crossing(minX, minY, minZ, maxX, maxY, maxZ, start, end);
            if (Double.isNaN(fraction)) return miss();
            BoxFace face = face(minX, minY, minZ, maxX, maxY, maxZ, start, end, fraction);
            return new PickResult.Hit<>(new ShapeHit<>(0, alone.value, fraction, segment.pointAt(fraction),
                Affine3.identity().normal(face), face));
        }
        IndexedShape<T>[] shapes = this.shapes;
        double bestFraction = Double.POSITIVE_INFINITY;
        int bestIndex = -1;
        Segment3 bestRay = segment;
        for (int index = 0; index < shapes.length; index++) {
            IndexedShape<T> shape = shapes[index];
            Affine3 map = shape.localToQuery();
            Segment3 ray = map == Affine3.identity() ? segment : map.toLocal(segment);
            Point3 min = shape.bounds().minimum(), max = shape.bounds().maximum();
            // A miss is NaN, which is never less.
            double fraction = crossing(min.x(), min.y(), min.z(), max.x(), max.y(), max.z(), ray.start(), ray.end());
            if (fraction < bestFraction) {
                bestFraction = fraction;
                bestIndex = index;
                bestRay = ray;
            }
        }
        if (bestIndex < 0) return miss();
        IndexedShape<T> shape = shapes[bestIndex];
        Point3 min = shape.bounds().minimum(), max = shape.bounds().maximum();
        BoxFace face = face(min.x(), min.y(), min.z(), max.x(), max.y(), max.z(), bestRay.start(), bestRay.end(),
            bestFraction);
        return new PickResult.Hit<>(new ShapeHit<>(bestIndex, shape.value(), bestFraction,
            segment.pointAt(bestFraction), shape.localToQuery().normal(face), face));
    }

    @SuppressWarnings("unchecked")
    private static <T> PickResult<T> miss() { return (PickResult<T>) MISS; }

    /**
     * The fraction at which the local segment first crosses the box's surface, or NaN for none: a start on the
     * surface crosses at zero, a start strictly inside at its exit. The comparisons and divisions, and so the
     * refusals, are those of the slab test in axis order.
     */
    private static double crossing(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
            Point3 origin, Point3 end) {
        double ox = origin.x(), oy = origin.y(), oz = origin.z();
        if (ox >= minX && ox <= maxX && oy >= minY && oy <= maxY && oz >= minZ && oz <= maxZ
                && (ox == minX || ox == maxX || oy == minY || oy == maxY || oz == minZ || oz == maxZ)) {
            return 0;
        }
        double near = Double.NEGATIVE_INFINITY, far = Double.POSITIVE_INFINITY;
        double dx = end.x() - ox;
        if (dx == 0) {
            if (ox < minX || ox > maxX) return Double.NaN;
        } else {
            double lower = fraction(minX, ox, dx), upper = fraction(maxX, ox, dx);
            double enter = dx > 0 ? lower : upper, exit = dx > 0 ? upper : lower;
            if (enter > near) near = enter;
            if (exit < far) far = exit;
            if (near > far) return Double.NaN;
        }
        double dy = end.y() - oy;
        if (dy == 0) {
            if (oy < minY || oy > maxY) return Double.NaN;
        } else {
            double lower = fraction(minY, oy, dy), upper = fraction(maxY, oy, dy);
            double enter = dy > 0 ? lower : upper, exit = dy > 0 ? upper : lower;
            if (enter > near) near = enter;
            if (exit < far) far = exit;
            if (near > far) return Double.NaN;
        }
        double dz = end.z() - oz;
        if (dz == 0) {
            if (oz < minZ || oz > maxZ) return Double.NaN;
        } else {
            double lower = fraction(minZ, oz, dz), upper = fraction(maxZ, oz, dz);
            double enter = dz > 0 ? lower : upper, exit = dz > 0 ? upper : lower;
            if (enter > near) near = enter;
            if (exit < far) far = exit;
            if (near > far) return Double.NaN;
        }
        boolean inside = ox > minX && ox < maxX && oy > minY && oy < maxY && oz > minZ && oz < maxZ;
        double fraction = inside ? far : near;
        return fraction >= 0 && fraction <= 1 ? fraction : Double.NaN;
    }

    /**
     * The face of the crossing at {@code fraction}, found once for the nearest shape. A contact can lie on several
     * faces at once, at an edge, a corner or along a face; the first of them in {@link BoxFace} order is chosen.
     * The face that set the fraction is among them, so the search stops at it or earlier.
     */
    private static BoxFace face(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
            Point3 origin, Point3 end, double fraction) {
        // The axes in order, unrolled, so that no coordinate is read through a switch.
        double x = origin.x(), dx = end.x() - x;
        if (on(minX, x, dx, fraction)) return BoxFace.MIN_X;
        if (on(maxX, x, dx, fraction)) return BoxFace.MAX_X;
        double y = origin.y(), dy = end.y() - y;
        if (on(minY, y, dy, fraction)) return BoxFace.MIN_Y;
        if (on(maxY, y, dy, fraction)) return BoxFace.MAX_Y;
        double z = origin.z(), dz = end.z() - z;
        if (on(minZ, z, dz, fraction)) return BoxFace.MIN_Z;
        if (on(maxZ, z, dz, fraction)) return BoxFace.MAX_Z;
        throw new AssertionError("A crossing lies on a face");
    }

    /**
     * Whether the contact at {@code fraction} lies on the plane at {@code plane}. A segment parallel to the plane
     * lies on it when it starts on it. A contact at zero is a start on the surface, on the planes the start lies on.
     */
    private static boolean on(double plane, double position, double direction, double fraction) {
        if (direction == 0 || fraction == 0) return position == plane;
        return fraction(plane, position, direction) == fraction;
    }

    private static double fraction(double bound, double origin, double direction) {
        double distance = Segment3.difference(bound, origin);
        double result = distance / direction;
        if (distance != 0 && result == 0) throw new IllegalArgumentException("Nonzero intersection fraction underflows");
        return result;
    }
}
