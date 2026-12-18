package dev.orthlib.api.world;

/**
 * Immutable nonempty vertical interval with an inclusive minimum and exclusive maximum.
 * These bounds describe a caller-selected domain, not generation or void-damage policy.
 */
public record VerticalBounds(int minY, int maxYExclusive) {

    public VerticalBounds {
        if (minY >= maxYExclusive) {
            throw new IllegalArgumentException("Vertical bounds must be nonempty and ordered");
        }
    }

    /** The interval's span; it is not an allocation size or a resident-data guarantee. */
    public long height() {
        return (long) maxYExclusive - minY;
    }

    public boolean contains(int y) {
        return y >= minY && y < maxYExclusive;
    }

    /** Non-finite coordinates are outside the interval. */
    public boolean contains(double y) {
        return Double.isFinite(y) && y >= minY && y < maxYExclusive;
    }
}
