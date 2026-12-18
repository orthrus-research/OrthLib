package dev.orthlib.verification.coverage.items;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.ForgeHooksClient;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Actual native draws and raw native values; the separate collector owns its own oracles. */
public final class ItemPixelChecks implements AutoCloseable {
    public static final int SIZE = 256;
    public static final int BACKGROUND = 0xff1f2b3b;
    public static final double MATRIX_TOLERANCE = 2e-6;
    private static final int[] TINTS = {0xff3791cd, 0xffd26327};
    private final CoverageContext context;
    private final Capture baseline;
    private boolean closed;

    public ItemPixelChecks(CoverageContext context) {
        this.context = Objects.requireNonNull(context);
        context.requireOwner();
        baseline = gui(new ItemStack(Blocks.STONE), null);
    }

    /** Borrowed until this helper closes. Save before closing; do not flush this image separately. */
    public Capture baseline() { requireOpen(); return baseline; }

    public Capture gui(ItemStack stack) { return gui(stack, null); }

    /** A non-null predicate admits only the explicitly injected native renderer failure. */
    public Capture gui(ItemStack stack, Predicate<Throwable> expectedFailure) {
        requireOpen();
        if (stack.isEmpty()) throw new IllegalArgumentException("Native GUI fixture requires a nonempty stack");
        var minecraft = context.minecraft;
        var renderer = minecraft.getRenderItem();
        float zBefore = renderer.zLevel;
        float zAfterNative = zBefore;
        CoverageState state = new CoverageState();
        ClientArrays arrays = new ClientArrays();
        ItemLighting lighting = new ItemLighting();
        Framebuffer target = null;
        int framebuffer = -1, texture = -1, depthBuffer = -1;
        int[] atlasBefore = null, atlasAfter = null;
        BufferedImage image = null;
        Throwable failure = null;
        boolean expected = false;
        boolean completed = false;
        try {
            state.configure(SIZE);
            target = new Framebuffer(SIZE, SIZE, true);
            framebuffer = target.framebufferObject;
            texture = target.framebufferTexture;
            depthBuffer = target.depthBuffer;
            target.setFramebufferColor(31 / 255f, 43 / 255f, 59 / 255f, 1);
            target.framebufferClear();
            target.bindFramebuffer(true);
            state.configure(SIZE);
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.loadIdentity();
            GlStateManager.ortho(0, SIZE, SIZE, 0, -10000, 10000);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.loadIdentity();
            lighting.configure();
            GlStateManager.scale(8, 8, 8);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            atlasBefore = filters();
            try {
                renderer.renderItemAndEffectIntoGUI(minecraft.player, stack, 8, 8);
                completed = true;
            } catch (Throwable thrown) {
                failure = thrown;
                expected = expectedFailure != null && expectedFailure.test(thrown);
            } finally {
                zAfterNative = renderer.zLevel;
                // Native GUI rendering has no exception finally for these borrowed values.
                renderer.zLevel = zBefore;
                minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
                if (failure != null) {
                    minecraft.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE).restoreLastBlurMipmap();
                }
                // Keep the precise caller filter state, including a valid custom atlas filter.
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, atlasBefore[0]);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, atlasBefore[1]);
                atlasAfter = filters();
            }
            image = readPixels();
        } finally {
            if (target != null) target.deleteFramebuffer();
            arrays.close();
            state.close();
            // This restores material values after CoverageState restores the caller's current color.
            lighting.close();
        }
        if (failure != null && !expected) {
            if (image != null) image.flush();
            throw new IllegalStateException("Unexpected native GUI item failure", failure);
        }
        if (image == null) throw new IllegalStateException("Native GUI readback was not produced");
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("width", SIZE);
        evidence.put("height", SIZE);
        evidence.put("foregroundPixels", foreground(image));
        evidence.put("hash", digest(image));
        evidence.put("hashEncoding", "SHA-256 of top-left row-major RGBA bytes");
        evidence.put("backgroundArgb", Integer.toUnsignedLong(BACKGROUND));
        evidence.put("completed", completed);
        evidence.put("exceptionObserved", failure != null);
        evidence.put("expectedFailureCaught", expected);
        evidence.put("exceptionType", failure == null ? "" : failure.getClass().getName());
        evidence.put("stateRestored", state.restored());
        evidence.put("clientArraysRestored", arrays.restored());
        evidence.put("lightingRestored", lighting.restored());
        evidence.put("zLevelBefore", zBefore);
        evidence.put("zLevelAfterNative", zAfterNative);
        evidence.put("zLevelRestored", Float.floatToIntBits(zBefore) == Float.floatToIntBits(renderer.zLevel));
        evidence.put("atlasFiltersBefore", atlasBefore);
        evidence.put("atlasFiltersAfter", atlasAfter);
        evidence.put("atlasFiltersRestored", Arrays.equals(atlasBefore, atlasAfter));
        evidence.put("framebufferDeleted", framebuffer >= 0 && !GL30.glIsFramebuffer(framebuffer));
        evidence.put("textureDeleted", texture >= 0 && !GL11.glIsTexture(texture));
        evidence.put("depthBufferDeleted", depthBuffer >= 0 && !GL30.glIsRenderbuffer(depthBuffer));
        evidence.put("clientArrayStateBefore", arrays.before);
        evidence.put("clientArrayStateAfter", clientArrays());
        return new Capture(image, evidence);
    }

    /** Draw the unrelated vanilla item anew after each owned fixture draw, then compare actual pixels. */
    public Capture compareNext(String caseId) {
        requireOpen();
        Capture next = gui(new ItemStack(Blocks.STONE));
        var evidence = new LinkedHashMap<>(next.evidence);
        int[] expectedPixels = baseline.image.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
        int[] actualPixels = next.image.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
        int different = 0;
        for (int i = 0; i < expectedPixels.length; i++) if (actualPixels[i] != expectedPixels[i]) different++;
        evidence.put("caseId", Objects.requireNonNull(caseId));
        evidence.put("baselineHash", baseline.evidence.get("hash"));
        evidence.put("equal", different == 0);
        evidence.put("differingPixels", different);
        return new Capture(next.image, evidence);
    }

    /** Matrix coverage supplements actual held/dropped scenes; it is not evidence of those scenes. */
    public Map<String, Object> transforms(Map<String, IBakedModel> models,
                                         BiFunction<String, TransformType, float[]> expectedMatrix) {
        requireOpen();
        var rows = new ArrayList<Map<String, Object>>();
        double maximum = 0;
        boolean returnedSame = true;
        CoverageState state = new CoverageState();
        try {
            for (String kind : ItemModels.KINDS) {
                IBakedModel model = Objects.requireNonNull(models.get(kind), kind);
                for (TransformType type : TransformType.values()) {
                    for (boolean left : new boolean[]{false, true}) {
                        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                        GlStateManager.loadIdentity();
                        IBakedModel selected = ForgeHooksClient.handleCameraTransforms(model, type, left);
                        float[] actual = floats(GL11.GL_MODELVIEW_MATRIX, 16);
                        float[] expected = expectedMatrix.apply(kind, type).clone();
                        if (expected.length != 16) throw new IllegalArgumentException("Expected 4 by 4 camera matrix");
                        if (left) {
                            // Independent diagonal reflection conjugation: flip the X row and column.
                            for (int column = 0; column < 4; column++) for (int row = 0; row < 4; row++) {
                                if ((column == 0) != (row == 0)) expected[column * 4 + row] *= -1;
                            }
                        }
                        double error = 0;
                        for (int i = 0; i < 16; i++) {
                            if (!Float.isFinite(actual[i])) throw new IllegalStateException("Non-finite native camera matrix");
                            error = Math.max(error, Math.abs((double) actual[i] - expected[i]));
                        }
                        maximum = Math.max(maximum, error);
                        returnedSame &= selected == model;
                        rows.add(Map.of("model", kind, "transform", type.name(), "ordinal", type.ordinal(),
                            "leftHand", left, "expected", expected, "actual", actual,
                            "maxError", error, "returnedSameModel", selected == model));
                    }
                }
            }
        } finally { state.close(); }
        return Map.of("rows", rows, "rowsCount", rows.size(), "maxError", maximum,
            "tolerance", MATRIX_TOLERANCE, "stateRestored", state.restored(), "returnedSameModels", returnedSame);
    }

    /** Native tint callback and LightUtil emission into a host-owned ITEM buffer, without a GL upload. */
    public Map<String, Object> tints(ItemStack facade, IBakedModel model,
                                    IntConsumer setArgb, LongSupplier callbacks) {
        requireOpen();
        if (ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) {
            throw new IllegalStateException("This exact installed profile qualifies little-endian native ITEM words");
        }
        List<BakedQuad> quads = ItemModels.quads(model);
        if (quads.isEmpty() || quads.size() > 1024) throw new IllegalStateException("Unexpected tint fixture size");
        List<int[]> source = quads.stream().map(quad -> quad.getVertexData().clone()).toList();
        for (BakedQuad quad : quads) if (!quad.hasTintIndex() || !quad.getFormat().equals(DefaultVertexFormats.ITEM)) {
            throw new IllegalStateException("Tint fixture must consist of tinted native ITEM quads");
        }
        long callbacksBefore = callbacks.getAsLong();
        boolean immutable = true, matches = true;
        var rows = new ArrayList<Map<String, Object>>();
        var vertexCounts = new ArrayList<Integer>();
        for (int argb : TINTS) {
            setArgb.accept(argb);
            long before = callbacks.getAsLong();
            BufferBuilder buffer = new BufferBuilder(Math.max(256, quads.size() * 28));
            int[] words;
            int vertices;
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
            try {
                context.minecraft.getRenderItem().renderQuads(buffer, quads, -1, facade);
                vertices = buffer.getVertexCount();
                words = buffer.getVertexState().getRawBuffer().clone();
            } finally {
                buffer.finishDrawing();
                buffer.reset();
            }
            int expectedAbgr = (argb & 0xff00ff00) | ((argb >>> 16) & 0xff) | ((argb & 0xff) << 16);
            boolean colorsMatch = vertices == quads.size() * 4 && words.length == vertices * 7;
            var colors = new ArrayList<Long>(vertices);
            for (int vertex = 0; vertex < vertices; vertex++) {
                int color = words[vertex * 7 + 3];
                colors.add(Integer.toUnsignedLong(color));
                colorsMatch &= color == expectedAbgr;
            }
            boolean unchanged = true;
            for (int i = 0; i < quads.size(); i++) unchanged &= Arrays.equals(source.get(i), quads.get(i).getVertexData());
            immutable &= unchanged;
            matches &= colorsMatch;
            vertexCounts.add(vertices);
            rows.add(Map.of("logicalArgb", Integer.toUnsignedLong(argb),
                "expectedAbgr", Integer.toUnsignedLong(expectedAbgr), "actualColorWords", colors,
                "vertices", vertices, "callbacksDelta", callbacks.getAsLong() - before,
                "colorsMatch", colorsMatch, "quadUnchanged", unchanged));
        }
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("rows", rows);
        evidence.put("callbacksDelta", callbacks.getAsLong() - callbacksBefore);
        evidence.put("quadUnchanged", immutable);
        evidence.put("vertexCounts", vertexCounts);
        evidence.put("allColorsMatch", matches);
        evidence.put("sourceQuadCount", quads.size());
        evidence.put("format", "ITEM");
        evidence.put("byteOrder", "LITTLE_ENDIAN");
        evidence.put("sourceRawBefore", source);
        evidence.put("sourceRawAfter", quads.stream().map(quad -> quad.getVertexData().clone()).toList());
        return Map.copyOf(evidence);
    }

    @Override public void close() {
        context.requireOwner();
        if (!closed) { closed = true; baseline.close(); }
    }

    private void requireOpen() {
        context.requireOwner();
        if (closed) throw new IllegalStateException("Item readback helper is closed");
    }

    public static final class Capture implements AutoCloseable {
        private final BufferedImage image;
        private final Map<String, Object> evidence;
        private Capture(BufferedImage image, Map<String, Object> evidence) {
            this.image = image;
            this.evidence = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
        }
        public BufferedImage image() { return image; }
        public Map<String, Object> evidence() { return evidence; }
        @Override public void close() { image.flush(); }
    }

    static int[] filters() {
        return new int[]{GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER),
            GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER)};
    }

    private static BufferedImage readPixels() {
        var values = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, values);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int at = (y * SIZE + x) * 4;
            int r = Byte.toUnsignedInt(values.get(at)), g = Byte.toUnsignedInt(values.get(at + 1));
            int b = Byte.toUnsignedInt(values.get(at + 2)), a = Byte.toUnsignedInt(values.get(at + 3));
            image.setRGB(x, SIZE - 1 - y, a << 24 | r << 16 | g << 8 | b);
        }
        return image;
    }

    private static int foreground(BufferedImage image) {
        int result = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int argb = image.getRGB(x, y);
            if (Math.abs(((argb >>> 16) & 255) - 31) > 1 || Math.abs(((argb >>> 8) & 255) - 43) > 1
                || Math.abs((argb & 255) - 59) > 1) result++;
        }
        return result;
    }

    private static String digest(BufferedImage image) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int argb = image.getRGB(x, y);
                digest.update((byte) (argb >>> 16)); digest.update((byte) (argb >>> 8));
                digest.update((byte) argb); digest.update((byte) (argb >>> 24));
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static float[] floats(int parameter, int count) {
        var buffer = BufferUtils.createFloatBuffer(count);
        GL11.glGetFloatv(parameter, buffer);
        float[] result = new float[count]; buffer.get(result); return result;
    }

    /** Compatibility-profile client attributes preserve native uploader pointers as well as enables. */
    private static final class ClientArrays implements AutoCloseable {
        private final Map<String, Object> before = clientArrays();
        private boolean closed;
        ClientArrays() { GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT); }
        @Override public void close() { if (!closed) { closed = true; GL11.glPopClientAttrib(); } }
        boolean restored() { return before.equals(clientArrays()); }
    }

    static Map<String, Object> clientArrays() {
        var result = new LinkedHashMap<String, Object>();
        int active = GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE);
        result.put("activeTexture", active);
        result.put("arrayBuffer", GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
        result.put("elementBuffer", GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING));
        result.put("clientStackDepth", GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH));
        for (int value : new int[]{GL11.GL_VERTEX_ARRAY_POINTER, GL11.GL_NORMAL_ARRAY_POINTER, GL11.GL_COLOR_ARRAY_POINTER}) {
            result.put("pointer:" + value, GL11.glGetPointer(value));
        }
        for (int value : new int[]{GL15.GL_VERTEX_ARRAY_BUFFER_BINDING, GL15.GL_NORMAL_ARRAY_BUFFER_BINDING,
                GL15.GL_COLOR_ARRAY_BUFFER_BINDING}) result.put("pointerBuffer:" + value, GL11.glGetInteger(value));
        for (int value : new int[]{GL11.GL_VERTEX_ARRAY, GL11.GL_NORMAL_ARRAY, GL11.GL_COLOR_ARRAY}) {
            result.put("enabled:" + value, GL11.glIsEnabled(value));
        }
        for (int value : new int[]{GL11.GL_VERTEX_ARRAY_SIZE, GL11.GL_VERTEX_ARRAY_TYPE, GL11.GL_VERTEX_ARRAY_STRIDE,
                GL11.GL_COLOR_ARRAY_SIZE, GL11.GL_COLOR_ARRAY_TYPE, GL11.GL_COLOR_ARRAY_STRIDE,
                GL11.GL_NORMAL_ARRAY_TYPE, GL11.GL_NORMAL_ARRAY_STRIDE}) result.put("layout:" + value, GL11.glGetInteger(value));
        for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
            OpenGlHelper.setClientActiveTexture(unit);
            result.put("textureEnabled:" + unit, GL11.glIsEnabled(GL11.GL_TEXTURE_COORD_ARRAY));
            result.put("textureSize:" + unit, GL11.glGetInteger(GL11.GL_TEXTURE_COORD_ARRAY_SIZE));
            result.put("textureType:" + unit, GL11.glGetInteger(GL11.GL_TEXTURE_COORD_ARRAY_TYPE));
            result.put("textureStride:" + unit, GL11.glGetInteger(GL11.GL_TEXTURE_COORD_ARRAY_STRIDE));
            result.put("texturePointer:" + unit, GL11.glGetPointer(GL11.GL_TEXTURE_COORD_ARRAY_POINTER));
            result.put("texturePointerBuffer:" + unit, GL11.glGetInteger(GL15.GL_TEXTURE_COORD_ARRAY_BUFFER_BINDING));
        }
        OpenGlHelper.setClientActiveTexture(active);
        return Map.copyOf(result);
    }
}
