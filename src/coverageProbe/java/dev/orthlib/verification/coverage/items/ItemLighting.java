package dev.orthlib.verification.coverage.items;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** The additional native GUI-lighting/material state touched by this fixture. */
final class ItemLighting implements AutoCloseable {
    private static final int[] LIGHT_PROPERTIES = { GL11.GL_POSITION, GL11.GL_DIFFUSE, GL11.GL_AMBIENT, GL11.GL_SPECULAR };
    private static final int[] MATERIAL_PROPERTIES = { GL11.GL_AMBIENT, GL11.GL_DIFFUSE, GL11.GL_SPECULAR, GL11.GL_EMISSION, GL11.GL_SHININESS };
    private final boolean lighting = GL11.glIsEnabled(GL11.GL_LIGHTING);
    private final boolean colorMaterial = GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL);
    private final int materialFace = GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_FACE);
    private final int materialParameter = GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_PARAMETER);
    private final boolean[] enabled = { GL11.glIsEnabled(GL11.GL_LIGHT0), GL11.glIsEnabled(GL11.GL_LIGHT1) };
    private final float[][][] lights = new float[2][LIGHT_PROPERTIES.length][];
    private final float[][][] materials = new float[2][MATERIAL_PROPERTIES.length][];
    private final float[] ambient = get(GL11.GL_LIGHT_MODEL_AMBIENT, 4);
    private final Map<String, Object> before = snapshot();
    private boolean closed;

    ItemLighting() {
        for (int light = 0; light < 2; light++) for (int property = 0; property < LIGHT_PROPERTIES.length; property++) {
            lights[light][property] = light(GL11.GL_LIGHT0 + light, LIGHT_PROPERTIES[property]);
        }
        for (int face = 0; face < 2; face++) for (int property = 0; property < MATERIAL_PROPERTIES.length; property++) {
            materials[face][property] = material(face == 0 ? GL11.GL_FRONT : GL11.GL_BACK, MATERIAL_PROPERTIES[property]);
        }
    }

    void configure() { RenderHelper.enableGUIStandardItemLighting(); }

    @Override public void close() {
        if (closed) return;
        closed = true;
        GlStateManager.disableColorMaterial();
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            for (int light = 0; light < 2; light++) for (int property = 0; property < LIGHT_PROPERTIES.length; property++) {
                GL11.glLightfv(GL11.GL_LIGHT0 + light, LIGHT_PROPERTIES[property], buffer(lights[light][property]));
            }
        } finally {
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(matrixMode);
        }
        GL11.glLightModelfv(GL11.GL_LIGHT_MODEL_AMBIENT, buffer(ambient));
        for (int face = 0; face < 2; face++) for (int property = 0; property < MATERIAL_PROPERTIES.length; property++) {
            GL11.glMaterialfv(face == 0 ? GL11.GL_FRONT : GL11.GL_BACK, MATERIAL_PROPERTIES[property], buffer(materials[face][property]));
        }
        GlStateManager.colorMaterial(materialFace, materialParameter);
        if (colorMaterial) GlStateManager.enableColorMaterial();
        for (int light = 0; light < 2; light++) {
            if (enabled[light]) GlStateManager.enableLight(light); else GlStateManager.disableLight(light);
        }
        if (lighting) GlStateManager.enableLighting(); else GlStateManager.disableLighting();
    }

    boolean restored() { return before.equals(snapshot()); }

    private static Map<String, Object> snapshot() {
        var result = new LinkedHashMap<String, Object>();
        result.put("lighting", GL11.glIsEnabled(GL11.GL_LIGHTING));
        result.put("colorMaterial", GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL));
        result.put("materialFace", GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_FACE));
        result.put("materialParameter", GL11.glGetInteger(GL11.GL_COLOR_MATERIAL_PARAMETER));
        result.put("ambient", Arrays.toString(get(GL11.GL_LIGHT_MODEL_AMBIENT, 4)));
        for (int light = 0; light < 2; light++) {
            result.put("enabled" + light, GL11.glIsEnabled(GL11.GL_LIGHT0 + light));
            for (int property : LIGHT_PROPERTIES) result.put("light" + light + ":" + property, Arrays.toString(light(GL11.GL_LIGHT0 + light, property)));
        }
        for (int face : new int[] { GL11.GL_FRONT, GL11.GL_BACK }) for (int property : MATERIAL_PROPERTIES) {
            result.put("material" + face + ":" + property, Arrays.toString(material(face, property)));
        }
        return result;
    }

    private static float[] get(int key, int count) {
        var data = BufferUtils.createFloatBuffer(count); GL11.glGetFloatv(key, data);
        float[] values = new float[count]; data.get(values); return values;
    }
    private static float[] light(int light, int key) {
        var data = BufferUtils.createFloatBuffer(4); GL11.glGetLightfv(light, key, data);
        float[] values = new float[4]; data.get(values); return values;
    }
    private static float[] material(int face, int key) {
        int count = key == GL11.GL_SHININESS ? 1 : 4;
        var data = BufferUtils.createFloatBuffer(4); GL11.glGetMaterialfv(face, key, data);
        float[] values = new float[count]; data.get(values); return values;
    }
    private static java.nio.FloatBuffer buffer(float[] values) {
        var data = BufferUtils.createFloatBuffer(Math.max(4, values.length));
        data.put(values);
        while (data.position() < data.capacity()) data.put(0);
        data.flip(); return data;
    }
}
