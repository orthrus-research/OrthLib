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
        if (Math.abs(Math.hypot(Math.hypot(normal.x(), normal.y()), normal.z()) - 1) > 1e-12) {
            throw new IllegalArgumentException("Hit normal must have unit length");
        }
    }
}
