package dev.orthlib.storage;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * A compression dictionary (docs/region-storage-format.md, section 7): a standard zstd dictionary, identified by the
 * SHA-256 of its bytes. Codec 2 uses it whole; codec 1 uses its last {@code min(32768, length)} bytes as the deflate
 * preset. Immutable.
 */
public final class Dictionary {
    /** The zstd dictionary magic, {@code 0xEC30A437}, as its first four bytes read little-endian. */
    public static final int MAGIC = 0xEC30A437;
    /** The lowest id of the private range (RFC 8878, section 3.1.1.1.3). */
    public static final long MIN_PRIVATE_ID = 32_768;
    static final int KIND_ZSTD = 1;
    private static final int MAX_PRESET = 32_768;
    static final int MAX_LENGTH = 16 << 20;

    private final byte[] bytes;
    private final byte[] sha256;
    private final int id;
    /** The codec 1 preset, made once: the last min(32768, length) bytes. Never handed out of the package. */
    private final byte[] preset;

    private Dictionary(byte[] bytes, byte[] sha256, int id) {
        this.bytes = bytes;
        this.sha256 = sha256;
        this.id = id;
        this.preset = Arrays.copyOfRange(bytes, bytes.length - Math.min(MAX_PRESET, bytes.length), bytes.length);
    }

    /**
     * Wraps the bytes of a zstd-format dictionary (they are copied).
     *
     * @throws IllegalArgumentException when the bytes do not start with the zstd dictionary magic and a private-range
     *     id, or are longer than 16 MiB
     */
    public static Dictionary of(byte[] bytes) {
        if (bytes.length < 8 || bytes.length > MAX_LENGTH) {
            throw new IllegalArgumentException("a dictionary is 8 bytes to 16 MiB long, not " + bytes.length);
        }
        if (Le.i32(bytes, 0) != MAGIC) {
            throw new IllegalArgumentException("not a zstd dictionary: its magic is wrong");
        }
        long id = Le.u32(bytes, 4);
        if (id < MIN_PRIVATE_ID || id >= 1L << 31) {
            throw new IllegalArgumentException("the dictionary id " + id + " is outside the private range");
        }
        byte[] copy = bytes.clone();
        return new Dictionary(copy, sha256(copy), (int) id);
    }

    /** The private-range id the training tool derives for dictionary bytes (section 7), with the id field zeroed. */
    public static int deriveId(byte[] bytes) {
        byte[] zeroed = bytes.clone();
        Le.i32(zeroed, 4, 0);
        byte[] h = sha256(zeroed);
        long first = Le.u32(h, 0);
        return (int) (MIN_PRIVATE_ID + first % ((1L << 31) - MIN_PRIVATE_ID));
    }

    static byte[] sha256(byte[] b) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(b);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every JDK", e);
        }
    }

    /** A copy of the bytes. */
    public byte[] bytes() {
        return bytes.clone();
    }

    byte[] rawBytes() {
        return bytes;
    }

    public int length() {
        return bytes.length;
    }

    /** The zstd dictionary id. */
    public int id() {
        return id;
    }

    /** The SHA-256 of the bytes, as lowercase hex: the dictionary's name in {@code region-dicts/}. */
    public String sha256Hex() {
        return HexFormat.of().formatHex(sha256);
    }

    byte[] sha256Bytes() {
        return sha256;
    }

    /** The codec 1 preset: the last {@code min(32768, length)} bytes. */
    byte[] deflatePreset() {
        return preset;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Dictionary d && Arrays.equals(sha256, d.sha256);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(sha256);
    }

    @Override
    public String toString() {
        return "Dictionary[" + sha256Hex() + ", id " + Integer.toUnsignedString(id) + ", " + bytes.length + " B]";
    }
}
