package dev.orthlib.storage.zstd;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Little-endian views on {@code byte[]}. Every index is checked by the view itself. */
final class LittleEndian {
    private static final VarHandle LONG = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle INT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle SHORT = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);

    private LittleEndian() {
    }

    static long getLong(byte[] a, int i) {
        return (long) LONG.get(a, i);
    }

    static void putLong(byte[] a, int i, long v) {
        LONG.set(a, i, v);
    }

    static int getInt(byte[] a, int i) {
        return (int) INT.get(a, i);
    }

    static void putInt(byte[] a, int i, int v) {
        INT.set(a, i, v);
    }

    static void putShort(byte[] a, int i, int v) {
        SHORT.set(a, i, (short) v);
    }

    static int getShort(byte[] a, int i) {
        return (short) SHORT.get(a, i) & 0xFFFF;
    }

    /** Bytes {@code [i, i + 3)} as an unsigned 24-bit value. */
    static int get24(byte[] a, int i) {
        return (a[i] & 0xFF) | (a[i + 1] & 0xFF) << 8 | (a[i + 2] & 0xFF) << 16;
    }
}
