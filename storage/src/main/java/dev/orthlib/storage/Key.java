package dev.orthlib.storage;

/**
 * The integer coordinates of an entry. A 2-axis store uses {@code x} and {@code z}, with {@code y} 0. A key belongs
 * to the region {@code key >> regionShift} on each axis (docs/region-storage-format.md, section 1).
 */
public record Key(int x, int y, int z) {
    public static Key of(int x, int y, int z) {
        return new Key(x, y, z);
    }

    /** A key of a 2-axis store. */
    public static Key of(int x, int z) {
        return new Key(x, 0, z);
    }
}
