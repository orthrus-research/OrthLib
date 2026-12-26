package dev.orthlib.client.challenge;

import dev.orthlib.OrthLib;
import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.client.challenge.ChallengeLooks.InUse;
import dev.orthlib.client.challenge.ChallengeLooks.Part;
import dev.orthlib.minecraft.challenge.ChallengeStatus;
import dev.orthlib.minecraft.challenge.Challenges;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.GuiIngameForge;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent.ElementType;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11;

/**
 * Draws the challenges this client was told of. Forge registers this class on the physical client only, from its
 * annotation. Its handlers are called by the event bus, not by mods.
 */
@Mod.EventBusSubscriber(modid = OrthLib.MOD_ID, value = Side.CLIENT)
public final class ChallengeOverlay {

    private static final int COLUMNS = 32;
    private static final int ROWS = 18;
    private static final double[] OPACITY = opacities();

    private static final int OUTLINE = 0xD0000000;
    private static final int EMPTY = 0xA0202020;
    private static final int COVERED = 0xFFA8FFB8;
    private static final int HARM = 0xFFFF3020;
    private static final int RISING = 0xFFFFD040;
    private static final int FALLING = 0xFFFFFFFF;

    private static final ModDrawing.Graphics GRAPHICS = new ModDrawing.Graphics() {

        @Override
        public BufferBuilder buffer() {
            return Tessellator.getInstance().getBuffer();
        }

        @Override
        public void resetState() {
            ChallengeOverlay.resetState();
        }

        @Override
        public int pushMatrix() {
            int depth = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
            GlStateManager.pushMatrix();
            return depth;
        }

        @Override
        public void popMatrix(int depth) {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            while (GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH) > depth) GlStateManager.popMatrix();
        }
    };

    private ChallengeOverlay() {
    }

    /**
     * Beneath the HUD, which the edges therefore never hide, even where another mod cancels the hotbar to draw its own.
     * Where a mod turns the hotbar off through {@link GuiIngameForge#renderHotbar}, Forge sends no such event and no edges
     * are drawn.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void beforeHotbar(RenderGameOverlayEvent.Pre event) {
        if (event.getType() != ElementType.HOTBAR || Challenges.received().isEmpty() || !isShown()) return;
        double wanted = ChallengeSettings.edgeStrength();
        if (wanted <= 0) return;
        ScaledResolution screen = event.getResolution();
        var area = new ChallengeLook.Area(0, 0, screen.getScaledWidth(), screen.getScaledHeight(), wanted,
            event.getPartialTicks());
        Challenges.received().forEach((challenge, status) -> edges(challenge, status, area));
    }

    /**
     * After every other row, so that the meters stand above all that the game and other mods put beside the hunger bar:
     * a mount's health and the air bubbles too. Before the action bar, titles and chat, which come out on top;
     * the held item's name is drawn earlier, so a meter as high as that covers it. Forge sends this event even where
     * there is no text to draw.
     */
    @SubscribeEvent(receiveCanceled = true)
    public static void afterRows(RenderGameOverlayEvent.Pre event) {
        if (event.getType() != ElementType.TEXT || Challenges.received().isEmpty() || !isShown()) return;
        ScaledResolution screen = event.getResolution();
        int left = screen.getScaledWidth() / 2 + 91 - ChallengeMeter.WIDTH;
        var rows = ChallengeMeter.rows(Challenges.received(), ChallengeLooks.LOOKS, GuiIngameForge.right_height);
        GuiIngameForge.right_height += rows.size() * ChallengeMeter.ROW;
        for (var row : rows) {
            meter(row.look(), row.status(), new ChallengeLook.Area(left, screen.getScaledHeight() - row.up(),
                ChallengeMeter.WIDTH, ChallengeMeter.HEIGHT, 1, event.getPartialTicks()));
        }
    }

    /** As for the game's own health and hunger, and never with the HUD hidden, which the game shows behind a screen. */
    private static boolean isShown() {
        Minecraft game = Minecraft.getMinecraft();
        return !game.gameSettings.hideGUI && game.playerController.gameIsSurvivalOrAdventure()
            && game.getRenderViewEntity() instanceof EntityPlayer;
    }

    private static void edges(ChallengeKey challenge, ChallengeStatus status, ChallengeLook.Area area) {
        InUse look = ChallengeLooks.LOOKS.of(challenge);
        if (!ChallengeMeter.isShown(status) || !look.look.hasEdges()) return;
        ChallengeLook.Drawing own = look.look.edgesDrawing();
        if (own != null && modDraws(look, Part.EDGES, own, status, area)) return;
        ChallengeLook.Edges edges = look.look.edgesOr(ScreenEdges.plain(challenge));
        double strength = ScreenEdges.strength(status.load(), edges.from(), area.strength());
        if (strength <= 0) return;
        plainEdges(edges.rgb(), strength, area);
        resetState();
    }

    private static void meter(InUse look, ChallengeStatus status, ChallengeLook.Area area) {
        ChallengeLook.Drawing own = look.look.meterDrawing();
        if (own != null && modDraws(look, Part.METER, own, status, area)) return;
        @Nullable ResourceLocation icon = icon(look, status);
        plainMeter(look, ChallengeMeter.of(status), icon == null, area);
        resetState();
        if (icon == null) return;
        Minecraft.getMinecraft().getTextureManager().bindTexture(icon);
        Gui.drawModalRectWithCustomSizedTexture(area.left() + ChallengeMeter.SHAPE_LEFT - 1, area.top(), 0, 0, 9, 9, 9, 9);
    }

    private static @Nullable ResourceLocation icon(InUse look, ChallengeStatus status) {
        var choose = look.look.icon();
        if (choose == null) return null;
        var chosen = new @Nullable ResourceLocation[1];
        ChallengeLooks.LOOKS.run(look, Part.ICON, () -> chosen[0] = choose.apply(status));
        return chosen[0];
    }

    /** Whether the mod's drawing worked. Either way the next drawing finds the state it expects. */
    private static boolean modDraws(InUse look, Part part, ChallengeLook.Drawing own, ChallengeStatus status,
            ChallengeLook.Area area) {
        return ChallengeLooks.LOOKS.run(look, part, () -> ModDrawing.run(GRAPHICS, () -> own.draw(status, area)));
    }

    /** What {@link ChallengeLook.Drawing} promises, whatever other mods left. The rest of the HUD can go on from it too. */
    private static void resetState() {
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.shadeModel(GL11.GL_FLAT);
        GlStateManager.disableLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.enableAlpha();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.depthMask(true);
        GlStateManager.enableDepth();
    }

    private static BufferBuilder beginPlain() {
        resetState();
        GlStateManager.disableTexture2D();
        // The alpha test would cut the faint part of the edges off.
        GlStateManager.disableAlpha();
        // The hotbar is drawn further back than the edges, which must not hide it.
        GlStateManager.disableDepth();
        GlStateManager.depthMask(false);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_COLOR);
        return buffer;
    }

    private static double[] opacities() {
        var opacities = new double[(COLUMNS + 1) * (ROWS + 1)];
        for (int row = 0; row <= ROWS; row++) {
            for (int column = 0; column <= COLUMNS; column++) {
                opacities[row * (COLUMNS + 1) + column] =
                    ScreenEdges.opacity(2.0 * column / COLUMNS - 1, 2.0 * row / ROWS - 1);
            }
        }
        return opacities;
    }

    private static void plainEdges(int rgb, double strength, ChallengeLook.Area area) {
        BufferBuilder buffer = beginPlain();
        for (int row = 0; row < ROWS; row++) {
            for (int column = 0; column < COLUMNS; column++) {
                int at = row * (COLUMNS + 1) + column;
                int below = at + COLUMNS + 1;
                if (OPACITY[at] + OPACITY[at + 1] + OPACITY[below] + OPACITY[below + 1] == 0) continue;
                edge(buffer, column, row + 1, OPACITY[below], rgb, strength, area);
                edge(buffer, column + 1, row + 1, OPACITY[below + 1], rgb, strength, area);
                edge(buffer, column + 1, row, OPACITY[at + 1], rgb, strength, area);
                edge(buffer, column, row, OPACITY[at], rgb, strength, area);
            }
        }
        Tessellator.getInstance().draw();
    }

    private static void edge(BufferBuilder buffer, int column, int row, double opacity, int rgb, double strength,
            ChallengeLook.Area area) {
        buffer.pos((double) area.width() * column / COLUMNS, (double) area.height() * row / ROWS, 0)
            .color(rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF, (int) Math.round(255 * opacity * strength)).endVertex();
    }

    private static void plainMeter(InUse look, ChallengeMeter meter, boolean ownShape, ChallengeLook.Area area) {
        int left = area.left();
        int top = area.top();
        int bar = left + ChallengeMeter.BAR_LEFT;
        int color = 0xFF000000 | look.look.colorOr(ChallengeMeter.color(look.challenge));
        BufferBuilder buffer = beginPlain();
        int frame = meter.covered() ? COVERED : meter.nearHarm() ? HARM : OUTLINE;
        rect(buffer, bar - 1, top + 1, ChallengeMeter.BAR + 2, 7, frame);
        rect(buffer, bar, top + 2, ChallengeMeter.BAR, 5, 0xFF000000);
        rect(buffer, bar, top + 2, ChallengeMeter.BAR, 5, EMPTY);
        rect(buffer, bar, top + 2, meter.filled(), 5, color);
        if (meter.covered()) shape(buffer, left + ChallengeMeter.MARK_LEFT, top + 1, ChallengeMeter.TICK, COVERED);
        switch (meter.trend()) {
            case RISING -> shape(buffer, left + ChallengeMeter.ARROW_LEFT, top + 2, ChallengeMeter.UP, RISING);
            case FALLING -> shape(buffer, left + ChallengeMeter.ARROW_LEFT, top + 2, ChallengeMeter.DOWN, FALLING);
            case STEADY -> { }
        }
        if (ownShape) {
            shape(buffer, left + ChallengeMeter.SHAPE_LEFT, top + 1, ChallengeMeter.shape(look.challenge), color);
        }
        Tessellator.getInstance().draw();
    }

    /** With a dark line around it, to be seen before any background. */
    private static void shape(BufferBuilder buffer, int left, int top, String[] rows, int argb) {
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < rows.length; y++) {
                for (int x = 0; x < rows[y].length(); x++) {
                    if (rows[y].charAt(x) != '#') continue;
                    if (pass == 0) rect(buffer, left + x - 1, top + y - 1, 3, 3, 0xFF000000);
                    else rect(buffer, left + x, top + y, 1, 1, argb);
                }
            }
        }
    }

    private static void rect(BufferBuilder buffer, int left, int top, int width, int height, int argb) {
        int alpha = argb >>> 24;
        int red = argb >> 16 & 0xFF;
        int green = argb >> 8 & 0xFF;
        int blue = argb & 0xFF;
        buffer.pos(left, top + height, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(left + width, top + height, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(left + width, top, 0).color(red, green, blue, alpha).endVertex();
        buffer.pos(left, top, 0).color(red, green, blue, alpha).endVertex();
    }
}
