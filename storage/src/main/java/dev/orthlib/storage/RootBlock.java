package dev.orthlib.storage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A root (docs/region-storage-format.md, section 4.2): a file's sequence and epoch, its fixed fields, a page table and a
 * dictionary table, and in format 1.1 the round's file count and digest (section 6.4). Immutable. A decoded root keeps
 * its bytes, so that recovery writes it again byte for byte (section 5.2, step 7).
 */
final class RootBlock {
    static final int FIXED = 128;
    static final int LENGTH = 8;
    static final int CRC = 12;

    final long sequence;
    final long epoch;
    final long incompat;
    final long roCompat;
    final long compat;
    final UUID group;
    final int kindTag;
    final int axes;
    final int shift;
    final int layout;
    final int unitLog2;
    final int rx;
    final int ry;
    final int rz;
    final int maxRecordBytes;
    final int maxRawBytes;
    final int dataEnd;
    final int live;
    /** The minor version the root was written with: 0 by a 1.0 writer, 1 by this one. */
    final int minor;
    /** The round's file count N (u32 on disk); 0 in a creation root and in a 1.0 root (section 6.4.1). */
    final int roundFiles;
    /** The round digest (section 6.4.2); 0 when {@link #roundFiles} is 0. */
    final int roundDigest;
    /** The tag of the writer session that wrote the root (section 6.4.1); 0 in a 1.0 root. */
    final long session;
    /** The bytes this root was decoded from, padded to whole sectors; null for a root built here. */
    private final byte @Nullable [] raw;
    private final int[] pageOffset;
    private final int[] pageCrc;
    private final int[] pageSequence;
    final List<DictEntry> dictionaries;

    /** A root as a 1.0 writer makes it: minor 0, no round count. For tests of the 1.0 layout. */
    RootBlock(long sequence, long epoch, long incompat, long roCompat, long compat, UUID group, int kindTag, int axes,
            int shift, int layout, int unitLog2, int rx, int ry, int rz, int maxRecordBytes, int maxRawBytes,
            int dataEnd, int live, int[] pageOffset, int[] pageCrc, int[] pageSequence, List<DictEntry> dictionaries) {
        this(sequence, epoch, incompat, roCompat, compat, group, kindTag, axes, shift, layout, unitLog2, rx, ry, rz,
                maxRecordBytes, maxRawBytes, dataEnd, live, pageOffset, pageCrc, pageSequence, dictionaries, 0, 0, 0,
                0, null);
    }

    RootBlock(long sequence, long epoch, long incompat, long roCompat, long compat, UUID group, int kindTag, int axes,
            int shift, int layout, int unitLog2, int rx, int ry, int rz, int maxRecordBytes, int maxRawBytes,
            int dataEnd, int live, int[] pageOffset, int[] pageCrc, int[] pageSequence, List<DictEntry> dictionaries,
            int minor, int roundFiles, int roundDigest, long session, byte @Nullable [] raw) {
        if (roundFiles < 0) {
            throw new IllegalArgumentException("round file count " + Integer.toUnsignedString(roundFiles));
        }
        this.minor = minor;
        this.roundFiles = roundFiles;
        this.roundDigest = roundFiles == 0 ? 0 : roundDigest;
        this.session = session;
        this.raw = raw;
        this.sequence = sequence;
        this.epoch = epoch;
        this.incompat = incompat;
        this.roCompat = roCompat;
        this.compat = compat;
        this.group = group;
        this.kindTag = kindTag;
        this.axes = axes;
        this.shift = shift;
        this.layout = layout;
        this.unitLog2 = unitLog2;
        this.rx = rx;
        this.ry = ry;
        this.rz = rz;
        this.maxRecordBytes = maxRecordBytes;
        this.maxRawBytes = maxRawBytes;
        this.dataEnd = dataEnd;
        this.live = live;
        this.pageOffset = pageOffset.clone();
        this.pageCrc = pageCrc.clone();
        this.pageSequence = pageSequence.clone();
        this.dictionaries = List.copyOf(dictionaries);
    }

    /** The empty root of a new file: sequence 1, no pages (section 9.1). */
    static RootBlock initial(UUID group, StoreSpec spec, int rx, int ry, int rz, long epoch, long session) {
        int p = spec.layout().pages;
        return new RootBlock(1, epoch, 0, 0, 0, group, spec.kindTagValue(), spec.axes(), spec.regionShift(),
                spec.layoutId(), Format.UNIT_LOG2, rx, ry, rz, spec.maxRecordBytes(), spec.maxRawBytes(),
                Format.DATA_START_UNIT, 0, new int[p], new int[p], new int[p], List.of(), Format.MINOR, 0, 0,
                session, null);
    }

    /** Whether a 1.1 round wrote this root as one of its files (N ≠ 0): a data root (section 6.4.1). */
    boolean dataRoot() {
        return roundFiles != 0;
    }

    /**
     * The bytes to write this root again in place: the bytes it was read from when it was decoded, so that a rewrite
     * changes nothing on disk (section 5.2, step 7), or else its encoding.
     */
    byte[] bytes() {
        return raw != null ? raw.clone() : encode();
    }

    int pageCount() {
        return pageOffset.length;
    }

    int pageOffset(int page) {
        return pageOffset[page];
    }

    int pageCrc(int page) {
        return pageCrc[page];
    }

    int pageSequence(int page) {
        return pageSequence[page];
    }

    int length() {
        return FIXED + 12 * pageOffset.length + Format.DICT_ENTRY_BYTES * dictionaries.size();
    }

    /** The slot this root is written into: {@code sequence & 1}. */
    int slot() {
        return (int) (sequence & 1);
    }

    /** The root's bytes, padded with zeros to a whole number of 512-byte sectors. */
    byte[] encode() {
        int l = length();
        byte[] b = new byte[(l + Format.SECTOR - 1) / Format.SECTOR * Format.SECTOR];
        Le.i32(b, 0, Format.ROOT_MAGIC);
        Le.u16(b, 4, Format.MAJOR);
        Le.u16(b, 6, minor);
        Le.i32(b, LENGTH, l);
        Le.i64(b, 16, sequence);
        Le.i64(b, 24, epoch);
        Le.i64(b, 32, incompat);
        Le.i64(b, 40, roCompat);
        Le.i64(b, 48, compat);
        Le.i64(b, 56, group.getMostSignificantBits());
        Le.i64(b, 64, group.getLeastSignificantBits());
        Le.i32(b, 72, kindTag);
        Le.u8(b, 76, axes);
        Le.u8(b, 77, shift);
        Le.u8(b, 78, layout);
        Le.u8(b, 79, unitLog2);
        Le.i32(b, 80, rx);
        Le.i32(b, 84, ry);
        Le.i32(b, 88, rz);
        Le.i32(b, 92, maxRecordBytes);
        Le.i32(b, 96, maxRawBytes);
        Le.i32(b, 100, dataEnd);
        Le.i32(b, 104, live);
        Le.u16(b, 108, pageOffset.length);
        Le.u8(b, 110, dictionaries.size());
        Le.i32(b, 112, roundFiles);
        Le.i32(b, 116, roundDigest);
        Le.i64(b, 120, session);
        int at = FIXED;
        for (int i = 0; i < pageOffset.length; i++, at += 12) {
            Le.i32(b, at, pageOffset[i]);
            Le.i32(b, at + 4, pageCrc[i]);
            Le.i32(b, at + 8, pageSequence[i]);
        }
        for (DictEntry d : dictionaries) {
            d.write(b, at);
            at += Format.DICT_ENTRY_BYTES;
        }
        Le.i32(b, CRC, Crc.withFieldZero(b, 0, l, CRC));
        return b;
    }

    /**
     * Section 6.4.8: the first sector that compaction writes over a void root of epoch {@code epoch}: the magic, a CRC32C
     * over the first 16 bytes and the epoch, then zeros. It is not a root. A scan that finds one in an aborted range
     * knows that the root under it may still be on disk.
     */
    static byte[] voidMark(long epoch) {
        byte[] b = new byte[Format.SECTOR];
        Le.i32(b, 0, Format.VOID_MAGIC);
        Le.i64(b, 8, epoch);
        Le.i32(b, 4, Crc.withFieldZero(b, 0, 16, 4));
        return b;
    }

    /** The epoch of the void mark at the start of {@code slot}, or 0 if it holds none. */
    static long voidMarkEpoch(byte[] slot, int available) {
        if (available < 16 || slot.length < 16 || Le.i32(slot, 0) != Format.VOID_MAGIC
                || Le.i32(slot, 4) != Crc.withFieldZero(slot, 0, 16, 4)) {
            return 0;
        }
        return Le.i64(slot, 8);
    }

    /**
     * Decodes the root in {@code b[0, available)} and checks its own structure: magic, major version, length, CRC, page
     * count for its layout and its dictionary table. The caller checks its fields against the store (section 5.2).
     */
    static RootBlock decode(byte[] b, int available) throws FormatException {
        if (available < FIXED || b.length < available) {
            throw new FormatException("short root");
        }
        if (Le.i32(b, 0) != Format.ROOT_MAGIC) {
            throw new FormatException("bad root magic");
        }
        if (Le.u16(b, 4) != Format.MAJOR) {
            throw new FormatException("unknown format major version " + Le.u16(b, 4));
        }
        int l = Le.i32(b, LENGTH);
        if (l < FIXED || l > Format.SLOT_BYTES || l > available) {
            throw new FormatException("bad root length " + l);
        }
        if (Le.i32(b, CRC) != Crc.withFieldZero(b, 0, l, CRC)) {
            throw new FormatException("bad root checksum");
        }
        int layoutId = Le.u8(b, 78);
        IndexLayout layout = IndexLayout.byId(layoutId);
        int p = Le.u16(b, 108);
        int d = Le.u8(b, 110);
        if (p != layout.pages) {
            throw new FormatException("root page count " + p + " does not match layout " + layoutId);
        }
        if (d > Format.MAX_DICTIONARIES) {
            throw new FormatException("too many dictionaries in the root");
        }
        if (l != FIXED + 12 * p + Format.DICT_ENTRY_BYTES * d) {
            throw new FormatException("root length does not match its tables");
        }
        long sequence = Le.i64(b, 16);
        if (sequence < 1) {
            throw new FormatException("root sequence below 1");
        }
        int[] off = new int[p];
        int[] crc = new int[p];
        int[] seq = new int[p];
        int at = FIXED;
        for (int i = 0; i < p; i++, at += 12) {
            off[i] = Le.i32(b, at);
            crc[i] = Le.i32(b, at + 4);
            seq[i] = Le.i32(b, at + 8);
            if (off[i] != 0 && Integer.compareUnsigned(off[i], Format.DATA_START_UNIT) < 0) {
                throw new FormatException("page " + i + " starts inside the root slots");
            }
        }
        List<DictEntry> dicts = new ArrayList<>(d);
        boolean[] used = new boolean[256];
        for (int i = 0; i < d; i++, at += Format.DICT_ENTRY_BYTES) {
            DictEntry e = DictEntry.read(b, at);
            if (e.slot() == 0 || used[e.slot()]) {
                throw new FormatException("bad or repeated dictionary slot " + e.slot());
            }
            if (e.kind() != Dictionary.KIND_ZSTD) {
                throw new FormatException("unknown dictionary kind " + e.kind());
            }
            used[e.slot()] = true;
            dicts.add(e);
        }
        UUID group = new UUID(Le.i64(b, 56), Le.i64(b, 64));
        int n = Le.i32(b, 112);
        if (n < 0) {
            throw new FormatException("root round file count " + Integer.toUnsignedString(n) + " is too large");
        }
        int digest = Le.i32(b, 116);
        long session = Le.i64(b, 120);
        byte[] raw = Arrays.copyOf(b, Math.min(b.length, (l + Format.SECTOR - 1) / Format.SECTOR * Format.SECTOR));
        return new RootBlock(sequence, Le.i64(b, 24), Le.i64(b, 32), Le.i64(b, 40), Le.i64(b, 48), group,
                Le.i32(b, 72), Le.u8(b, 76), Le.u8(b, 77), layoutId, Le.u8(b, 79), Le.i32(b, 80), Le.i32(b, 84),
                Le.i32(b, 88), Le.i32(b, 92), Le.i32(b, 96), Le.i32(b, 100), Le.i32(b, 104), off, crc, seq, dicts,
                Le.u16(b, 6), n, digest, session, raw);
    }

    /** A builder for the next root, from this one. */
    Next next(long epoch) {
        return new Next(this, epoch);
    }

    static final class Next {
        private final RootBlock base;
        private final long epoch;
        private final int[] off;
        private final int[] crc;
        private final int[] seq;

        Next(RootBlock base, long epoch) {
            this.base = base;
            this.epoch = epoch;
            off = base.pageOffset.clone();
            crc = base.pageCrc.clone();
            seq = base.pageSequence.clone();
        }

        void page(int number, int unitOffset, int pageCrc, int sequence) {
            off[number] = unitOffset;
            crc[number] = pageCrc;
            seq[number] = sequence;
        }

        /**
         * The next root, written by a round of {@code roundFiles} files with digest {@code roundDigest} in the writer
         * session tagged {@code session}.
         */
        RootBlock build(long sequence, int dataEnd, int live, List<DictEntry> dictionaries, int roundFiles,
                int roundDigest, long session) {
            RootBlock b = base;
            return new RootBlock(sequence, epoch, b.incompat, b.roCompat, b.compat, b.group, b.kindTag, b.axes,
                    b.shift, b.layout, b.unitLog2, b.rx, b.ry, b.rz, b.maxRecordBytes, b.maxRawBytes, dataEnd, live,
                    off, crc, seq, dictionaries, Format.MINOR, roundFiles, roundDigest, session, null);
        }
    }
}
