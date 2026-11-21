package dev.orthlib.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;

/**
 * The game's own fixed-function drawing, as OrthLib draws contributions with it at Forge's
 * {@code RenderWorldLastEvent}: the game's {@code Tessellator}, its {@code GlStateManager} for every state change, and
 * the frame of its render view entity. Client thread.
 *
 * <p>Where the event is posted, the game's world pass ({@code EntityRenderer.renderWorldPass}) has just left blending
 * off with the factors source alpha, one minus source alpha, one and zero; depth writes on; culling on; fog off; flat
 * shading; standard lighting and the lightmap off; and the default texture unit active with 2D texturing on. Its
 * model-view holds the camera's orientation and eye height but no translation into the world: the pass draws terrain
 * and entities relative to the render view entity's position interpolated at the partial tick, so positions relative
 * to that point land where the pass draws. OrthLib reads none of this state but the texture binding. It sets what a
 * contribution needs, puts each item it set back to the pass's state, and binds back the texture it found.
 */
final class FixedFunctionDrawing implements RenderHost.GameDrawing {

    // The pass's color factors where the event is posted; the alpha factors there are one and zero.
    private static final int SOURCE = GL11.GL_SRC_ALPHA;
    private static final int DESTINATION = GL11.GL_ONE_MINUS_SRC_ALPHA;

    // What begin changed in the current world pass.
    private boolean began;
    private boolean blended;
    private boolean factorsChanged;
    private boolean depthWritesOff;
    private boolean untextured;
    private boolean atlasBound;
    private int bindingBefore;

    @Override
    public @Nullable FrameView frame(float partialTicks) {
        Minecraft minecraft = Minecraft.getMinecraft();
        World world = minecraft.world;
        Entity viewer = minecraft.getRenderViewEntity();
        if (world == null || viewer == null) return null;
        // As the world pass places terrain and entities.
        double x = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double y = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double z = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;
        if (!Float.isFinite(partialTicks) || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return null;
        }
        return new FrameView(partialTicks, x, y, z, viewer, world);
    }

    @Override
    public BufferBuilder begin(PlainState state) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (!began) {
            began = true;
            // The pass leaves both off already; full-bright drawing does not depend on that.
            GlStateManager.disableLighting();
            minecraft.entityRenderer.disableLightmap();
        }
        if (state.blend()) {
            GlStateManager.enableBlend();
            blended = true;
            // The separate form keeps GlStateManager's alpha factors true; its two-factor form changes them unrecorded.
            GlStateManager.tryBlendFuncSeparate(state.sourceFactor(), state.destinationFactor(), GL11.GL_ONE,
                GL11.GL_ZERO);
            if (state.sourceFactor() != SOURCE || state.destinationFactor() != DESTINATION) factorsChanged = true;
        } else {
            GlStateManager.disableBlend();
        }
        GlStateManager.depthMask(state.depthWrites());
        if (!state.depthWrites()) depthWritesOff = true;
        if (state.textured()) {
            GlStateManager.enableTexture2D();
            if (!atlasBound) {
                bindingBefore = GlStateManager.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                atlasBound = true;
            }
            minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        } else {
            GlStateManager.disableTexture2D();
            untextured = true;
        }
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(state.mode(), state.format());
        return buffer;
    }

    @Override
    public void end(boolean draw) {
        Tessellator tessellator = Tessellator.getInstance();
        if (draw) {
            tessellator.draw();
            return;
        }
        BufferBuilder buffer = tessellator.getBuffer();
        try {
            buffer.finishDrawing();
        } finally {
            buffer.reset();
        }
    }

    @Override
    public void restore() {
        if (!began) return;
        if (blended) GlStateManager.disableBlend();
        if (factorsChanged) GlStateManager.tryBlendFuncSeparate(SOURCE, DESTINATION, GL11.GL_ONE, GL11.GL_ZERO);
        if (depthWritesOff) GlStateManager.depthMask(true);
        if (untextured) GlStateManager.enableTexture2D();
        if (atlasBound) GlStateManager.bindTexture(bindingBefore);
        began = blended = factorsChanged = depthWritesOff = untextured = atlasBound = false;
    }
}
