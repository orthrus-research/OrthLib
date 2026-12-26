package dev.orthlib.api.geometry;

import java.util.Objects;

/** An immutable surface result; localFace is geometric, while value retains consumer meaning. */
public record ShapeHit<T>(int shapeIndex, T value, double fraction, Point3 position, Point3 normal, BoxFace localFace) {
    public ShapeHit {
        if (shapeIndex < 0) throw new IllegalArgumentException("Negative shape index");
        if (!Double.isFinite(fraction) || fraction < 0 || fraction > 1) throw new IllegalArgumentException("Invalid hit fraction");
        if (fraction == 0) fraction = 0;
        Objects.requireNonNull(value);
        Objects.requireNonNull(position);
        Objects.requireNonNull(normal);
        Objects.requireNonNull(localFace);
        if (!axisUnit(normal) && Math.abs(Math.hypot(Math.hypot(normal.x(), normal.y()), normal.z()) - 1) > 1e-12) {
            throw new IllegalArgumentException("Hit normal must have unit length");
        }
    }

    /** One component 1 or -1 and the others zero: exactly unit, so the check needs no square root. */
    private static boolean axisUnit(Point3 normal) {
        double x = Math.abs(normal.x()), y = Math.abs(normal.y()), z = Math.abs(normal.z());
        return x == 1 ? y == 0 && z == 0 : x == 0 && (y == 1 ? z == 0 : y == 0 && z == 1);
    }
}
