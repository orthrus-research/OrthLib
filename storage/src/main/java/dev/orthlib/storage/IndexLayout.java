package dev.orthlib.storage;

/**
 * The index layouts of docs/region-storage-format.md, section 4.4: how a key's slot index maps to an index page and an
 * entry in it.
 */
enum IndexLayout {
    /** Cubes: 3 axes, region shift 4, 64 pages of 4 × 4 × 4 bricks. */
    BRICKS(1, 3, 4, 64),
    /** Columns: 2 axes, region shift 5, 16 pages of 8 × 8 tiles. */
    TILES(2, 2, 5, 16);

    static final int ENTRIES = 64;

    final int id;
    final int axes;
    final int shift;
    final int pages;

    IndexLayout(int id, int axes, int shift, int pages) {
        this.id = id;
        this.axes = axes;
        this.shift = shift;
        this.pages = pages;
    }

    static IndexLayout byId(int id) throws FormatException {
        for (IndexLayout l : values()) {
            if (l.id == id) {
                return l;
            }
        }
        throw new FormatException("unknown index layout " + id);
    }

    int slots() {
        return pages * ENTRIES;
    }

    /** The slot index of in-region coordinates (each already masked to the region). */
    int slot(int x, int y, int z) {
        return axes == 3 ? x << 2 * shift | y << shift | z : x << shift | z;
    }

    int page(int slot) {
        int m = (1 << shift) - 1;
        if (axes == 3) {
            int x = slot >>> 2 * shift & m;
            int y = slot >>> shift & m;
            int z = slot & m;
            return (x >> 2) << 4 | (y >> 2) << 2 | z >> 2;
        }
        int x = slot >>> shift & m;
        int z = slot & m;
        return (x >> 3) << 2 | z >> 3;
    }

    int entry(int slot) {
        int m = (1 << shift) - 1;
        if (axes == 3) {
            int x = slot >>> 2 * shift & m;
            int y = slot >>> shift & m;
            int z = slot & m;
            return (x & 3) << 4 | (y & 3) << 2 | z & 3;
        }
        int x = slot >>> shift & m;
        int z = slot & m;
        return (x & 7) << 3 | z & 7;
    }

    /** The slot index that a page and entry stand for: the inverse of {@link #page} and {@link #entry}. */
    int slotOf(int page, int entry) {
        if (axes == 3) {
            int x = (page >> 4 & 3) << 2 | entry >> 4 & 3;
            int y = (page >> 2 & 3) << 2 | entry >> 2 & 3;
            int z = (page & 3) << 2 | entry & 3;
            return slot(x, y, z);
        }
        int x = (page >> 2 & 3) << 3 | entry >> 3 & 7;
        int z = (page & 3) << 3 | entry & 7;
        return slot(x, 0, z);
    }
}
