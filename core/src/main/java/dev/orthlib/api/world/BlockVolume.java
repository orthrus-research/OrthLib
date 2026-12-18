package dev.orthlib.api.world;

import java.util.Objects;

/**
 * Half-open bounds over signed integer cells. Long endpoints can represent the cell at
 * {@link Integer#MAX_VALUE} without wrapping its exclusive upper bound.
 */
public record BlockVolume(long minX, long minY, long minZ, long maxX, long maxY, long maxZ) {
    private static final long LOWEST = Integer.MIN_VALUE;
    private static final long END = (long) Integer.MAX_VALUE + 1;

    public BlockVolume {
        requireAxis(minX, maxX);
        requireAxis(minY, maxY);
        requireAxis(minZ, maxZ);
    }

    public static BlockVolume cell(BlockPosition position) {
        Objects.requireNonNull(position);
        return new BlockVolume(position.x(), position.y(), position.z(),
            (long) position.x() + 1, (long) position.y() + 1, (long) position.z() + 1);
    }

    /** Exact cell count; throws before traversal or allocation when the product exceeds a long. */
    public long cells() {
        if (empty()) return 0;
        return Math.multiplyExact(Math.multiplyExact(maxX - minX, maxY - minY), maxZ - minZ);
    }

    public boolean empty() {
        return minX == maxX || minY == maxY || minZ == maxZ;
    }

    public boolean contains(BlockPosition position) {
        Objects.requireNonNull(position);
        return position.x() >= minX && position.x() < maxX
            && position.y() >= minY && position.y() < maxY
            && position.z() >= minZ && position.z() < maxZ;
    }

    /** Full bounds containment, including the declared bounds of an empty request. */
    public boolean contains(BlockVolume volume) {
        Objects.requireNonNull(volume);
        return volume.minX >= minX && volume.maxX <= maxX
            && volume.minY >= minY && volume.maxY <= maxY
            && volume.minZ >= minZ && volume.maxZ <= maxZ;
    }

    private static void requireAxis(long low, long high) {
        if (low < LOWEST || high > END || low > high) {
            throw new IllegalArgumentException("Bounds must be ordered endpoints in the integer cell domain");
        }
    }
}
