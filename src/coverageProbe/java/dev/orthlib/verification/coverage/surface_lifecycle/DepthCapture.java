package dev.orthlib.verification.coverage.surface_lifecycle;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import dev.orthlib.verification.coverage.surfaces.SurfaceCapture;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Native BLOCK rasterization with explicit depth and independently described winner regions. */
final class DepthCapture {
    static final int SIZE = 128;
    private static final String[] SAMPLE_NAMES = {"base", "frame", "border", "cap_over_border", "cap_over_frame", "border_over_frame", "outside"};
    private static final double[][] SAMPLE_POINTS = {{.25,.25},{.0625,.25},{.5,.25},{.5,.5},{.0625,.5},{.5,.0625},{-.05,.5}};
    private DepthCapture() { }

    static Map<String, Object> capture(CoverageContext context, LifecycleModels.Generation generation, IBlockState state,
                                        BlockPos position, String phase, boolean nearFirst, int spriteIdentity) throws Exception {
        context.requireOwner();
        String id = "depth_" + phase + "_" + (nearFirst ? "near_first" : "far_first");
        int[] order = nearFirst ? new int[]{3,2,1,0} : new int[]{0,1,2,3};
        Map<String, Object> row = new LinkedHashMap<>();
        List<Map<String, Object>> sources = new ArrayList<>();
        for (int index : order) {
            var model = generation.parts().get(index).borrowModel(generation.atlas());
            sources.add(Map.of("part", LifecycleModels.PARTS.get(index), "argb", LifecycleModels.COLORS[index],
                    "rectangles", LifecycleModels.RECTANGLES.get(index),
                    "source_words", model.getQuads(state, null, 61).stream().map(q -> q.getVertexData().clone()).toList()));
        }
        CoverageState guard = new CoverageState();
        Map<String, Object> extraBefore = SurfaceCapture.ExtraState.snapshot();
        SurfaceCapture.ExtraState extra = new SurfaceCapture.ExtraState();
        Framebuffer target = null;
        BufferBuilder buffer = new BufferBuilder(8192);
        boolean begun = false;
        BufferedImage image = null;
        int framebuffer = 0, texture = 0, depthBuffer = 0;
        int vertices = 0;
        int[] emitted = new int[0];
        float[] depth = new float[SIZE * SIZE];
        try {
            guard.configure(SIZE);
            target = new Framebuffer(SIZE, SIZE, true);
            framebuffer = target.framebufferObject; texture = target.framebufferTexture; depthBuffer = target.depthBuffer;
            target.setFramebufferColor(31 / 255F, 43 / 255F, 59 / 255F, 1);
            target.framebufferClear(); target.bindFramebuffer(true); guard.configure(SIZE);
            GlStateManager.clearDepth(1); GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GlStateManager.matrixMode(GL11.GL_PROJECTION); GlStateManager.loadIdentity();
            GlStateManager.ortho(-.1, 1.1, -.1, 1.1, -10, 10);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW); GlStateManager.loadIdentity(); GlStateManager.scale(1, 1, -1);
            context.minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK); begun = true;
            buffer.setTranslation(-position.getX(), -position.getY(), -position.getZ());
            var renderer = context.minecraft.getBlockRendererDispatcher().getBlockModelRenderer();
            for (int index : order) renderer.renderModelFlat(context.minecraft.world, generation.parts().get(index).borrowModel(generation.atlas()),
                    state, position, buffer, false, 61);
            vertices = buffer.getVertexCount(); emitted = buffer.getVertexState().getRawBuffer().clone();
            buffer.finishDrawing(); begun = false;
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY); GL11.glDisableClientState(GL11.GL_INDEX_ARRAY); GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
            new WorldVertexBufferUploader().draw(buffer);
            var rgba = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
            var nativeDepth = BufferUtils.createFloatBuffer(SIZE * SIZE);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
            GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, nativeDepth);
            image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int at = ((SIZE - y - 1) * SIZE + x), p = at * 4;
                image.setRGB(x, y, (rgba.get(p + 3) & 255) << 24 | (rgba.get(p) & 255) << 16 | (rgba.get(p + 1) & 255) << 8 | rgba.get(p + 2) & 255);
                depth[y * SIZE + x] = nativeDepth.get(at);
            }
            context.saveImage(id, image);
            row.put("pixel_sha256", SurfaceCapture.pixelHash(image));
            List<Map<String, Object>> samples = new ArrayList<>();
            for (int sample = 0; sample < SAMPLE_NAMES.length; sample++) {
                double[] point = SAMPLE_POINTS[sample];
                int cx = (int) Math.floor((point[0] + .1) / 1.2 * SIZE), cy = SIZE - 1 - (int) Math.floor((point[1] + .1) / 1.2 * SIZE);
                List<int[]> colors = new ArrayList<>(); List<Float> distances = new ArrayList<>();
                for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
                    int value = image.getRGB(x, y);
                    colors.add(new int[]{value >>> 16 & 255, value >>> 8 & 255, value & 255, value >>> 24});
                    distances.add(depth[y * SIZE + x]);
                }
                samples.add(Map.of("name", SAMPLE_NAMES[sample], "point", point, "coordinate", new int[]{cx,cy}, "rgba", colors, "depth", distances));
            }
            row.put("samples", samples);
        } finally {
            try { if (begun) buffer.finishDrawing(); }
            finally {
                try { buffer.reset(); buffer.setTranslation(0,0,0); }
                finally {
                    try { if (image != null) image.flush(); }
                    finally {
                        try { if (target != null) target.deleteFramebuffer(); }
                        finally { try { extra.close(); } finally { guard.close(); } }
                    }
                }
            }
        }
        row.put("id", id); row.put("generation", generation.number()); row.put("sprite_identity", spriteIdentity);
        row.put("sprite_name", generation.sprite().getIconName()); row.put("sprite_bounds", spriteBounds(generation.sprite()));
        row.put("order", java.util.Arrays.stream(order).mapToObj(LifecycleModels.PARTS::get).toList());
        row.put("sources", sources); row.put("vertices", vertices); row.put("emitted_words", emitted);
        row.put("depth", depth); row.put("capture", id); row.put("size", SIZE);
        row.put("framebuffer", framebuffer); row.put("texture", texture); row.put("depth_buffer", depthBuffer);
        row.put("framebuffer_deleted", !GL30.glIsFramebuffer(framebuffer)); row.put("texture_deleted", !GL11.glIsTexture(texture)); row.put("depth_deleted", !GL30.glIsRenderbuffer(depthBuffer));
        row.put("state_before", guard.before()); row.put("state_after", CoverageState.snapshot());
        row.put("extra_before", extraBefore); row.put("extra_after", SurfaceCapture.ExtraState.snapshot());
        row.put("state_restored", guard.restored() && extra.restored());
        return row;
    }
    static double[] spriteBounds(net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
        return new double[]{sprite.getMinU(), sprite.getMaxU(), sprite.getMinV(), sprite.getMaxV()};
    }
}
