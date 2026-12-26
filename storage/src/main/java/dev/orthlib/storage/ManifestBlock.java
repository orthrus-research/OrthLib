package dev.orthlib.storage;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The group manifest slot (docs/region-storage-format.md, section 6.1). Immutable.
 *
 * @param decidedEpoch W: every round below it is decided (section 6.4.1); 0 in a 1.0 manifest
 * @param minor the minor version it was written with (0 by a 1.0 writer); kept so that a rewrite is byte for byte
 * @param ranges the aborted epoch ranges, sorted and disjoint (section 6.4.1)
 * @param sessions the writer sessions whose roots can be checked, by first epoch, ascending (section 6.4.1)
 */
record ManifestBlock(long sequence, UUID group, long incompat, long roCompat, long compat, long epochReservation,
        long decidedEpoch, String ownerFormat, List<StoreSpec> stores, List<DictEntry> dictionaries, int minor,
        List<Range> ranges, List<Session> sessions) {
    static final int FIXED = 160;
    static final int STORE_BYTES = 32;
    static final int RANGE_BYTES = 16;
    static final int SESSION_BYTES = 16;
    static final int MAX_OWNER = 63;

    /**
     * A writer session: every root it wrote carries its tag, and has an epoch at or above {@code from} and below the
     * next session's {@code from} (section 6.4.1).
     */
    record Session(long from, long tag) {
        Session {
            if (tag == 0) {
                throw new IllegalArgumentException("a session tag is never 0");
            }
        }

        @Override
        public String toString() {
            return Long.toUnsignedString(from) + ":" + Long.toHexString(tag);
        }
    }

    /** An aborted range of epochs, [start, end): data roots whose epoch lies in it are void (section 6.4). */
    record Range(long start, long end) {
        Range {
            if (Long.compareUnsigned(start, end) >= 0) {
                throw new IllegalArgumentException("empty epoch range [" + start + ", " + end + ")");
            }
        }

        boolean contains(long epoch) {
            return Long.compareUnsigned(epoch, start) >= 0 && Long.compareUnsigned(epoch, end) < 0;
        }

        @Override
        public String toString() {
            return "[" + Long.toUnsignedString(start) + ", " + Long.toUnsignedString(end) + ")";
        }
    }

    ManifestBlock {
        stores = List.copyOf(stores);
        dictionaries = List.copyOf(dictionaries);
        ranges = List.copyOf(ranges);
        sessions = List.copyOf(sessions);
        if (stores.size() > Format.MAX_STORES || dictionaries.size() > Format.MAX_DICTIONARIES
                || ranges.size() > Format.MAX_RANGES || sessions.size() > Format.MAX_SESSIONS) {
            throw new IllegalArgumentException("too many stores, dictionaries, ranges or sessions for a manifest");
        }
        for (int i = 1; i < sessions.size(); i++) {
            if (Long.compareUnsigned(sessions.get(i - 1).from(), sessions.get(i).from()) > 0) {
                throw new IllegalArgumentException("sessions out of order: " + sessions);
            }
        }
        for (int i = 1; i < ranges.size(); i++) {
            if (Long.compareUnsigned(ranges.get(i - 1).end(), ranges.get(i).start()) > 0) {
                throw new IllegalArgumentException("aborted ranges overlap or are out of order: " + ranges);
            }
        }
        if (ownerFormat.getBytes(StandardCharsets.UTF_8).length > MAX_OWNER) {
            throw new IllegalArgumentException("the owner format name is longer than 63 bytes");
        }
    }

    /** A manifest as a 1.0 writer makes it: minor 0, no ranges. For tests of the 1.0 layout. */
    ManifestBlock(long sequence, UUID group, long incompat, long roCompat, long compat, long epochReservation,
            long decidedEpoch, String ownerFormat, List<StoreSpec> stores, List<DictEntry> dictionaries) {
        this(sequence, group, incompat, roCompat, compat, epochReservation, decidedEpoch, ownerFormat, stores,
                dictionaries, 0, List.of(), List.of());
    }

    /** A manifest with no sessions listed: none of its roots can be checked by tag. */
    ManifestBlock(long sequence, UUID group, long incompat, long roCompat, long compat, long epochReservation,
            long decidedEpoch, String ownerFormat, List<StoreSpec> stores, List<DictEntry> dictionaries, int minor,
            List<Range> ranges) {
        this(sequence, group, incompat, roCompat, compat, epochReservation, decidedEpoch, ownerFormat, stores,
                dictionaries, minor, ranges, List.of());
    }

    int length() {
        return FIXED + STORE_BYTES * stores.size() + Format.DICT_ENTRY_BYTES * dictionaries.size()
                + RANGE_BYTES * ranges.size() + SESSION_BYTES * sessions.size();
    }

    int slot() {
        return (int) (sequence & 1);
    }

    boolean atomic() {
        return (incompat & Format.GROUP_ATOMIC) != 0;
    }

    /** Whether a data root of this epoch is void (section 6.4.1). */
    boolean aborted(long epoch) {
        for (Range r : ranges) {
            if (r.contains(epoch)) {
                return true;
            }
        }
        return false;
    }

    ManifestBlock withSequence(long s) {
        return new ManifestBlock(s, group, incompat, roCompat, compat, epochReservation, decidedEpoch, ownerFormat,
                stores, dictionaries, minor, ranges, sessions);
    }

    /** The manifest's bytes, padded with zeros to whole 512-byte sectors. */
    byte[] encode() {
        int l = length();
        byte[] b = new byte[(l + Format.SECTOR - 1) / Format.SECTOR * Format.SECTOR];
        Le.i32(b, 0, Format.MANIFEST_MAGIC);
        Le.u16(b, 4, Format.MAJOR);
        Le.u16(b, 6, minor);
        Le.i32(b, 8, l);
        Le.i64(b, 16, sequence);
        Le.i64(b, 24, group.getMostSignificantBits());
        Le.i64(b, 32, group.getLeastSignificantBits());
        Le.i64(b, 40, incompat);
        Le.i64(b, 48, roCompat);
        Le.i64(b, 56, compat);
        Le.i64(b, 64, epochReservation);
        Le.i64(b, 72, decidedEpoch);
        byte[] owner = ownerFormat.getBytes(StandardCharsets.UTF_8);
        Le.u8(b, 80, owner.length);
        System.arraycopy(owner, 0, b, 81, owner.length);
        Le.u8(b, 144, stores.size());
        Le.u8(b, 145, dictionaries.size());
        Le.u16(b, 146, ranges.size());
        Le.u16(b, 148, sessions.size());
        int at = FIXED;
        for (StoreSpec s : stores) {
            s.writeDescriptor(b, at);
            at += STORE_BYTES;
        }
        for (DictEntry d : dictionaries) {
            d.write(b, at);
            at += Format.DICT_ENTRY_BYTES;
        }
        for (Range r : ranges) {
            Le.i64(b, at, r.start());
            Le.i64(b, at + 8, r.end());
            at += RANGE_BYTES;
        }
        for (Session x : sessions) {
            Le.i64(b, at, x.from());
            Le.i64(b, at + 8, x.tag());
            at += SESSION_BYTES;
        }
        Le.i32(b, 12, Crc.withFieldZero(b, 0, l, 12));
        return b;
    }

    /** Decodes and checks a manifest slot held in {@code b[0, available)}. */
    static ManifestBlock decode(byte[] b, int available) throws FormatException {
        if (available < FIXED || b.length < available) {
            throw new FormatException("short manifest");
        }
        if (Le.i32(b, 0) != Format.MANIFEST_MAGIC) {
            throw new FormatException("bad manifest magic");
        }
        if (Le.u16(b, 4) != Format.MAJOR) {
            throw new FormatException("unknown format major version " + Le.u16(b, 4));
        }
        int l = Le.i32(b, 8);
        if (l < FIXED || l > Format.SLOT_BYTES || l > available) {
            throw new FormatException("bad manifest length " + l);
        }
        if (Le.i32(b, 12) != Crc.withFieldZero(b, 0, l, 12)) {
            throw new FormatException("bad manifest checksum");
        }
        int s = Le.u8(b, 144);
        int d = Le.u8(b, 145);
        int a = Le.u16(b, 146);
        int ns = Le.u16(b, 148);
        if (s > Format.MAX_STORES || d > Format.MAX_DICTIONARIES || a > Format.MAX_RANGES
                || ns > Format.MAX_SESSIONS) {
            throw new FormatException("too many stores, dictionaries, ranges or sessions in the manifest");
        }
        if (l != FIXED + STORE_BYTES * s + Format.DICT_ENTRY_BYTES * d + RANGE_BYTES * a + SESSION_BYTES * ns) {
            throw new FormatException("manifest length does not match its tables");
        }
        int n = Le.u8(b, 80);
        if (n > MAX_OWNER) {
            throw new FormatException("owner format name too long");
        }
        String owner;
        try {
            owner = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b, 81, n)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new FormatException("owner format name is not UTF-8");
        }
        List<StoreSpec> stores = new ArrayList<>(s);
        int at = FIXED;
        for (int i = 0; i < s; i++, at += STORE_BYTES) {
            StoreSpec spec = StoreSpec.readDescriptor(b, at);
            for (StoreSpec o : stores) {
                if (o.name().equals(spec.name())) {
                    throw new FormatException("store " + spec.name() + " is listed twice");
                }
            }
            stores.add(spec);
        }
        List<DictEntry> dicts = new ArrayList<>(d);
        for (int i = 0; i < d; i++, at += Format.DICT_ENTRY_BYTES) {
            DictEntry e = DictEntry.read(b, at);
            if (e.slot() != 0 || e.kind() != Dictionary.KIND_ZSTD) {
                throw new FormatException("bad manifest dictionary entry " + i);
            }
            dicts.add(e);
        }
        List<Range> ranges = new ArrayList<>(a);
        for (int i = 0; i < a; i++, at += RANGE_BYTES) {
            long start = Le.i64(b, at);
            long end = Le.i64(b, at + 8);
            if (Long.compareUnsigned(start, end) >= 0
                    || !ranges.isEmpty() && Long.compareUnsigned(ranges.getLast().end(), start) > 0) {
                throw new FormatException("bad aborted range " + i);
            }
            ranges.add(new Range(start, end));
        }
        List<Session> sessions = new ArrayList<>(ns);
        for (int i = 0; i < ns; i++, at += SESSION_BYTES) {
            long from = Le.i64(b, at);
            long tag = Le.i64(b, at + 8);
            if (tag == 0 || !sessions.isEmpty() && Long.compareUnsigned(sessions.getLast().from(), from) > 0) {
                throw new FormatException("bad session " + i);
            }
            sessions.add(new Session(from, tag));
        }
        return new ManifestBlock(Le.i64(b, 16), new UUID(Le.i64(b, 24), Le.i64(b, 32)), Le.i64(b, 40), Le.i64(b, 48),
                Le.i64(b, 56), Le.i64(b, 64), Le.i64(b, 72), owner, stores, dicts, Le.u16(b, 6), ranges, sessions);
    }
}
