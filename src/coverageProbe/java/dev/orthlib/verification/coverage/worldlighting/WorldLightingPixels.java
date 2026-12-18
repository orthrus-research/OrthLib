package dev.orthlib.verification.coverage.worldlighting;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Same-frame native lightmap sampling of final BLOCK attributes. The white base
 * texture deliberately isolates light/color from atlas artwork. Input quad
 * attributes are copied unchanged into the declared two triangles.
 */
public final class WorldLightingPixels implements AutoCloseable {
    public static final int SIZE = 96;
    private static final int[] INDICES = {0, 1, 2, 0, 2, 3};
    private static final int[] PIXEL_KEYS = {
        GL11.GL_PACK_ALIGNMENT, GL11.GL_UNPACK_ALIGNMENT,
        GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
        GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS,
        GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES,
        GL12.GL_UNPACK_IMAGE_HEIGHT, GL12.GL_UNPACK_SKIP_IMAGES,
        GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST,
        GL11.GL_UNPACK_SWAP_BYTES, GL11.GL_UNPACK_LSB_FIRST
    };

    private final CoverageContext context;
    private final List<Map<String, Object>> stateRecords = new ArrayList<>();
    private final List<Map<String, Object>> operations = new ArrayList<>();
    private final List<Map<String, Object>> draws = new ArrayList<>();
    private final Map<String, Object> output = new LinkedHashMap<>();
    private Framebuffer target;
    private int white, framebuffer, colorTexture, depth;
    private BorrowedLightmap borrowed;
    private boolean closed;
    private boolean borrowedUnchanged = true;

    /** Open only after native world rendering established the current lightmap binding. */
    public static WorldLightingPixels open(CoverageContext context) {
        return new WorldLightingPixels(context);
    }

    private WorldLightingPixels(CoverageContext context) {
        this.context = context;
        context.requireOwner();
        Scope scope = new Scope();
        try {
            borrowed = readBorrowed();
            if (borrowed.width != 16 || borrowed.height != 16 || borrowed.id == 0
                    || !GL11.glIsTexture(borrowed.id)) {
                throw new IllegalStateException("Expected the actual bound native 16 by 16 lightmap");
            }
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            target = new Framebuffer(SIZE, SIZE, true);
            framebuffer = target.framebufferObject;
            colorTexture = target.framebufferTexture;
            depth = target.depthBuffer;
            white = whiteTexture();
            output.put("schema", "orthlib.coverage.world-lighting-pixels.v1");
            output.put("scope", "Native final BLOCK attributes with borrowed native lightmap and owned constant-white base texture; atlas artwork is intentionally excluded");
            output.put("tileSize", SIZE);
            output.put("backgroundArgb", 0);
            output.put("primitive", "TRIANGLES");
            output.put("sourcePrimitive", "native BLOCK quad");
            output.put("indices", INDICES.clone());
            output.put("projection", List.of(-0.1, 1.1, -1.1, 0.1, -4.0, 4.0));
            output.put("modelView", "positive 90 degree X rotation; PNG horizontal=x and downward=z");
            output.put("unitEdgePixels", List.of(8, 88));
            output.put("admittedRectangles", List.of(
                Map.of("id", "body", "xz", List.of(0f, 1f), "y", 1f),
                Map.of("id", "overlay", "xz", List.of(0.25f, 0.75f), "y", (float) 1.001),
                Map.of("id", "facade", "xz", List.of(0f, 1f), "y", 0.875244140625f)));
            output.put("pixelCenterToLocal", "x=(pixelX+0.5)/80-0.1; z=(pixelY+0.5)/80-0.1");
            output.put("shadeModel", GL11.GL_SMOOTH);
            output.put("textureEnvironmentMode", GL11.GL_MODULATE);
            output.put("baseTexture", Map.of("size", List.of(1, 1), "rgba", List.of(255, 255, 255, 255),
                "minFilter", GL11.GL_NEAREST, "magFilter", GL11.GL_NEAREST, "wrapS", GL12.GL_CLAMP_TO_EDGE,
                "wrapT", GL12.GL_CLAMP_TO_EDGE, "textureMatrix", identity()));
            output.put("lightmap", borrowed.metadata());
            output.put("gammaSetting", context.minecraft.gameSettings.gammaSetting);
            output.put("anaglyphEnabled", EntityRenderer.anaglyphEnable);
            output.put("disabledCapabilities", List.of("fog", "lighting", "blend", "alphaTest", "cull", "depth", "framebufferSrgb", "dither"));
        } catch (RuntimeException failure) {
            deleteOwned();
            closed = true;
            throw failure;
        } finally {
            scope.close();
            recordState("open", scope);
        }
    }

    /** Caller owns and flushes the returned actual framebuffer image. */
    public BufferedImage draw(int[] words) {
        context.requireOwner();
        if (closed) throw new IllegalStateException("Lighting pixel owner is closed");
        validateUpRectangle(words);
        int drawIndex = draws.size();
        Scope scope = new Scope();
        var row = new LinkedHashMap<String, Object>();
        row.put("index", drawIndex);
        row.put("blockWords", words.clone());
        try {
            BorrowedLightmap current = readBorrowed();
            boolean unchanged = borrowed.same(current);
            borrowedUnchanged &= unchanged;
            row.put("borrowedTexture", current.id);
            row.put("borrowedUnchanged", unchanged);
            row.put("lightmapSha256", current.sha256);
            if (!unchanged) throw new IllegalStateException("Native lightmap changed within the same-frame pixel batch");
            target.bindFramebuffer(true);
            scope.state.configure(SIZE);
            configure();
            row.put("configuredTexture0Matrix", textureMatrix(OpenGlHelper.defaultTexUnit));
            row.put("configuredTexture1Matrix", textureMatrix(OpenGlHelper.lightmapTexUnit));
            GlStateManager.clearColor(0, 0, 0, 0);
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            var buffer = new BufferBuilder(256);
            buffer.begin(GL11.GL_TRIANGLES, DefaultVertexFormats.BLOCK);
            try {
                int[] triangles = new int[INDICES.length * 7];
                for (int index = 0; index < INDICES.length; index++) {
                    System.arraycopy(words, INDICES[index] * 7, triangles, index * 7, 7);
                }
                buffer.addVertexData(triangles);
                buffer.finishDrawing();
                new WorldVertexBufferUploader().draw(buffer);
            } finally { buffer.reset(); }
            return readPixels();
        } finally {
            scope.close();
            row.put("stateRecord", recordState("draw_" + drawIndex, scope));
            draws.add(row);
        }
    }

    /** Snapshot is useful while open and includes exact cleanup evidence after close. */
    public Map<String, Object> metadata() {
        context.requireOwner();
        var result = new LinkedHashMap<>(output);
        result.put("closed", closed);
        result.put("draws", List.copyOf(draws));
        result.put("stateRecords", List.copyOf(stateRecords));
        result.put("operations", List.copyOf(operations));
        result.put("borrowedUnchanged", borrowedUnchanged);
        result.put("allStateRestored", stateRecords.stream().allMatch(row -> Boolean.TRUE.equals(row.get("restored"))));
        return result;
    }

    @Override public void close() {
        context.requireOwner();
        if (closed) return;
        closed = true;
        Scope scope = new Scope();
        try {
            BorrowedLightmap current = readBorrowed();
            borrowedUnchanged &= borrowed.same(current);
        } finally {
            deleteOwned();
            scope.close();
            recordState("close", scope);
            output.put("ownedResources", Map.of("whiteTexture", white, "framebuffer", framebuffer,
                "colorTexture", colorTexture, "depthBuffer", depth,
                "liveWhiteTexture", GL11.glIsTexture(white), "liveFramebuffer", GL30.glIsFramebuffer(framebuffer),
                "liveColorTexture", GL11.glIsTexture(colorTexture), "liveDepthBuffer", GL30.glIsRenderbuffer(depth)));
            output.put("borrowedTextureStillLive", borrowed != null && GL11.glIsTexture(borrowed.id));
        }
    }

    private void configure() {
        GlStateManager.disableFog(); GlStateManager.disableLighting(); GlStateManager.disableBlend();
        GlStateManager.disableAlpha(); GlStateManager.disableCull(); GlStateManager.disableDepth();
        GlStateManager.depthMask(false); GlStateManager.shadeModel(GL11.GL_SMOOTH);
        GlStateManager.color(1, 1, 1, 1);
        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB); GL11.glDisable(GL11.GL_DITHER);
        GL11.glFrontFace(GL11.GL_CCW);
        int units = GL11.glGetInteger(GL13.GL_MAX_TEXTURE_UNITS);
        for (int index = 0; index < units; index++) {
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + index);
            GL11.glDisable(GL11.GL_TEXTURE_1D); GL11.glDisable(GL12.GL_TEXTURE_3D); GL11.glDisable(GL13.GL_TEXTURE_CUBE_MAP);
            for (int coordinate : new int[]{GL11.GL_TEXTURE_GEN_S, GL11.GL_TEXTURE_GEN_T, GL11.GL_TEXTURE_GEN_R, GL11.GL_TEXTURE_GEN_Q}) {
                GL11.glDisable(coordinate);
            }
            if (index > 1) GL11.glDisable(GL11.GL_TEXTURE_2D);
        }
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D(); GlStateManager.bindTexture(white);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GlStateManager.matrixMode(GL11.GL_TEXTURE); GlStateManager.loadIdentity();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GlStateManager.enableTexture2D(); GlStateManager.bindTexture(borrowed.id);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        // Same context matrix as the shipped EntityRenderer.enableLightmap;
        // no native texture parameter or native texture pixel is changed.
        GlStateManager.matrixMode(GL11.GL_TEXTURE); GlStateManager.loadIdentity();
        GlStateManager.scale(1 / 256f, 1 / 256f, 1 / 256f); GlStateManager.translate(8f, 8f, 8f);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.matrixMode(GL11.GL_PROJECTION); GlStateManager.loadIdentity();
        GlStateManager.ortho(-0.1, 1.1, -1.1, 0.1, -4, 4);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW); GlStateManager.loadIdentity();
        GlStateManager.rotate(90, 1, 0, 0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    private void deleteOwned() {
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        if (white != 0) GlStateManager.deleteTexture(white);
        if (target != null) { target.deleteFramebuffer(); target = null; }
    }

    private int recordState(String operation, Scope scope) {
        Map<String, Object> record = scope.record();
        int index = stateRecords.indexOf(record);
        if (index < 0) { index = stateRecords.size(); stateRecords.add(record); }
        operations.add(Map.of("operation", operation, "stateRecord", index));
        return index;
    }

    private static int whiteTexture() {
        int id = GlStateManager.generateTexture(); GlStateManager.bindTexture(id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        pixel.putInt(-1).flip();
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return id;
    }

    private static BorrowedLightmap readBorrowed() {
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        int id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (id == 0 || width != 16 || height != 16) throw new IllegalStateException("Bound native lightmap is not 16 by 16");
        int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
        int mag = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
        int s = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
        int t = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T);
        var pixels = BufferUtils.createByteBuffer(16 * 16 * 4);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        int[] rgba = new int[pixels.capacity()];
        byte[] bytes = new byte[pixels.capacity()];
        for (int index = 0; index < rgba.length; index++) { bytes[index] = pixels.get(index); rgba[index] = bytes[index] & 255; }
        return new BorrowedLightmap(id, width, height, min, mag, s, t, rgba, sha256(bytes));
    }

    private record BorrowedLightmap(int id, int width, int height, int min, int mag, int s, int t, int[] rgba, String sha256) {
        boolean same(BorrowedLightmap other) {
            return id == other.id && width == other.width && height == other.height && min == other.min
                && mag == other.mag && s == other.s && t == other.t && Arrays.equals(rgba, other.rgba);
        }
        Map<String, Object> metadata() {
            var result = new LinkedHashMap<String, Object>();
            result.put("borrowedTexture", id); result.put("width", width); result.put("height", height);
            result.put("minFilter", min); result.put("magFilter", mag); result.put("wrapS", s); result.put("wrapT", t);
            result.put("rgba", rgba.clone()); result.put("sha256", sha256);
            result.put("texelOrder", "row-major low-T row first; R,G,B,A unsigned bytes");
            result.put("textureMatrix", List.of(1 / 256f, 0f, 0f, 0f, 0f, 1 / 256f, 0f, 0f,
                0f, 0f, 1 / 256f, 0f, 8 / 256f, 8 / 256f, 8 / 256f, 1f));
            return result;
        }
    }

    private static BufferedImage readPixels() {
        var bytes = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int at = (y * SIZE + x) * 4;
            image.setRGB(x, SIZE - y - 1, (bytes.get(at + 3) & 255) << 24 | (bytes.get(at) & 255) << 16
                | (bytes.get(at + 1) & 255) << 8 | bytes.get(at + 2) & 255);
        }
        return image;
    }

    private static void validateUpRectangle(int[] words) {
        if (words == null || words.length != 28) throw new IllegalArgumentException("Exactly one native BLOCK quad is required");
        float[][] vertices = new float[4][3];
        for (int vertex = 0; vertex < 4; vertex++) for (int axis = 0; axis < 3; axis++) {
            float value = Float.intBitsToFloat(words[vertex * 7 + axis]);
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Native rectangle contains a nonfinite position");
            vertices[vertex][axis] = value;
        }
        float minX = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (float[] vertex : vertices) {
            if (vertex[1] != vertices[0][1]) throw new IllegalArgumentException("Native rectangle is not horizontal");
            minX = Math.min(minX, vertex[0]); maxX = Math.max(maxX, vertex[0]);
            minZ = Math.min(minZ, vertex[2]); maxZ = Math.max(maxZ, vertex[2]);
        }
        if (!(minX < maxX && minZ < maxZ)) throw new IllegalArgumentException("Native rectangle has no area");
        int corners = 0;
        for (int index = 0; index < 4; index++) {
            float[] vertex = vertices[index], next = vertices[(index + 1) % 4];
            if ((vertex[0] != minX && vertex[0] != maxX) || (vertex[2] != minZ && vertex[2] != maxZ)
                    || !((vertex[0] == next[0]) ^ (vertex[2] == next[2]))) {
                throw new IllegalArgumentException("Expected four perimeter-ordered native rectangular corners");
            }
            corners |= 1 << ((vertex[0] == maxX ? 1 : 0) | (vertex[2] == maxZ ? 2 : 0));
        }
        if (corners != 15) throw new IllegalArgumentException("Native rectangle repeats a corner");
        float y = vertices[0][1];
        boolean full = minX == 0f && maxX == 1f && minZ == 0f && maxZ == 1f;
        boolean body = full && y == 1f;
        boolean facade = full && y == 0.875244140625f;
        boolean overlay = minX == 0.25f && maxX == 0.75f && minZ == 0.25f && maxZ == 0.75f && y == (float) 1.001;
        if (!body && !facade && !overlay) throw new IllegalArgumentException("Rectangle is outside the three registered lighting fixtures");
    }

    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException failure) { throw new AssertionError(failure); }
    }

    private static List<Float> identity() { return List.of(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f); }

    private static List<Float> floats(int key, int count) {
        var values = BufferUtils.createFloatBuffer(count); GL11.glGetFloatv(key, values);
        var result = new ArrayList<Float>(count); for (int index = 0; index < count; index++) result.add(values.get(index));
        return List.copyOf(result);
    }

    private static List<Float> textureMatrix(int unit) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(unit); List<Float> result = floats(GL11.GL_TEXTURE_MATRIX, 16);
        GlStateManager.setActiveTexture(active); return result;
    }

    /** Includes state outside CoverageState's deliberate basic framebuffer scope. */
    private static final class Scope implements AutoCloseable {
        private final Map<String, Object> extraBefore = extraSnapshot();
        private final CoverageState state = new CoverageState();
        private Map<String, Object> after, extraAfter;
        private boolean closed;
        Scope() {
            GL11.glPushAttrib(GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT | GL11.GL_ENABLE_BIT);
            GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT | GL11.GL_CLIENT_PIXEL_STORE_BIT);
            for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
                GlStateManager.setActiveTexture(unit); GlStateManager.matrixMode(GL11.GL_TEXTURE); GlStateManager.pushMatrix();
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0); GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            for (int key : PIXEL_KEYS) GL11.glPixelStorei(key, key == GL11.GL_PACK_ALIGNMENT || key == GL11.GL_UNPACK_ALIGNMENT ? 1 : 0);
        }
        @Override public void close() {
            if (closed) return; closed = true;
            for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
                GlStateManager.setActiveTexture(unit); GlStateManager.matrixMode(GL11.GL_TEXTURE);
                int wanted = (Integer) extraBefore.get("textureDepth:" + unit);
                int actual = GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
                if (actual < wanted) throw new IllegalStateException("Native uploader consumed a host texture matrix frame");
                while (actual-- > wanted) GlStateManager.popMatrix();
                @SuppressWarnings("unchecked") var matrix = (List<Float>) extraBefore.get("textureMatrix:" + unit);
                var values = BufferUtils.createFloatBuffer(16); for (float value : matrix) values.put(value); values.flip();
                GL11.glLoadMatrixf(values);
            }
            GL11.glPopClientAttrib(); GL11.glPopAttrib();
            // glPopAttrib restores GL_ACTIVE_TEXTURE without updating GlStateManager's cache.
            // Force two public transitions so the following per-unit restoration addresses the
            // intended native unit even when the saved active unit differs from our last one.
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, (Integer) extraBefore.get("arrayBuffer"));
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, (Integer) extraBefore.get("packBuffer"));
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, (Integer) extraBefore.get("unpackBuffer"));
            GL13.glClientActiveTexture((Integer) extraBefore.get("clientActiveTexture"));
            GL11.glFrontFace((Integer) extraBefore.get("frontFace"));
            for (int key : PIXEL_KEYS) GL11.glPixelStorei(key, (Integer) extraBefore.get("pixel:" + key));
            state.close();
            after = CoverageState.snapshot(); extraAfter = extraSnapshot();
        }
        Map<String, Object> record() {
            if (!closed) throw new IllegalStateException("State scope still open");
            return Map.of("before", state.before(), "after", after, "extraBefore", extraBefore, "extraAfter", extraAfter,
                "restored", state.before().equals(after) && extraBefore.equals(extraAfter));
        }
        private static Map<String, Object> extraSnapshot() {
            var result = new LinkedHashMap<String, Object>();
            result.put("arrayBuffer", GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
            result.put("elementBuffer", GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
            result.put("vertexArray", GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
            result.put("packBuffer", GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            result.put("unpackBuffer", GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
            result.put("frontFace", GL11.glGetInteger(GL11.GL_FRONT_FACE));
            result.put("clientActiveTexture", GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE));
            result.put("attributeDepth", GL11.glGetInteger(GL11.GL_ATTRIB_STACK_DEPTH));
            result.put("clientAttributeDepth", GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH));
            result.put("dither", GL11.glIsEnabled(GL11.GL_DITHER));
            int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            int units = GL11.glGetInteger(GL13.GL_MAX_TEXTURE_UNITS);
            result.put("fixedTextureUnits", units);
            for (int index = 0; index < units; index++) {
                int unit = OpenGlHelper.defaultTexUnit + index;
                GlStateManager.setActiveTexture(unit);
                var enabled = new ArrayList<Boolean>();
                for (int key : new int[]{GL11.GL_TEXTURE_1D, GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_3D, GL13.GL_TEXTURE_CUBE_MAP,
                        GL11.GL_TEXTURE_GEN_S, GL11.GL_TEXTURE_GEN_T, GL11.GL_TEXTURE_GEN_R, GL11.GL_TEXTURE_GEN_Q}) {
                    enabled.add(GL11.glIsEnabled(key));
                }
                result.put("textureEnables:" + unit, List.copyOf(enabled));
            }
            for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
                GlStateManager.setActiveTexture(unit);
                result.put("textureDepth:" + unit, GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH));
                result.put("textureMatrix:" + unit, floats(GL11.GL_TEXTURE_MATRIX, 16));
                result.put("textureEnvironment:" + unit, GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
            }
            GlStateManager.setActiveTexture(active);
            for (int key : PIXEL_KEYS) result.put("pixel:" + key, GL11.glGetInteger(key));
            return Map.copyOf(result);
        }
    }
}
