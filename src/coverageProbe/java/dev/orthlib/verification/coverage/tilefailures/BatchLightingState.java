package dev.orthlib.verification.coverage.tilefailures;

import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Additional lighting/material state changed by the native dispatcher batch owner. */
final class BatchLightingState implements AutoCloseable {
    private static final int[] LIGHT_PARAMETERS = {
        GL11.GL_POSITION, GL11.GL_DIFFUSE, GL11.GL_AMBIENT, GL11.GL_SPECULAR
    };
    private static final String[] LIGHT_NAMES = { "Position", "Diffuse", "Ambient", "Specular" };
    private static final int[] MATERIAL_PARAMETERS = {
        GL11.GL_AMBIENT, GL11.GL_DIFFUSE, GL11.GL_SPECULAR, GL11.GL_EMISSION
    };
    private static final String[] MATERIAL_NAMES = { "Ambient", "Diffuse", "Specular", "Emission" };
    private final Map<String, Object> before = snapshot();
    private boolean closed;

    Map<String, Object> before() { return before; }
    boolean restored() { return before.equals(snapshot()); }

    static Map<String, Object> snapshot() {
        var values = new LinkedHashMap<String, Object>();
        values.put("lightingEnabled", GL11.glIsEnabled(GL11.GL_LIGHTING));
        values.put("light0Enabled", GL11.glIsEnabled(GL11.GL_LIGHT0));
        values.put("light1Enabled", GL11.glIsEnabled(GL11.GL_LIGHT1));
        values.put("colorMaterialEnabled", GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL));
        values.put("colorMaterialFace", GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_FACE));
        values.put("colorMaterialParameter", GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_PARAMETER));
        values.put("shadeModel", GL11.glGetInteger(GL11.GL_SHADE_MODEL));
        values.put("currentColor", stateVector(GL11.GL_CURRENT_COLOR));
        values.put("globalAmbient", stateVector(GL11.GL_LIGHT_MODEL_AMBIENT));
        for (int light = 0; light < 2; light++) {
            for (int parameter = 0; parameter < LIGHT_PARAMETERS.length; parameter++) {
                var vector = BufferUtils.createFloatBuffer(4);
                GL11.glGetLightfv(GL11.GL_LIGHT0 + light, LIGHT_PARAMETERS[parameter], vector);
                values.put("light" + light + LIGHT_NAMES[parameter], vector(vector));
            }
        }
        for (int side = 0; side < 2; side++) {
            for (int parameter = 0; parameter < MATERIAL_PARAMETERS.length; parameter++) {
                var vector = BufferUtils.createFloatBuffer(4);
                GL11.glGetMaterialfv(side == 0 ? GL11.GL_FRONT : GL11.GL_BACK,
                    MATERIAL_PARAMETERS[parameter], vector);
                values.put((side == 0 ? "front" : "back") + MATERIAL_NAMES[parameter], vector(vector));
            }
        }
        return Map.copyOf(values);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        // RenderHelper enables color tracking before changing its tracked face/mode.
        // Restore every possibly tracked material vector with tracking disabled.
        GlStateManager.disableColorMaterial();
        GlStateManager.colorMaterial(integer("colorMaterialFace"), integer("colorMaterialParameter"));
        List<Float> color = savedVector("currentColor");
        GlStateManager.color(color.get(0), color.get(1), color.get(2), color.get(3));
        for (int side = 0; side < 2; side++) {
            for (int parameter = 0; parameter < MATERIAL_PARAMETERS.length; parameter++) {
                GL11.glMaterialfv(side == 0 ? GL11.GL_FRONT : GL11.GL_BACK, MATERIAL_PARAMETERS[parameter],
                    savedBuffer((side == 0 ? "front" : "back") + MATERIAL_NAMES[parameter]));
            }
        }
        if (enabled("colorMaterialEnabled")) GlStateManager.enableColorMaterial();

        // glGetLight returns eye-space positions; an identity modelview prevents
        // transforming those stored positions a second time during restoration.
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        try {
            GlStateManager.loadIdentity();
            for (int light = 0; light < 2; light++) {
                GlStateManager.glLight(GL11.GL_LIGHT0 + light, GL11.GL_POSITION, savedBuffer("light" + light + "Position"));
            }
        } finally {
            try { GlStateManager.popMatrix(); }
            finally { GlStateManager.matrixMode(matrixMode); }
        }
        for (int light = 0; light < 2; light++) {
            for (int parameter = 1; parameter < LIGHT_PARAMETERS.length; parameter++) {
                GlStateManager.glLight(GL11.GL_LIGHT0 + light, LIGHT_PARAMETERS[parameter],
                    savedBuffer("light" + light + LIGHT_NAMES[parameter]));
            }
            if (enabled("light" + light + "Enabled")) GlStateManager.enableLight(light);
            else GlStateManager.disableLight(light);
        }
        GlStateManager.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, savedBuffer("globalAmbient"));
        GlStateManager.shadeModel(integer("shadeModel"));
        if (enabled("lightingEnabled")) GlStateManager.enableLighting();
        else GlStateManager.disableLighting();
    }

    private boolean enabled(String key) { return (Boolean) before.get(key); }
    private int integer(String key) { return (Integer) before.get(key); }

    @SuppressWarnings("unchecked")
    private List<Float> savedVector(String key) { return (List<Float>) before.get(key); }

    private FloatBuffer savedBuffer(String key) {
        var buffer = BufferUtils.createFloatBuffer(4);
        for (float value : savedVector(key)) buffer.put(value);
        return buffer.flip();
    }

    private static List<Float> stateVector(int key) {
        var buffer = BufferUtils.createFloatBuffer(4);
        GL11.glGetFloatv(key, buffer);
        return vector(buffer);
    }

    private static List<Float> vector(FloatBuffer buffer) {
        var values = new ArrayList<Float>(4);
        for (int index = 0; index < 4; index++) {
            float value = buffer.get(index);
            if (!Float.isFinite(value)) throw new IllegalStateException("Non-finite native lighting state");
            values.add(value);
        }
        return List.copyOf(values);
    }
}
