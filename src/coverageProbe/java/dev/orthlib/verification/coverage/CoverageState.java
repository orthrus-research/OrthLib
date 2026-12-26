package dev.orthlib.verification.coverage;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Explicit state owned temporarily by the fixture host, not a general GL scope API. */
public final class CoverageState implements AutoCloseable {
    private final int framebuffer = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
    private final int readFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
    private final int renderbuffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
    private final int[] viewport = ints(GL11.GL_VIEWPORT, 4);
    private final int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
    private final int activeTexture = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
    private final int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
    private final float[] projection = floats(GL11.GL_PROJECTION_MATRIX, 16);
    private final float[] modelView = floats(GL11.GL_MODELVIEW_MATRIX, 16);
    private final int projectionDepth = GL11.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
    private final int modelViewDepth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
    private final boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
    private final int sourceRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
    private final int destinationRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
    private final int sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
    private final int destinationAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
    private final boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
    private final boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
    private final int depthFunction = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
    private final double clearDepth = GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE);
    private final boolean alpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
    private final int alphaFunction = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC);
    private final float alphaReference = GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF);
    private final boolean lighting = GL11.glIsEnabled(GL11.GL_LIGHTING);
    private final boolean rescale = GL11.glIsEnabled(GL12.GL_RESCALE_NORMAL);
    private final boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
    private final int cullMode = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
    private final boolean fog = GL11.glIsEnabled(GL11.GL_FOG);
    private final boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
    private final boolean srgb = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
    private final int shadeModel = GL11.glGetInteger(GL11.GL_SHADE_MODEL);
    private final int pack = GL11.glGetInteger(GL11.GL_PACK_ALIGNMENT);
    private final int unpack = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT);
    private final float[] color = floats(GL11.GL_CURRENT_COLOR, 4);
    private final float[] clearColor = floats(GL11.GL_COLOR_CLEAR_VALUE, 4);
    private final boolean[] colorMask = booleans(GL11.GL_COLOR_WRITEMASK, 4);
    private final int defaultBinding;
    private final int lightBinding;
    private final boolean defaultTexture;
    private final boolean lightTexture;
    private final float lightX = OpenGlHelper.lastBrightnessX;
    private final float lightY = OpenGlHelper.lastBrightnessY;
    private final Map<String, Object> before;
    private boolean closed;

    public CoverageState() {
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        defaultBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        defaultTexture = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        lightBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        lightTexture = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.setActiveTexture(activeTexture);
        before = snapshot();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
    }

    public void configure(int size) {
        OpenGlHelper.glUseProgram(0);
        GlStateManager.viewport(0, 0, size, size);
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableFog();
        GlStateManager.disableCull();
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.01F);
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1.2, 1.2, -1.2, 1.2, -10, 10);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.loadIdentity();
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        restoreMatrix(GL11.GL_PROJECTION, GL11.GL_PROJECTION_STACK_DEPTH, projectionDepth, projection);
        restoreMatrix(GL11.GL_MODELVIEW, GL11.GL_MODELVIEW_STACK_DEPTH, modelViewDepth, modelView);
        GlStateManager.matrixMode(matrixMode);
        OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, framebuffer);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
        OpenGlHelper.glBindRenderbuffer(OpenGlHelper.GL_RENDERBUFFER, renderbuffer);
        GlStateManager.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        OpenGlHelper.glUseProgram(program);
        GlStateManager.tryBlendFuncSeparate(sourceRgb, destinationRgb, sourceAlpha, destinationAlpha);
        if (blend) GlStateManager.enableBlend(); else GlStateManager.disableBlend();
        if (depth) GlStateManager.enableDepth(); else GlStateManager.disableDepth();
        GlStateManager.depthMask(depthMask);
        GlStateManager.depthFunc(depthFunction);
        GlStateManager.clearDepth(clearDepth);
        GlStateManager.alphaFunc(alphaFunction, alphaReference);
        if (alpha) GlStateManager.enableAlpha(); else GlStateManager.disableAlpha();
        if (lighting) GlStateManager.enableLighting(); else GlStateManager.disableLighting();
        if (rescale) GlStateManager.enableRescaleNormal(); else GlStateManager.disableRescaleNormal();
        if (cull) GlStateManager.enableCull(); else GlStateManager.disableCull();
        GlStateManager.cullFace(switch (cullMode) {
            case GL11.GL_FRONT -> GlStateManager.CullFace.FRONT;
            case GL11.GL_BACK -> GlStateManager.CullFace.BACK;
            case GL11.GL_FRONT_AND_BACK -> GlStateManager.CullFace.FRONT_AND_BACK;
            default -> throw new IllegalStateException("Unknown native cull mode");
        });
        if (fog) GlStateManager.enableFog(); else GlStateManager.disableFog();
        enabled(GL11.GL_SCISSOR_TEST, scissor);
        enabled(GL30.GL_FRAMEBUFFER_SRGB, srgb);
        GlStateManager.shadeModel(shadeModel);
        GlStateManager.colorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
        GlStateManager.clearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
        GlStateManager.color(color[0], color[1], color[2], color[3]);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, pack);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, unpack);
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GlStateManager.bindTexture(lightBinding);
        if (lightTexture) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightX, lightY);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.bindTexture(defaultBinding);
        if (defaultTexture) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(activeTexture);
    }

    public boolean restored() { return before.equals(snapshot()); }
    public Map<String, Object> before() { return before; }

    public static Map<String, Object> snapshot() {
        var result = new LinkedHashMap<String, Object>();
        for (int key : new int[]{GL30.GL_FRAMEBUFFER_BINDING, GL30.GL_READ_FRAMEBUFFER_BINDING, GL30.GL_RENDERBUFFER_BINDING,
                GL20.GL_CURRENT_PROGRAM, GL13.GL_ACTIVE_TEXTURE,
                GL11.GL_MATRIX_MODE, GL11.GL_PROJECTION_STACK_DEPTH, GL11.GL_MODELVIEW_STACK_DEPTH,
                GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB, GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA,
                GL11.GL_DEPTH_FUNC, GL11.GL_CULL_FACE_MODE, GL11.GL_ALPHA_TEST_FUNC, GL11.GL_SHADE_MODEL, GL11.GL_PACK_ALIGNMENT,
                GL11.GL_UNPACK_ALIGNMENT}) result.put(Integer.toString(key), GL11.glGetInteger(key));
        for (int key : new int[]{GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_ALPHA_TEST, GL11.GL_LIGHTING,
                GL12.GL_RESCALE_NORMAL, GL11.GL_CULL_FACE, GL11.GL_FOG, GL11.GL_SCISSOR_TEST, GL30.GL_FRAMEBUFFER_SRGB})
            result.put("enabled:" + key, GL11.glIsEnabled(key));
        result.put("depthWrite", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        result.put("clearDepth", GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE));
        result.put("alphaReference", GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        result.put("viewport", Arrays.toString(ints(GL11.GL_VIEWPORT, 4)));
        result.put("color", Arrays.toString(floats(GL11.GL_CURRENT_COLOR, 4)));
        result.put("clearColor", Arrays.toString(floats(GL11.GL_COLOR_CLEAR_VALUE, 4)));
        result.put("colorMask", Arrays.toString(booleans(GL11.GL_COLOR_WRITEMASK, 4)));
        result.put("projection", Arrays.toString(floats(GL11.GL_PROJECTION_MATRIX, 16)));
        result.put("modelView", Arrays.toString(floats(GL11.GL_MODELVIEW_MATRIX, 16)));
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
            GlStateManager.setActiveTexture(unit);
            result.put("texture:" + unit, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            result.put("textureEnabled:" + unit, GL11.glIsEnabled(GL11.GL_TEXTURE_2D));
        }
        GlStateManager.setActiveTexture(active);
        result.put("lightmapX", OpenGlHelper.lastBrightnessX);
        result.put("lightmapY", OpenGlHelper.lastBrightnessY);
        return Map.copyOf(result);
    }

    private static void restoreMatrix(int mode, int depthKey, int desiredDepth, float[] top) {
        GlStateManager.matrixMode(mode);
        int depth = GL11.glGetInteger(depthKey);
        if (depth < desiredDepth) throw new IllegalStateException("Native renderer consumed a host matrix frame");
        while (depth-- > desiredDepth) GlStateManager.popMatrix();
        GlStateManager.loadIdentity();
        var values = BufferUtils.createFloatBuffer(16);
        values.put(top).flip();
        GlStateManager.multMatrix(values);
    }

    private static void enabled(int capability, boolean value) {
        if (value) GL11.glEnable(capability); else GL11.glDisable(capability);
    }

    private static int[] ints(int name, int count) {
        var values = BufferUtils.createIntBuffer(count);
        GL11.glGetIntegerv(name, values);
        int[] result = new int[count]; values.get(result); return result;
    }

    private static float[] floats(int name, int count) {
        var values = BufferUtils.createFloatBuffer(count);
        GL11.glGetFloatv(name, values);
        float[] result = new float[count]; values.get(result); return result;
    }

    private static boolean[] booleans(int name, int count) {
        var values = BufferUtils.createByteBuffer(count);
        GL11.glGetBooleanv(name, values);
        boolean[] result = new boolean[count];
        for (int i = 0; i < count; i++) result[i] = values.get(i) != 0;
        return result;
    }
}
