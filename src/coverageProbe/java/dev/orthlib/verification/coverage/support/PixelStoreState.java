package dev.orthlib.verification.coverage.support;

import org.lwjgl.opengl.GL11;

import java.util.LinkedHashMap;
import java.util.Map;

/** Extra row-addressing state touched only by these bounded pixel transfers. */
final class PixelStoreState implements AutoCloseable {
    private static final int[] KEYS = { GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
        GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS };
    private final Map<String, Integer> before = snapshot();

    Map<String, Integer> before() { return before; }
    void tightlyPacked() { for (int key : KEYS) GL11.glPixelStorei(key, 0); }

    @Override public void close() {
        for (int key : KEYS) GL11.glPixelStorei(key, before.get(Integer.toString(key)));
    }

    boolean restored() { return before.equals(snapshot()); }
    static Map<String, Integer> snapshot() {
        var values = new LinkedHashMap<String, Integer>();
        for (int key : KEYS) values.put(Integer.toString(key), GL11.glGetInteger(key));
        return Map.copyOf(values);
    }
}
