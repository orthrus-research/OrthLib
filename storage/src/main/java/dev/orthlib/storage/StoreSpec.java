package dev.orthlib.storage;

import java.nio.charset.StandardCharsets;

/**
 * The format of one store (docs/region-storage-format.md, sections 4.4 and 6.1): its folder name, the caller's kind
 * tag, its key shape and its index layout. A group's manifest records it, and every root of the store repeats it.
 *
 * @param name the folder name: 1 to 16 characters of {@code [a-z0-9_-]}
 * @param kindTag four ASCII characters, opaque to the library
 * @param axes 3 or 2
 * @param regionShift log2 of the region edge in keys
 * @param layoutId the index layout id (1 for 3 axes, 2 for 2 axes)
 * @param maxRecordBytes the largest record, header included
 * @param maxRawBytes the largest decoded value
 */
public record StoreSpec(String name, String kindTag, int axes, int regionShift, int layoutId, int maxRecordBytes,
        int maxRawBytes) {
    public StoreSpec {
        if (name.isEmpty() || name.length() > 16 || !name.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("a store name is 1 to 16 characters of [a-z0-9_-]: " + name);
        }
        if (kindTag.length() != 4 || !StandardCharsets.US_ASCII.newEncoder().canEncode(kindTag)) {
            throw new IllegalArgumentException("a kind tag is four ASCII characters: " + kindTag);
        }
        IndexLayout layout;
        try {
            layout = IndexLayout.byId(layoutId);
        } catch (FormatException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        if (layout.axes != axes || layout.shift != regionShift) {
            throw new IllegalArgumentException("layout " + layoutId + " needs " + layout.axes + " axes and shift "
                    + layout.shift);
        }
        if (maxRecordBytes != Format.MAX_RECORD_BYTES || maxRawBytes != Format.MAX_RAW_BYTES) {
            throw new IllegalArgumentException("format 1 fixes the limits at 16 MiB stored and 32 MiB raw");
        }
    }

    /** A 3-axis store: regions of 16 × 16 × 16 keys, index layout 1. */
    public static StoreSpec threeAxis(String name, String kindTag) {
        return new StoreSpec(name, kindTag, 3, 4, 1, Format.MAX_RECORD_BYTES, Format.MAX_RAW_BYTES);
    }

    /** A 2-axis store: regions of 32 × 32 keys, index layout 2. */
    public static StoreSpec twoAxis(String name, String kindTag) {
        return new StoreSpec(name, kindTag, 2, 5, 2, Format.MAX_RECORD_BYTES, Format.MAX_RAW_BYTES);
    }

    IndexLayout layout() {
        try {
            return IndexLayout.byId(layoutId);
        } catch (FormatException e) {
            throw new AssertionError(e);
        }
    }

    int kindTagValue() {
        return Le.magic(kindTag);
    }

    static String kindTagOf(int value) {
        byte[] b = new byte[4];
        Le.i32(b, 0, value);
        return new String(b, StandardCharsets.ISO_8859_1);
    }

    /** The 32-byte store descriptor of the manifest. */
    void writeDescriptor(byte[] b, int at) {
        byte[] n = name.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(n, 0, b, at, n.length);
        Le.i32(b, at + 16, kindTagValue());
        Le.u8(b, at + 20, axes);
        Le.u8(b, at + 21, regionShift);
        Le.u8(b, at + 22, layoutId);
        Le.u8(b, at + 23, Format.UNIT_LOG2);
        Le.i32(b, at + 24, maxRecordBytes);
        Le.i32(b, at + 28, maxRawBytes);
    }

    static StoreSpec readDescriptor(byte[] b, int at) throws FormatException {
        int len = 0;
        while (len < 16 && b[at + len] != 0) {
            len++;
        }
        for (int i = len; i < 16; i++) {
            if (b[at + i] != 0) {
                throw new FormatException("store name is not zero padded");
            }
        }
        if (Le.u8(b, at + 23) != Format.UNIT_LOG2) {
            throw new FormatException("unknown unit size");
        }
        try {
            return new StoreSpec(new String(b, at, len, StandardCharsets.US_ASCII), kindTagOf(Le.i32(b, at + 16)),
                    Le.u8(b, at + 20), Le.u8(b, at + 21), Le.u8(b, at + 22), Le.i32(b, at + 24), Le.i32(b, at + 28));
        } catch (IllegalArgumentException e) {
            throw new FormatException("bad store descriptor: " + e.getMessage());
        }
    }
}
