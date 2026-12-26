package dev.orthlib.storage;

import java.util.Arrays;
import java.util.HexFormat;

/**
 * One entry of a dictionary table, in a root (slot 1 … 255) or in the manifest (slot 0): 44 bytes
 * (docs/region-storage-format.md, section 4.2).
 */
record DictEntry(int slot, int kind, int length, int id, byte[] sha256) {
    DictEntry {
        sha256 = sha256.clone();
    }

    static DictEntry of(int slot, Dictionary d) {
        return new DictEntry(slot, Dictionary.KIND_ZSTD, d.length(), d.id(), d.sha256Bytes());
    }

    void write(byte[] b, int at) {
        Le.u8(b, at, slot);
        Le.u8(b, at + 1, kind);
        Le.u16(b, at + 2, 0);
        Le.i32(b, at + 4, length);
        Le.i32(b, at + 8, id);
        System.arraycopy(sha256, 0, b, at + 12, 32);
    }

    static DictEntry read(byte[] b, int at) {
        return new DictEntry(Le.u8(b, at), Le.u8(b, at + 1), Le.i32(b, at + 4), Le.i32(b, at + 8),
                Arrays.copyOfRange(b, at + 12, at + 44));
    }

    boolean sameDictionary(DictEntry o) {
        return kind == o.kind && length == o.length && id == o.id && Arrays.equals(sha256, o.sha256);
    }

    String sha256Hex() {
        return HexFormat.of().formatHex(sha256);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof DictEntry e && slot == e.slot && sameDictionary(e);
    }

    @Override
    public int hashCode() {
        return slot * 31 + Arrays.hashCode(sha256);
    }
}
