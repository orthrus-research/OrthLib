package dev.orthlib.storage;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;

/** Little-endian views of byte arrays (docs/region-storage-format.md, section 3). Callers check bounds first. */
final class Le {
    private static final VarHandle I16 = MethodHandles.byteArrayViewVarHandle(short[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle I32 = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle I64 = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    private Le() {
    }

    static int u8(byte[] b, int at) {
        return b[at] & 0xFF;
    }

    static int u16(byte[] b, int at) {
        return (short) I16.get(b, at) & 0xFFFF;
    }

    static int i32(byte[] b, int at) {
        return (int) I32.get(b, at);
    }

    static long u32(byte[] b, int at) {
        return i32(b, at) & 0xFFFF_FFFFL;
    }

    static long i64(byte[] b, int at) {
        return (long) I64.get(b, at);
    }

    static void u8(byte[] b, int at, int v) {
        b[at] = (byte) v;
    }

    static void u16(byte[] b, int at, int v) {
        I16.set(b, at, (short) v);
    }

    static void i32(byte[] b, int at, int v) {
        I32.set(b, at, v);
    }

    static void i64(byte[] b, int at, long v) {
        I64.set(b, at, v);
    }

    /** The four ASCII bytes of a magic as the int they read as. */
    static int magic(String ascii) {
        return (ascii.charAt(0) & 0xFF) | (ascii.charAt(1) & 0xFF) << 8 | (ascii.charAt(2) & 0xFF) << 16
                | (ascii.charAt(3) & 0xFF) << 24;
    }
}
