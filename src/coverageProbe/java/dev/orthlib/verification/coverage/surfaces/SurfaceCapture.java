package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** Native readback utility confined to this disposable verification scene. */
public final class SurfaceCapture {
    public static final int BACKGROUND = 0xff1f2b3b;
    public static final Projection UNIT_BLOCK = new Projection(-.7, .7, -.7, .7);
    private SurfaceCapture() { }
    public record Result(BufferedImage image, int vertices, int[] packed, boolean restored, int foreground) { }
    /** Explicit verification camera; affects only projection, never submitted native vertex data. */
    public record Projection(double left, double right, double bottom, double top) {
        public Projection {
            if (!Double.isFinite(left) || !Double.isFinite(right) || !Double.isFinite(bottom) || !Double.isFinite(top)
                    || !(right > left) || !(top > bottom)) throw new IllegalArgumentException("Invalid surface capture projection");
        }
        public double[] bounds() { return new double[]{left, right, bottom, top}; }
    }

    public static Result model(CoverageContext context, IBakedModel model, IBlockState state,
                               BlockPos position, EnumFacing view, int size) throws Exception {
        return model(context, model, state, position, view, size, false);
    }

    public static Result model(CoverageContext context, IBakedModel model, IBlockState state,
                               BlockPos position, EnumFacing view, int size, boolean damage) throws Exception {
        return capture(context, model, null, state, position, view, size, damage, context.minecraft.world, UNIT_BLOCK);
    }

    public static Result model(CoverageContext context, IBakedModel model, IBlockState state,
                               BlockPos position, EnumFacing view, int size, IBlockAccess access) throws Exception {
        return capture(context, model, null, state, position, view, size, false, access, UNIT_BLOCK);
    }

    public static Result model(CoverageContext context, IBakedModel model, IBlockState state,
                               BlockPos position, EnumFacing view, int size, IBlockAccess access, Projection projection) throws Exception {
        return capture(context, model, null, state, position, view, size, false, access, java.util.Objects.requireNonNull(projection));
    }

    public static Result composition(CoverageContext context, IBakedModel base, IBakedModel overlay,
                                     IBlockState state, BlockPos position, EnumFacing view, int size) throws Exception {
        return capture(context, base, overlay, state, position, view, size, false, context.minecraft.world, UNIT_BLOCK);
    }

    private static Result capture(CoverageContext context, IBakedModel model, IBakedModel overlay,
                                  IBlockState state, BlockPos position, EnumFacing view, int size, boolean damage,
                                  IBlockAccess access, Projection projection) throws Exception {
        context.requireOwner();
        CoverageState guard = new CoverageState();
        ExtraState extra = new ExtraState();
        Framebuffer target = null;
        BufferBuilder buffer = new BufferBuilder(131072);
        boolean begun = false;
        BufferedImage image;
        int vertices;
        int[] packed;
        int framebuffer = 0, texture = 0, depth = 0;
        try {
            guard.configure(size);
            target = new Framebuffer(size, size, true);
            framebuffer = target.framebufferObject; texture = target.framebufferTexture;
            depth = target.depthBuffer;
            target.setFramebufferColor(31 / 255F, 43 / 255F, 59 / 255F, 1);
            target.framebufferClear(); target.bindFramebuffer(true);
            guard.configure(size);
            // The default frames a unit block. Any diagnostic framing is explicitly supplied and recorded by its caller.
            GlStateManager.matrixMode(GL11.GL_PROJECTION); GlStateManager.loadIdentity();
            GlStateManager.ortho(projection.left(), projection.right(), projection.bottom(), projection.top(), -10, 10);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW); GlStateManager.loadIdentity();
            switch (view) {
                case NORTH -> GlStateManager.rotate(180, 0, 1, 0);
                case SOUTH -> { }
                case WEST -> GlStateManager.rotate(90, 0, 1, 0);
                case EAST -> GlStateManager.rotate(-90, 0, 1, 0);
                case UP -> GlStateManager.rotate(90, 1, 0, 0);
                case DOWN -> GlStateManager.rotate(-90, 1, 0, 0);
            }
            GlStateManager.translate(-.5, -.5, -.5);
            context.minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            if (damage) {
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO);
                GlStateManager.enablePolygonOffset(); GlStateManager.doPolygonOffset(-3, -3);
            }
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
            buffer.setTranslation(-position.getX(), -position.getY(), -position.getZ());
            var renderer = context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer();
            if (model.isAmbientOcclusion()) renderer.renderModelSmooth(access, model, state, position, buffer, false, 19L);
            else renderer.renderModelFlat(access, model, state, position, buffer, false, 19L);
            vertices = buffer.getVertexCount(); packed = buffer.getVertexState().getRawBuffer().clone();
            buffer.finishDrawing(); begun = false;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY);
            GL11.glDisableClientState(GL11.GL_INDEX_ARRAY);
            GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
            new WorldVertexBufferUploader().draw(buffer);
            if (overlay != null) {
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR, GL11.GL_ONE, GL11.GL_ZERO);
                GlStateManager.enablePolygonOffset(); GlStateManager.doPolygonOffset(-3, -3);
                buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
                buffer.setTranslation(-position.getX(), -position.getY(), -position.getZ());
                if (overlay.isAmbientOcclusion()) renderer.renderModelSmooth(access, overlay, state, position, buffer, false, 19L);
                else renderer.renderModelFlat(access, overlay, state, position, buffer, false, 19L);
                vertices = buffer.getVertexCount(); packed = buffer.getVertexState().getRawBuffer().clone();
                buffer.finishDrawing(); begun = false;
                new WorldVertexBufferUploader().draw(buffer);
            }
            image = read(size);
        } finally {
            if (begun) buffer.finishDrawing();
            buffer.reset(); buffer.setTranslation(0, 0, 0);
            if (target != null) target.deleteFramebuffer();
            extra.close(); guard.close();
        }
        boolean restored = extra.restored() && guard.restored()
                && !GL30.glIsFramebuffer(framebuffer) && !GL11.glIsTexture(texture) && !GL30.glIsRenderbuffer(depth);
        int foreground = 0;
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) if (image.getRGB(x, y) != BACKGROUND) foreground++;
        return new Result(image, vertices, packed, restored, foreground);
    }

    /** Extra state touched by native block upload and the public damage path. */
    public static final class ExtraState implements AutoCloseable {
        private final int array = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        private final int element = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);
        private final boolean polygon = GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
        private final float factor = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR);
        private final float units = GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS);
        private final Map<String, Object> before = snapshot();
        private boolean closed;
        public ExtraState() { GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT); }
        @Override public void close() {
            if (closed) return;
            GL11.glPopClientAttrib();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, array);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, element);
            GlStateManager.doPolygonOffset(factor, units);
            if (polygon) GlStateManager.enablePolygonOffset(); else GlStateManager.disablePolygonOffset();
            closed = true;
        }
        public boolean restored() {
            return closed && GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == array
                    && GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING) == element
                    && GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL) == polygon
                    && Float.compare(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR), factor) == 0
                    && Float.compare(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS), units) == 0
                    && before.equals(snapshot());
        }
        public static Map<String, Object> snapshot() {
            Map<String, Object> result = new LinkedHashMap<>();
            for (int key : new int[]{GL15.GL_ARRAY_BUFFER_BINDING, GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING,
                    GL13.GL_CLIENT_ACTIVE_TEXTURE, GL11.GL_CLIENT_ATTRIB_STACK_DEPTH}) result.put("integer:" + key, GL11.glGetInteger(key));
            for (int key : new int[]{GL11.GL_VERTEX_ARRAY, GL11.GL_NORMAL_ARRAY, GL11.GL_COLOR_ARRAY,
                    GL11.GL_INDEX_ARRAY, GL11.GL_EDGE_FLAG_ARRAY, GL11.GL_POLYGON_OFFSET_FILL}) result.put("enabled:" + key, GL11.glIsEnabled(key));
            result.put("polygonFactor", GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR));
            result.put("polygonUnits", GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS));
            int active = GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE);
            for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit}) {
                GL13.glClientActiveTexture(unit); result.put("textureArray:" + unit, GL11.glIsEnabled(GL11.GL_TEXTURE_COORD_ARRAY));
            }
            GL13.glClientActiveTexture(active);
            return Map.copyOf(result);
        }
    }

    private static BufferedImage read(int size) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(size * size * 4);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, size, size, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            int p = (y * size + x) * 4;
            result.setRGB(x, size - y - 1, (pixels.get(p + 3) & 255) << 24 | (pixels.get(p) & 255) << 16
                    | (pixels.get(p + 1) & 255) << 8 | pixels.get(p + 2) & 255);
        }
        return result;
    }

    public static void tile(BufferedImage sheet, BufferedImage image, int index, int columns) {
        int x = index % columns * image.getWidth(), y = index / columns * image.getHeight();
        sheet.setRGB(x, y, image.getWidth(), image.getHeight(), image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()), 0, image.getWidth());
    }

    /** SHA-256 of row-major RGBA bytes, independent of PNG encoder details. */
    public static String pixelHash(BufferedImage image) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int value = image.getRGB(x, y);
            digest.update((byte) (value >>> 16)); digest.update((byte) (value >>> 8));
            digest.update((byte) value); digest.update((byte) (value >>> 24));
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
