package dev.orthlib.api.mesh;

import dev.orthlib.api.geometry.Point3;

import java.util.Objects;

/**
 * A vertex in consumer-defined local model coordinates. Coordinates and UVs are
 * finite and bounded by 4096 in absolute value. UVs are local sprite coordinates;
 * they are not clamped to the unit interval or bound to a native atlas generation.
 */
public record MeshVertex(Point3 position, double u, double v) {
    public static final double MAX_ABSOLUTE_COMPONENT = 4096;

    public MeshVertex {
        Objects.requireNonNull(position);
        if (Math.abs(position.x()) > MAX_ABSOLUTE_COMPONENT
                || Math.abs(position.y()) > MAX_ABSOLUTE_COMPONENT
                || Math.abs(position.z()) > MAX_ABSOLUTE_COMPONENT) {
            throw new IllegalArgumentException("Local vertex coordinates exceed the mesh bound");
        }
        if (!Double.isFinite(u) || !Double.isFinite(v)
                || Math.abs(u) > MAX_ABSOLUTE_COMPONENT || Math.abs(v) > MAX_ABSOLUTE_COMPONENT) {
            throw new IllegalArgumentException("Local UV coordinates must be finite and bounded");
        }
    }
}
