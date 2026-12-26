package dev.orthlib.storage.zstd;

/**
 * The writing side of {@link BackwardBits}: bits are added forward, lowest first, into a 64-bit container that is
 * written out eight bytes at a time; {@link #close()} adds the marker bit that tells a reader where the stream ends.
 * The output array needs eight spare bytes past the last byte the stream can reach.
 */
final class ForwardBits {
    private byte[] out = new byte[0];
    private int pos;
    private long container;
    private int count;

    /** Starts a stream at {@code out[pos]}. */
    void init(byte[] out, int pos) {
        this.out = out;
        this.pos = pos;
        container = 0;
        count = 0;
    }

    /** Adds the low {@code n} bits of {@code value}; at most 56 bits may wait between flushes. */
    void add(long value, int n) {
        container |= (value & ((1L << n) - 1)) << count;
        count += n;
    }

    /** Adds {@code n} bits of a value that has no bits above them. */
    void addFast(long value, int n) {
        container |= value << count;
        count += n;
    }

    /** Writes out the whole bytes in the container. */
    void flush() {
        LittleEndian.putLong(out, pos, container);
        int bytes = count >>> 3;
        pos += bytes;
        container = bytes == 8 ? 0 : container >>> (bytes << 3);
        count &= 7;
    }

    /** The bytes written so far, without the partial byte. */
    int position() {
        return pos;
    }

    /** Adds the end marker and writes everything out; returns the end of the stream. */
    int close() {
        add(1, 1);
        flush();
        return pos + (count > 0 ? 1 : 0);
    }
}
