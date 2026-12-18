package dev.orthlib.api.geometry;

import java.util.Objects;

/** A closed box with finite coordinates and strictly positive extent on each axis. */
public record Bounds3(Point3 minimum, Point3 maximum) {
    public Bounds3 {
        Objects.requireNonNull(minimum);
        Objects.requireNonNull(maximum);
        if (!(minimum.x() < maximum.x()) || !(minimum.y() < maximum.y()) || !(minimum.z() < maximum.z())) {
            throw new IllegalArgumentException("Box must have positive extent on every axis");
        }
    }

    public static Bounds3 of(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return new Bounds3(new Point3(minX, minY, minZ), new Point3(maxX, maxY, maxZ));
    }

    public boolean contains(Point3 point) {
        Objects.requireNonNull(point);
        return point.x() >= minimum.x() && point.x() <= maximum.x()
            && point.y() >= minimum.y() && point.y() <= maximum.y()
            && point.z() >= minimum.z() && point.z() <= maximum.z();
    }

    boolean strictlyContains(Point3 point) {
        return point.x() > minimum.x() && point.x() < maximum.x()
            && point.y() > minimum.y() && point.y() < maximum.y()
            && point.z() > minimum.z() && point.z() < maximum.z();
    }
}
