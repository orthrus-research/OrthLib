package dev.orthlib.verification.coverage.surfaces.transparency;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.VboRenderList;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Draws the actual uploaded native layer VBOs. No fixture vertex stream is submitted here. */
final class NativeTransparencyImage {
    static final int SIZE = 192;

    static Map<String, Object> record(CoverageContext context, SortedRenderChunk chunk,
            SortedRenderChunk.Attempt attempt, BlockPos block, String id, boolean north) throws Exception {
        int[] cpu = chunk.getCompiledChunk().getState().getRawBuffer().clone();
        int[] gpu = gpuWords(chunk, BlockRenderLayer.TRANSLUCENT);
        var centroids = new ArrayList<List<Double>>();
        var distances = new ArrayList<Double>();
        var rgba = new ArrayList<List<Integer>>();
        BlockPos origin = chunk.getPosition();
        for (int base = 0; base < cpu.length; base += 28) {
            double x = 0, y = 0, z = 0;
            for (int vertex = 0; vertex < 4; vertex++) {
                int offset = base + vertex * 7;
                x += Float.intBitsToFloat(cpu[offset]);
                y += Float.intBitsToFloat(cpu[offset + 1]);
                z += Float.intBitsToFloat(cpu[offset + 2]);
            }
            x /= 4; y /= 4; z /= 4;
            centroids.add(List.of(x, y, z));
            double dx = x + origin.getX() - attempt.cameraX;
            double dy = y + origin.getY() - attempt.cameraY;
            double dz = z + origin.getZ() - attempt.cameraZ;
            distances.add(dx * dx + dy * dy + dz * dz);
            int color = cpu[base + 3];
            rgba.add(List.of(color & 255, (color >>> 8) & 255, (color >>> 16) & 255, (color >>> 24) & 255));
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("id", id);
        result.put("request", attempt.id);
        result.put("generation", attempt.generation);
        result.put("camera", List.of(attempt.cameraX, attempt.cameraY, attempt.cameraZ));
        result.put("chunkOrigin", position(origin));
        result.put("blockPosition", position(block));
        result.put("vertexCount", chunk.getCompiledChunk().getState().getVertexCount());
        result.put("cpuWords", cpu);
        result.put("gpuWords", gpu);
        result.put("quadCentroids", centroids);
        result.put("quadDistanceSquared", distances);
        result.put("rgbaByQuad", rgba);
        result.put("cpuGpuEqual", Arrays.equals(cpu, gpu));
        result.putAll(draw(context, chunk, block, id, north));
        return result;
    }

    static boolean sorted(Map<String, Object> frame) {
        @SuppressWarnings("unchecked") var distances = (List<Double>) frame.get("quadDistanceSquared");
        if (distances.size() != 8) return false;
        for (int index = 1; index < distances.size(); index++) {
            // BufferBuilder sorts float distance. Permit only float roundoff, never a quad reorder.
            if (distances.get(index) > distances.get(index - 1) + .0001) return false;
        }
        return true;
    }

    static boolean colors(Map<String, Object> frame) {
        int[] words = (int[]) frame.get("cpuWords");
        if (words.length != 224 || ((Number) frame.get("vertexCount")).intValue() != 32) return false;
        int red = 0, blue = 0;
        for (int vertex = 0; vertex < 32; vertex++) {
            int color = words[vertex * 7 + 3];
            if (color == 0x800000ff) red++;
            else if (color == 0x80ff0000) blue++;
            else return false;
        }
        return red == 24 && blue == 8;
    }

    static boolean pixels(Map<String, Object> frame, boolean north) {
        @SuppressWarnings("unchecked") var pixels = (Map<String, List<Integer>>) frame.get("pixels");
        return near(pixels.get("center"), north ? new int[]{128, 63, 64, 255} : new int[]{64, 63, 128, 255}, 2)
            && near(pixels.get("cutout"), new int[]{255, 255, 0, 255}, 1)
            && near(pixels.get("outside"), new int[]{16, 32, 48, 255}, 1);
    }

    private static boolean near(List<Integer> actual, int[] expected, int tolerance) {
        for (int channel = 0; channel < 4; channel++) {
            if (Math.abs(actual.get(channel) - expected[channel]) > tolerance) return false;
        }
        return true;
    }

    static int[] gpuWords(RenderChunk chunk, BlockRenderLayer layer) {
        if (ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) throw new IllegalStateException("Receipt format requires little endian native words");
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            chunk.getVertexBufferByLayer(layer.ordinal()).bindBuffer();
            int size = GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
            if (size < 0 || size > 4 * 1024 * 1024 || size % 4 != 0) throw new IllegalStateException("Native VBO bound");
            var bytes = BufferUtils.createByteBuffer(size).order(ByteOrder.LITTLE_ENDIAN);
            GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, bytes);
            int[] result = new int[size / 4];
            bytes.asIntBuffer().get(result);
            return result;
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private static Map<String, Object> draw(CoverageContext context, RenderChunk chunk, BlockPos block,
            String id, boolean north) throws Exception {
        int arrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int clientTexture = GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE);
        int clientDepth = GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH);
        int frontFace = GL11.glGetInteger(GL11.GL_FRONT_FACE);
        var state = new CoverageState();
        Framebuffer framebuffer = null;
        BufferedImage image = null;
        int textureId = 0, framebufferId = 0, depthId = 0;
        var result = new LinkedHashMap<String, Object>();
        GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        try {
            state.configure(SIZE);
            framebuffer = new Framebuffer(SIZE, SIZE, true);
            textureId = framebuffer.framebufferTexture;
            framebufferId = framebuffer.framebufferObject;
            depthId = framebuffer.depthBuffer;
            framebuffer.setFramebufferColor(16 / 255F, 32 / 255F, 48 / 255F, 1);
            framebuffer.framebufferClear();
            framebuffer.bindFramebuffer(true);
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.loadIdentity();
            GlStateManager.ortho(-.6, .6, -.6, .6, -10, 10);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.loadIdentity();
            if (north) GlStateManager.rotate(180, 0, 1, 0);
            GlStateManager.enableCull();
            GlStateManager.cullFace(GlStateManager.CullFace.BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            context.minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            // VboRenderList replaces only these scene's position/color/two-UV pointers.
            // Unrelated legacy client arrays must not fetch a caller's stale buffer data.
            GL11.glDisableClientState(GL11.GL_NORMAL_ARRAY);
            GL11.glDisableClientState(GL11.GL_INDEX_ARRAY);
            GL11.glDisableClientState(GL11.GL_EDGE_FLAG_ARRAY);
            GL11.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            GL11.glEnableClientState(GL11.GL_COLOR_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            var renderer = new VboRenderList();
            renderer.initialize(block.getX() + .5, block.getY() + .5, block.getZ() + .5);
            for (BlockRenderLayer layer : List.of(BlockRenderLayer.SOLID, BlockRenderLayer.CUTOUT, BlockRenderLayer.TRANSLUCENT)) {
                if (layer == BlockRenderLayer.TRANSLUCENT) {
                    GlStateManager.enableBlend();
                    GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                        GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    GlStateManager.depthMask(false);
                } else {
                    GlStateManager.disableBlend();
                    GlStateManager.depthMask(true);
                }
                GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
                renderer.addRenderChunk(chunk, layer);
                renderer.renderChunkLayer(layer);
            }
            var pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int at = ((SIZE - 1 - y) * SIZE + x) * 4;
                int r = pixels.get(at) & 255, g = pixels.get(at + 1) & 255;
                int b = pixels.get(at + 2) & 255, a = pixels.get(at + 3) & 255;
                image.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
            }
            int cutoutX = north ? 166 : 26;
            result.put("pixels", Map.of("center", color(image, 96, 96), "cutout", color(image, cutoutX, 96),
                "outside", color(image, 4, 4)));
            result.put("sampleCoordinates", Map.of("center", List.of(96, 96), "cutout", List.of(cutoutX, 96),
                "outside", List.of(4, 4)));
            result.put("coordinateConvention", "top-left PNG pixels");
            String capture = "transparency_" + id;
            context.saveImage(capture, image);
            result.put("capture", "screenshots/surfaces-" + capture + ".png");
            result.put("framebufferId", framebufferId);
            result.put("framebufferTextureId", textureId);
            result.put("framebufferDepthId", depthId);
        } finally {
            if (image != null) image.flush();
            if (framebuffer != null) framebuffer.deleteFramebuffer();
            GL11.glPopClientAttrib();
            OpenGlHelper.setClientActiveTexture(clientTexture);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            GL11.glFrontFace(frontFace);
            state.close();
        }
        boolean depthDeleted = depthId > 0 && !GL30.glIsRenderbuffer(depthId);
        result.put("framebufferDepthDeleted", depthDeleted);
        result.put("framebufferDeleted", !GL30.glIsFramebuffer(framebufferId) && !GL11.glIsTexture(textureId) && depthDeleted);
        result.put("stateRestored", state.restored()
            && GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING) == arrayBuffer
            && GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE) == clientTexture
            && GL11.glGetInteger(GL11.GL_CLIENT_ATTRIB_STACK_DEPTH) == clientDepth
            && GL11.glGetInteger(GL11.GL_FRONT_FACE) == frontFace);
        result.put("glError", GL11.glGetError());
        return result;
    }

    private static List<Integer> color(BufferedImage image, int x, int y) {
        int color = image.getRGB(x, y);
        return List.of((color >>> 16) & 255, (color >>> 8) & 255, color & 255, (color >>> 24) & 255);
    }

    static List<Integer> position(BlockPos position) { return List.of(position.getX(), position.getY(), position.getZ()); }
}
