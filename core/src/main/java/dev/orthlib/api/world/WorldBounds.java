package dev.orthlib.api.world;

import java.util.Objects;

/**
 * Immutable Cartesian domain combining vertical bounds with a finite horizontal rectangle.
 * Point minima are inclusive and maxima exclusive. A complete cell or nonempty box may touch
 * an upper face without extending beyond it. Containment says nothing about data residency,
 * collision, terrain generation, or permission to enter the domain.
 */
public record WorldBounds(VerticalBounds vertical, double minX, double minZ,
                          double maxX, double maxZ) {

    public WorldBounds {
        Objects.requireNonNull(vertical, "vertical");
        if (!Double.isFinite(minX) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxZ)
                || minX >= maxX || minZ >= maxZ) {
            throw new IllegalArgumentException("Horizontal bounds must be finite, nonempty and ordered");
        }
    }

    /** Non-finite coordinates are outside the domain. */
    public boolean containsPoint(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(z) && vertical.contains(y)
                && x >= minX && x < maxX && z >= minZ && z < maxZ;
    }

    /** Test the complete unit cell; upper-face arithmetic does not overflow integer coordinates. */
    public boolean containsCell(BlockPosition position) {
        Objects.requireNonNull(position, "position");
        return containsBox(position.x(), position.y(), position.z(),
                position.x() + 1.0, position.y() + 1.0, position.z() + 1.0);
    }

    /**
     * Test full containment of a strictly positive axis-aligned box. Non-finite, reversed or
     * zero-volume input returns false; values are never normalized or clamped.
     */
    public boolean containsBox(double minX, double minY, double minZ,
                               double maxX, double maxY, double maxZ) {
        return Double.isFinite(minX) && Double.isFinite(minY) && Double.isFinite(minZ)
                && Double.isFinite(maxX) && Double.isFinite(maxY) && Double.isFinite(maxZ)
                && minX < maxX && minY < maxY && minZ < maxZ
                && minX >= this.minX && maxX <= this.maxX
                && minY >= vertical.minY() && maxY <= vertical.maxYExclusive()
                && minZ >= this.minZ && maxZ <= this.maxZ;
    }
}
