package dev.orthlib.api.geometry;

import java.util.Objects;

/**
 * An inclusive finite segment with parameter in [0, 1]. Equal endpoints and
 * overflowing represented endpoint differences are rejected, not treated as rays.
 */
public record Segment3(Point3 start, Point3 end) {
    public Segment3 {
        Objects.requireNonNull(start);
        Objects.requireNonNull(end);
        double dx = difference(end.x(), start.x());
        double dy = difference(end.y(), start.y());
        double dz = difference(end.z(), start.z());
        if (dx == 0 && dy == 0 && dz == 0) throw new IllegalArgumentException("Segment must have nonzero length");
    }

    /**
     * Constructs a bounded ray using Euclidean reach; direction magnitude is immaterial.
     * Rejects a nonzero direction component that underflows to zero when scaled by the
     * largest component, rather than silently constructing a different direction.
     */
    public static Segment3 ray(Point3 start, Point3 direction, double reach) {
        Objects.requireNonNull(start);
        Objects.requireNonNull(direction);
        if (!Double.isFinite(reach) || reach <= 0) throw new IllegalArgumentException("Reach must be finite and positive");
        double scale = Math.max(Math.abs(direction.x()), Math.max(Math.abs(direction.y()), Math.abs(direction.z())));
        if (scale == 0) throw new IllegalArgumentException("Ray direction must be nonzero");
        double x = direction.x() / scale, y = direction.y() / scale, z = direction.z() / scale;
        if ((direction.x() != 0 && x == 0) || (direction.y() != 0 && y == 0)
                || (direction.z() != 0 && z == 0)) {
            throw new IllegalArgumentException("Nonzero ray direction component underflows during normalization");
        }
        double length = Math.hypot(Math.hypot(x, y), z);
        return new Segment3(start, new Point3(Math.fma(x / length, reach, start.x()),
            Math.fma(y / length, reach, start.y()), Math.fma(z / length, reach, start.z())));
    }

    public Point3 pointAt(double fraction) {
        if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1) {
            throw new IllegalArgumentException("Fraction must be in [0, 1]");
        }
        if (fraction == 0) return start;
        if (fraction == 1) return end;
        // The differences direction(axis) gives, read without its switch.
        return new Point3(Math.fma(fraction, end.x() - start.x(), start.x()),
            Math.fma(fraction, end.y() - start.y(), start.y()), Math.fma(fraction, end.z() - start.z(), start.z()));
    }

    double direction(int axis) { return end.coordinate(axis) - start.coordinate(axis); }

    static double difference(double left, double right) {
        double result = left - right;
        if (!Double.isFinite(result)) throw new IllegalArgumentException("Coordinate difference overflows");
        return result;
    }
}
