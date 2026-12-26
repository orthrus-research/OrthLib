package dev.orthlib.storage.zstd;

/**
 * A reverse bitstream (RFC 8878, section 4.1): written forward, read backward from its last byte, whose highest set
 * bit marks where the data starts. The Huffman literal streams, the Huffman weight stream and the sequence stream all
 * use it.
 *
 * <p>A 64-bit container holds the eight bytes at {@code ptr}, and {@code consumed} counts the bits already read from
 * its top. {@link #reload()} moves the container toward the start of the stream. Past the start, reads return
 * unspecified bits but stay in bounds; a caller detects that case through {@link #overflowed()} or {@link #complete()}
 * and refuses the input.
 */
final class BackwardBits {
    byte[] a = new byte[0];
    int start;
    int ptr;
    long bits;
    int consumed;

    /** Starts a stream over {@code a[start, end)}, or returns false if it is empty or its last byte is zero. */
    boolean init(byte[] a, int start, int end) {
        int length = end - start;
        if (length < 1) return false;
        int last = a[end - 1] & 0xFF;
        if (last == 0) return false;
        this.a = a;
        this.start = start;
        // 8 - index of the highest set bit: the padding zeros and the marker bit itself.
        int padding = Integer.numberOfLeadingZeros(last) - 23;
        if (length >= 8) {
            ptr = end - 8;
            bits = LittleEndian.getLong(a, ptr);
            consumed = padding;
        } else {
            ptr = start;
            long b = 0;
            for (int i = 0; i < length; i++) b |= (a[start + i] & 0xFFL) << (8 * i);
            bits = b;
            consumed = (8 - length) * 8 + padding;
        }
        return true;
    }

    /** The next {@code n} bits (0 to 57 right after a reload), without consuming them. */
    long peek(int n) {
        return ((bits << consumed) >>> 1) >>> (63 - n);
    }

    /** Reads {@code n} bits (0 to 57 right after a reload). */
    long read(int n) {
        long v = ((bits << consumed) >>> 1) >>> (63 - n);
        consumed += n;
        return v;
    }

    /** Refills the container so that at least 57 bits can be read, unless the start of the stream is near. */
    void reload() {
        if (consumed > 64) return;
        if (ptr >= start + 8) {
            ptr -= consumed >>> 3;
            consumed &= 7;
            bits = LittleEndian.getLong(a, ptr);
        } else if (ptr != start) {
            int n = consumed >>> 3;
            if (ptr - n < start) n = ptr - start;
            ptr -= n;
            consumed -= n << 3;
            bits = LittleEndian.getLong(a, ptr);
        }
    }

    /** Whether more bits were read than the stream holds. */
    boolean overflowed() {
        reload();
        return ptr == start && consumed > 64;
    }

    /** Whether every bit of the stream was read, and no more. */
    boolean complete() {
        reload();
        return ptr == start && consumed == 64;
    }
}
