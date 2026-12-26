package dev.orthlib.storage;

/**
 * An index page (docs/region-storage-format.md, section 4.3): 64 entries, each a record's unit offset, its length and
 * the low 32 bits of the sequence that wrote it. Immutable; a commit makes a new version with {@link #with}.
 */
final class IndexPage {
    static final int SEQUENCE = 8;
    static final int EPOCH = 12;
    static final int LIVE = 16;
    static final int CRC = 28;
    static final int ENTRIES = 32;

    final int number;
    final int layout;
    /** Low 32 bits of the sequence and epoch that wrote this version. */
    final int sequence;
    final int epoch;
    private final int[] offset;
    private final int[] length;
    private final int[] recordSequence;
    final int live;

    private IndexPage(int number, int layout, int sequence, int epoch, int[] offset, int[] length,
            int[] recordSequence) {
        this.number = number;
        this.layout = layout;
        this.sequence = sequence;
        this.epoch = epoch;
        this.offset = offset;
        this.length = length;
        this.recordSequence = recordSequence;
        int n = 0;
        for (int o : offset) {
            if (o != 0) {
                n++;
            }
        }
        this.live = n;
    }

    static IndexPage empty(int number, int layout) {
        int e = IndexLayout.ENTRIES;
        return new IndexPage(number, layout, 0, 0, new int[e], new int[e], new int[e]);
    }

    int offset(int entry) {
        return offset[entry];
    }

    int length(int entry) {
        return length[entry];
    }

    int recordSequence(int entry) {
        return recordSequence[entry];
    }

    /** A mutable copy of this page's entries, for a commit to change. */
    Builder edit() {
        return new Builder(this);
    }

    static final class Builder {
        private final int number;
        private final int layout;
        private final int[] offset;
        private final int[] length;
        private final int[] recordSequence;

        private Builder(IndexPage base) {
            number = base.number;
            layout = base.layout;
            offset = base.offset.clone();
            length = base.length.clone();
            recordSequence = base.recordSequence.clone();
        }

        void set(int entry, int unitOffset, int recordLength, int sequence) {
            offset[entry] = unitOffset;
            length[entry] = recordLength;
            recordSequence[entry] = sequence;
        }

        void clear(int entry) {
            set(entry, 0, 0, 0);
        }

        int live() {
            int n = 0;
            for (int o : offset) {
                if (o != 0) {
                    n++;
                }
            }
            return n;
        }

        IndexPage build(int sequence, int epoch) {
            return new IndexPage(number, layout, sequence, epoch, offset.clone(), length.clone(),
                    recordSequence.clone());
        }
    }

    /** The page's 800 bytes, with its CRC. */
    byte[] encode() {
        byte[] b = new byte[Format.PAGE_BYTES];
        Le.i32(b, 0, Format.PAGE_MAGIC);
        Le.u16(b, 4, number);
        Le.u16(b, 6, layout);
        Le.i32(b, SEQUENCE, sequence);
        Le.i32(b, EPOCH, epoch);
        Le.i32(b, LIVE, live);
        for (int i = 0; i < IndexLayout.ENTRIES; i++) {
            int at = ENTRIES + 12 * i;
            Le.i32(b, at, offset[i]);
            Le.i32(b, at + 4, length[i]);
            Le.i32(b, at + 8, recordSequence[i]);
        }
        Le.i32(b, CRC, Crc.withFieldZero(b, 0, Format.PAGE_BYTES, CRC));
        return b;
    }

    /** The CRC an encoded page holds, without decoding it. */
    static int storedCrc(byte[] b, int at) {
        return Le.i32(b, at + CRC);
    }

    /**
     * Decodes the page at {@code b[at, at + 800)} and checks its magic, its CRC, its live count and each entry's shape.
     * The caller checks it against the root (number, layout, CRC in the table).
     */
    static IndexPage decode(byte[] b, int at) throws FormatException {
        if (at < 0 || b.length - at < Format.PAGE_BYTES) {
            throw new FormatException("short index page");
        }
        if (Le.i32(b, at) != Format.PAGE_MAGIC) {
            throw new FormatException("bad index page magic");
        }
        int crc = Le.i32(b, at + CRC);
        if (crc != Crc.withFieldZero(b, at, at + Format.PAGE_BYTES, at + CRC)) {
            throw new FormatException("bad index page checksum");
        }
        int e = IndexLayout.ENTRIES;
        int[] offset = new int[e];
        int[] length = new int[e];
        int[] seq = new int[e];
        for (int i = 0; i < e; i++) {
            int p = at + ENTRIES + 12 * i;
            offset[i] = Le.i32(b, p);
            length[i] = Le.i32(b, p + 4);
            seq[i] = Le.i32(b, p + 8);
            if (offset[i] == 0) {
                if (length[i] != 0 || seq[i] != 0) {
                    throw new FormatException("empty index entry " + i + " has a length or sequence");
                }
            } else if (Integer.compareUnsigned(offset[i], Format.DATA_START_UNIT) < 0
                    || length[i] < Format.RECORD_HEADER) {
                throw new FormatException("index entry " + i + " is out of shape");
            }
        }
        IndexPage page = new IndexPage(Le.u16(b, at + 4), Le.u16(b, at + 6), Le.i32(b, at + SEQUENCE),
                Le.i32(b, at + EPOCH), offset, length, seq);
        if (Le.i32(b, at + LIVE) != page.live) {
            throw new FormatException("index page live count does not match its entries");
        }
        if (page.live == 0) {
            throw new FormatException("an index page with no entries is named");
        }
        return page;
    }
}
