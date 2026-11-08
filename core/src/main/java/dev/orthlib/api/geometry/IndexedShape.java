package dev.orthlib.api.geometry;

import java.util.Objects;

/**
 * A box and an opaque typed consumer value. Its index is its position in a
 * ShapeSet. Geometry/map are immutable; the consumer retains payload ownership.
 */
public record IndexedShape<T>(T value, Bounds3 bounds, Affine3 localToQuery) {
    public IndexedShape {
        Objects.requireNonNull(value);
        Objects.requireNonNull(bounds);
        Objects.requireNonNull(localToQuery);
    }

    public IndexedShape(T value, Bounds3 bounds) { this(value, bounds, Affine3.identity()); }
}
