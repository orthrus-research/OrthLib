package dev.orthlib.storage;

import java.util.zip.CRC32C;

/** CRC32C over a structure, with its CRC field read as zero (docs/region-storage-format.md, section 3). */
final class Crc {
    private static final byte[] ZERO = new byte[4];

    private Crc() {
    }

    /** CRC32C of {@code b[from, to)}, with the four bytes at {@code field} read as zero. */
    static int withFieldZero(byte[] b, int from, int to, int field) {
        CRC32C crc = new CRC32C();
        crc.update(b, from, field - from);
        crc.update(ZERO, 0, 4);
        crc.update(b, field + 4, to - field - 4);
        return (int) crc.getValue();
    }
}
