package dev.orthlib.api.ticks;

import dev.orthlib.api.world.BlockPosition;

/**
 * A 16 x 16 x 16 section by its three signed section coordinates: a vanilla chunk section or a cube.
 * Each axis covers every int block coordinate, so a section's blocks never overflow.
 */
public record SectionPosition(int x, int y, int z) {

    public static final int MIN = -(1 << 27);
    public static final int MAX = (1 << 27) - 1;

    public SectionPosition {
        if (x < MIN || x > MAX || y < MIN || y > MAX || z < MIN || z > MAX) {
            throw new IllegalArgumentException("Section coordinate outside the int block range");
        }
    }

    /** The section holding a block. */
    public static SectionPosition of(BlockPosition block) {
        return new SectionPosition(block.x() >> 4, block.y() >> 4, block.z() >> 4);
    }

    public boolean contains(BlockPosition block) {
        return block.x() >> 4 == x && block.y() >> 4 == y && block.z() >> 4 == z;
    }

    /** The block at local coordinates 0..15 on each axis. */
    public BlockPosition block(int localX, int localY, int localZ) {
        if ((localX | localY | localZ) >>> 4 != 0) throw new IllegalArgumentException("Local coordinate outside 0..15");
        return new BlockPosition((x << 4) + localX, (y << 4) + localY, (z << 4) + localZ);
    }
}
