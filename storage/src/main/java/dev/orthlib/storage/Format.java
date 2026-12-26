package dev.orthlib.storage;

/** Constants of format version 1 (docs/region-storage-format.md). */
final class Format {
    static final int MAJOR = 1;
    /** The minor version this library writes: 1.1, all-or-nothing rounds (section 6.4). */
    static final int MINOR = 1;
    static final int UNIT_LOG2 = 6;
    static final int UNIT = 1 << UNIT_LOG2;
    static final int SLOT_BYTES = 4096;
    /** The first unit of the data area: the two root slots take the first 8 KiB. */
    static final int DATA_START_UNIT = 2 * SLOT_BYTES / UNIT;
    static final int SECTOR = 512;

    static final int ROOT_MAGIC = Le.magic("OSRT");
    static final int PAGE_MAGIC = Le.magic("OSIX");
    static final int RECORD_MAGIC = Le.magic("OSRC");
    static final int MANIFEST_MAGIC = Le.magic("OSMF");
    /** A void mark: the first sector compaction writes over a void root (section 6.4.8). */
    static final int VOID_MAGIC = Le.magic("OSVD");

    static final int RECORD_HEADER = 32;
    static final int PAGE_BYTES = 800;
    static final int PAGE_UNITS = (PAGE_BYTES + UNIT - 1) / UNIT;
    static final int MAX_DICTIONARIES = 32;
    static final int DICT_ENTRY_BYTES = 44;
    static final int MAX_STORES = 8;

    /** The v1 limits (section 4.6). */
    static final int MAX_RECORD_BYTES = 16 << 20;
    static final int MAX_RAW_BYTES = 32 << 20;

    /** Incompat flag of the manifest: all-or-nothing rounds (section 6.4). Set by every 1.1 writer. */
    static final long GROUP_ATOMIC = 1L;
    /**
     * The most files a round of this library writes (section 6.4.2). N is a u32 in the root; the limit is this
     * implementation's, so that a round's bookkeeping stays small.
     */
    static final int MAX_ROUND_FILES = 65_535;
    /** The most aborted ranges a manifest lists (section 6.1). */
    static final int MAX_RANGES = 128;
    /** The most sessions a manifest lists (section 6.4.1): what is left of the slot beside full tables. */
    static final int MAX_SESSIONS = 14;

    private Format() {
    }

    static int units(long bytes) {
        return (int) ((bytes + UNIT - 1) >>> UNIT_LOG2);
    }
}
