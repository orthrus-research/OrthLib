package dev.orthlib.verification.render;

import dev.orthlib.verification.platform.PlatformClientExtension;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Native rendering seam experiment; its host, views, geometry and images are fixture-owned. */
public final class RenderSeamExtension implements PlatformClientExtension {
    private static final int SIZE = 192;
    private static final int MAX_VERTICES = 4096;
    private static final int CLEAR = 0xFF1F2B3B;

    @Override public String name() { return "rendering"; }

    @Override public void run(Minecraft minecraft, CheckSink checks, Path output) throws Exception {
        checks.check("rendering_context", minecraft.isCallingFromMinecraftThread() && OpenGlHelper.isFramebufferEnabled(),
            "Rendering fixture owns the current client thread and borrows the loader's framebuffer-capable context");
        checks.check("rendering_entry_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR,
            "No pre-existing GL error is silently attributed to the fixture");
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBakedModel model = minecraft.getBlockRendererDispatcher().getModelForState(stone);
        checks.check("rendering_native_model", model.isAmbientOcclusion() && !model.isBuiltInRenderer(),
            "The native baked stone model exposes the ordinary lit block seam");

        Map<String, Object> emissionState = RenderHostState.snapshot();
        Emission flat = emit(minecraft, model, stone, BlockPos.ORIGIN, false);
        Emission smooth = emit(minecraft, model, stone, BlockPos.ORIGIN, true);
        BlockPos translatedOrigin = new BlockPos(-17, -3, 31);
        Emission translated = emit(minecraft, model, stone, translatedOrigin, true);
        checks.check("rendering_borrowed_buffer", flat.vertices() == 24 && smooth.vertices() == 24
                && translated.vertices() == 24 && flat.ownerFinished() && smooth.ownerFinished() && translated.ownerFinished(),
            "Native emission adds six complete faces; only the host starts and finishes each borrowed buffer");
        checks.check("rendering_vertex_attributes", valid(smooth) && valid(flat),
            "Native BLOCK positions and UVs are finite, alpha is opaque, and packed lightmap channels are bounded");
        checks.check("rendering_negative_translation", translated(smooth, translated, translatedOrigin),
            "Negative-world translation changes only XYZ by the requested exact offset");
        checks.check("rendering_ao_effect", colorsDiffer(flat, smooth),
            "The asymmetric finite neighborhood produces an observable native smooth-lighting color change");
        checks.check("rendering_view_bounds", flat.view().reads() > 0 && smooth.view().reads() > flat.view().reads(),
            "Flat and smooth paths use the instrumented finite view; every provider read is counted and radius/budget checked");
        checks.check("rendering_cpu_state_unchanged", emissionState.equals(RenderHostState.snapshot()),
            "Native CPU model emission leaves the documented GL state set unchanged");
        checks.observed("renderingEmission", Map.of("flat", flat.summary(), "smooth", smooth.summary(),
            "translated", translated.summary(), "nativeBlockFormatHasNormals", DefaultVertexFormats.BLOCK.hasNormal(),
            "normalScope", "BLOCK uses face/model lighting metadata; per-vertex normal coverage remains R2/R3"));

        var atlas = minecraft.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        int atlasId = atlas.getGlTextureId();
        var state = new RenderHostState();
        BufferedImage blockImage = null;
        BufferedImage itemImage = null;
        BufferedImage damageImage = null;
        BufferedImage coverImage = null;
        try {
            blockImage = render(minecraft, state, () -> {
                blockPose();
                draw(emit(minecraft, model, stone, BlockPos.ORIGIN, true));
            });
            checks.check("rendering_block_pixels", foreground(blockImage) > 256,
                "Native lit block vertices produce a visible framebuffer region");

            itemImage = render(minecraft, state, () -> {
                minecraft.getRenderItem().renderItem(new ItemStack(Blocks.STONE), ItemCameraTransforms.TransformType.GUI);
            });
            checks.check("rendering_item_pixels", foreground(itemImage) > 256,
                "The native item renderer applies the GUI item transform and draws its borrowed model/atlas");

            var damageSprite = minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/destroy_stage_5");
            checks.check("rendering_damage_sprite", damageSprite != minecraft.getTextureMapBlocks().getMissingSprite(),
                "The selected native damage-overlay sprite is present in the current atlas generation");
            IBakedModel damage = new SimpleBakedModel.Builder(stone, model, damageSprite, BlockPos.ORIGIN).makeBakedModel();
            Emission damaged = emit(minecraft, damage, stone, BlockPos.ORIGIN, true);
            checks.check("rendering_damage_geometry", damaged.vertices() == smooth.vertices() && valid(damaged),
                "Native damage retexturing preserves complete geometry and valid packed attributes");
            damageImage = render(minecraft, state, () -> {
                blockPose();
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
                draw(emit(minecraft, damage, stone, BlockPos.ORIGIN, true));
            });
            checks.check("rendering_damage_pixels", foreground(damageImage) > 64 && differing(blockImage, damageImage) > 128,
                "The actual damage atlas changes the rendered block output");

            coverImage = render(minecraft, state, RenderSeamExtension::coverLayers);
            int cover = coverImage.getRGB(SIZE / 2, SIZE / 2);
            int outside = coverImage.getRGB(SIZE / 8, SIZE / 8);
            checks.check("rendering_translucent_cover", closeRgb(outside, 51, 102, 153)
                    && closeRgb(cover, mix(51, 204), mix(102, 51), mix(153, 0)),
                "Caller-ordered native color vertices apply SRC_ALPHA blending only inside the cover footprint");
            checks.observed("renderingPixels", Map.of("blockForeground", foreground(blockImage),
                "itemForeground", foreground(itemImage), "damageForeground", foreground(damageImage),
                "damageDifference", differing(blockImage, damageImage), "coverCenterArgb", cover,
                "coverOutsideArgb", outside, "blendChannelTolerance", 2));

            capture(output, checks, "rendering-block.png", blockImage);
            capture(output, checks, "rendering-item.png", itemImage);
            capture(output, checks, "rendering-damage.png", damageImage);
            capture(output, checks, "rendering-cover.png", coverImage);
            checks.check("rendering_borrowed_atlas_alive", GL11.glIsTexture(atlasId),
                "The fixture never closes the borrowed native atlas");
            checks.check("rendering_no_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR,
                "The completed native rendering cases produced no GL error");
        } finally {
            if (blockImage != null) blockImage.flush();
            if (itemImage != null) itemImage.flush();
            if (damageImage != null) damageImage.flush();
            if (coverImage != null) coverImage.flush();
            state.close();
        }
        checks.check("rendering_state_restored", state.restored(),
            "Fixture-owned framebuffer, matrices, viewport, program, texture units, colors and explicit enables are restored");
        checks.observed("renderingRestoredState", state.before());

        RenderHostState failed = new RenderHostState();
        try {
            failed.configure(SIZE);
            GlStateManager.enableBlend();
            GlStateManager.translate(3, 4, 5);
            throw new ExpectedFailure();
        } catch (ExpectedFailure expected) {
            // Deliberate host failure must take the same state-restoration route.
        } finally {
            failed.close();
        }
        checks.check("rendering_exception_restoration", failed.restored(),
            "An exception after host state changes restores the same documented state set");
        checks.observed("renderingQualification", Map.of("fixtureWorld", "finite synthetic IBlockAccess",
            "nativeWorldOrChunkWorkerQualified", false, "nativeItemTransform", "GUI",
            "framebufferSize", SIZE, "maximumVerticesPerCase", MAX_VERTICES,
            "productionMeshApiIntroduced", false, "performanceClaim", false));
    }

    private static Emission emit(Minecraft minecraft, IBakedModel model, IBlockState state, BlockPos origin, boolean smooth) {
        FiniteBlockView view = new FiniteBlockView(origin);
        BufferBuilder buffer = new BufferBuilder(4096);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.BLOCK);
        var renderer = minecraft.getBlockRendererDispatcher().getBlockModelRenderer();
        boolean emitted = smooth ? renderer.renderModelSmooth(view, model, state, origin, buffer, false, 42L)
            : renderer.renderModelFlat(view, model, state, origin, buffer, false, 42L);
        int count = buffer.getVertexCount();
        if (!emitted || count <= 0 || count > MAX_VERTICES || count % 4 != 0
                || buffer.getDrawMode() != GL11.GL_QUADS || !buffer.getVertexFormat().equals(DefaultVertexFormats.BLOCK))
            throw new IllegalStateException("Native model violated the borrowed BLOCK buffer contract");
        // Fails if the callee prematurely finishes the host's borrowed buffer.
        buffer.finishDrawing();
        int stride = buffer.getVertexFormat().getSize();
        ByteBuffer source = buffer.getByteBuffer().duplicate();
        source.position(0).limit(Math.multiplyExact(count, stride));
        byte[] vertices = new byte[source.remaining()];
        source.get(vertices);
        return new Emission(buffer, vertices, count, stride, view, true);
    }

    private static boolean valid(Emission emission) {
        ByteBuffer data = ByteBuffer.wrap(emission.data()).order(ByteOrder.nativeOrder());
        var format = DefaultVertexFormats.BLOCK;
        for (int vertex = 0; vertex < emission.vertices(); vertex++) {
            int offset = vertex * emission.stride();
            for (int component : new int[]{0, 4, 8, format.getUvOffsetById(0), format.getUvOffsetById(0) + 4})
                if (!Float.isFinite(data.getFloat(offset + component))) return false;
            if (Byte.toUnsignedInt(data.get(offset + format.getColorOffset() + 3)) != 255) return false;
            for (int channel = 0; channel < 2; channel++) {
                int light = Short.toUnsignedInt(data.getShort(offset + format.getUvOffsetById(1) + 2 * channel));
                if (light > 240) return false;
            }
        }
        return true;
    }

    private static boolean translated(Emission original, Emission moved, BlockPos offset) {
        if (original.vertices() != moved.vertices() || original.stride() != moved.stride()) return false;
        ByteBuffer first = ByteBuffer.wrap(original.data()).order(ByteOrder.nativeOrder());
        ByteBuffer second = ByteBuffer.wrap(moved.data()).order(ByteOrder.nativeOrder());
        int[] translation = {offset.getX(), offset.getY(), offset.getZ()};
        for (int vertex = 0; vertex < original.vertices(); vertex++) {
            int start = vertex * original.stride();
            for (int component = 0; component < 3; component++)
                if (Math.abs(second.getFloat(start + 4 * component) - first.getFloat(start + 4 * component)
                        - translation[component]) > 1.0e-6) return false;
            for (int index = 12; index < original.stride(); index++)
                if (original.data()[start + index] != moved.data()[start + index]) return false;
        }
        return true;
    }

    private static boolean colorsDiffer(Emission first, Emission second) {
        if (first.vertices() != second.vertices()) return false;
        int color = DefaultVertexFormats.BLOCK.getColorOffset();
        for (int vertex = 0; vertex < first.vertices(); vertex++)
            for (int channel = 0; channel < 3; channel++)
                if (first.data()[vertex * first.stride() + color + channel]
                        != second.data()[vertex * second.stride() + color + channel]) return true;
        return false;
    }

    private static void draw(Emission emission) {
        new WorldVertexBufferUploader().draw(emission.buffer());
    }

    private static void blockPose() {
        GlStateManager.rotate(25, 1, 0, 0);
        GlStateManager.rotate(-35, 0, 1, 0);
        GlStateManager.translate(-0.5, -0.5, -0.5);
    }

    private static BufferedImage render(Minecraft minecraft, RenderHostState state, Runnable draw) {
        // Framebuffer construction clears its new attachments, so inherited masks,
        // scissor and sRGB state must be neutralized before even the constructor.
        state.configure(SIZE);
        Framebuffer target = new Framebuffer(SIZE, SIZE, true);
        int framebuffer = target.framebufferObject;
        int texture = target.framebufferTexture;
        try {
            target.setFramebufferColor(31 / 255F, 43 / 255F, 59 / 255F, 1);
            state.configure(SIZE);
            target.framebufferClear();
            target.bindFramebuffer(true);
            state.configure(SIZE);
            minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
            draw.run();
            return readPixels();
        } finally {
            target.deleteFramebuffer();
            if (GL30.glIsFramebuffer(framebuffer) || GL11.glIsTexture(texture))
                throw new IllegalStateException("Fixture framebuffer objects survived their owner close");
        }
    }

    private static void coverLayers() {
        GlStateManager.disableTexture2D();
        GlStateManager.disableDepth();
        GlStateManager.disableAlpha();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1, 1, -1, 1, -1, 1);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.loadIdentity();
        quad(-1, 1, 51, 102, 153, 255);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        quad(-0.5, 0.5, 204, 51, 0, 128);
    }

    private static void quad(double minimum, double maximum, int red, int green, int blue, int alpha) {
        BufferBuilder buffer = new BufferBuilder(128);
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        buffer.pos(minimum, minimum, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(maximum, minimum, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(maximum, maximum, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(minimum, maximum, 0).color(red, green, blue, alpha).endVertex();
        buffer.finishDrawing();
        new WorldVertexBufferUploader().draw(buffer);
    }

    private static BufferedImage readPixels() {
        ByteBuffer pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int at = (y * SIZE + x) * 4;
            int color = Byte.toUnsignedInt(pixels.get(at + 3)) << 24 | Byte.toUnsignedInt(pixels.get(at)) << 16
                | Byte.toUnsignedInt(pixels.get(at + 1)) << 8 | Byte.toUnsignedInt(pixels.get(at + 2));
            image.setRGB(x, SIZE - 1 - y, color);
        }
        return image;
    }

    private static void capture(Path output, CheckSink checks, String name, BufferedImage image) throws Exception {
        Path directory = output.resolve("screenshots");
        Files.createDirectories(directory);
        Path path = directory.resolve(name);
        if (Files.exists(path) || !ImageIO.write(image, "png", path.toFile()))
            throw new IllegalStateException("Cannot write fresh native rendering capture");
        checks.screenshot("screenshots/" + name);
    }

    private static int foreground(BufferedImage image) {
        int result = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int color = image.getRGB(x, y);
            if (!closeRgb(color, CLEAR >> 16 & 255, CLEAR >> 8 & 255, CLEAR & 255)) result++;
        }
        return result;
    }

    private static int differing(BufferedImage first, BufferedImage second) {
        int result = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++)
            if (first.getRGB(x, y) != second.getRGB(x, y)) result++;
        return result;
    }

    private static int mix(int background, int foreground) { return Math.round((foreground * 128 + background * 127) / 255F); }
    private static boolean closeRgb(int color, int red, int green, int blue) {
        return Math.abs((color >> 16 & 255) - red) <= 2 && Math.abs((color >> 8 & 255) - green) <= 2
            && Math.abs((color & 255) - blue) <= 2;
    }

    private record Emission(BufferBuilder buffer, byte[] data, int vertices, int stride,
                            FiniteBlockView view, boolean ownerFinished) {
        Map<String, Object> summary() {
            var result = new LinkedHashMap<String, Object>();
            result.put("vertices", vertices); result.put("strideBytes", stride);
            result.put("vertexDataHashCode", Arrays.hashCode(data)); result.put("view", view.snapshot());
            return Map.copyOf(result);
        }
    }

    private static final class ExpectedFailure extends RuntimeException { }
}
