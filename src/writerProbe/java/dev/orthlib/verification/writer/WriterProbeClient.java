package dev.orthlib.verification.writer;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.client.mesh.PartCatalog;
import dev.orthlib.client.mesh.PlainWriter;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Draws one grid of a prepared part, a row for each target format and a column for each transform, over the whole
 * frame once a world is open: through {@link PlainWriter} while the player stands west of x = 50 (the "writer" view),
 * and through the game's own path east of it (the "game" view): the transform as a GL matrix, the baked quads put with
 * Forge's {@link LightUtil#renderQuadColor}, the tint as its colour, and a reflection drawn with the front face turned.
 * Everything else, the projection, the cell's place and tilt, the atlas and the GL state, is the same for both. When a
 * view has held still for {@link #SETTLE} frames it is read back, filed in the screenshots folder and announced with
 * {@link #CAPTURED}, the writer view first; once both are read, their comparison goes to {@code writer-probe.json} in
 * the output folder. The comparison is a record, not a verdict: the probe sets no threshold.
 */
final class WriterProbeClient {
    static final String CAPTURED = "OrthLib writer probe view captured";
    private static final int SETTLE = 40, CELL = 120, ARGB = 0xFF60C0FF, LIGHT = 7 << 4 | 12 << 20;
    private static final Bounds3 BOX = new Bounds3(new Point3(0.125, 0.0625, 0.125), new Point3(0.875, 0.9375, 0.875));
    private static final List<VertexFormat> FORMATS = List.of(DefaultVertexFormats.BLOCK, DefaultVertexFormats.ITEM,
            DefaultVertexFormats.POSITION_TEX_COLOR, DefaultVertexFormats.POSITION_COLOR);
    private static final List<String> FORMAT_NAMES = List.of("BLOCK", "ITEM", "POSITION_TEX_COLOR", "POSITION_COLOR");

    private final Path out;
    private final List<Affine3> transforms = new ArrayList<>();
    private final List<String> transformNames = new ArrayList<>();
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private PartCatalog catalog;
    private String mode;
    private int frames;
    private final Map<String, int[]> captured = new HashMap<>();
    private int width, height;

    WriterProbeClient(String out) {
        this.out = Path.of(out);
        add("identity", Affine3.identity());
        List<Orientation> all = Orientation.all();
        for (int index : new int[] {1, 5, 10, 17}) add("orientation-" + index, all.get(index).aboutBlockCentre());
        add("scale", Affine3.scale(1.25, 0.5, 1).then(Affine3.translation(-0.125, 0.25, 0)));
        add("reflection", Affine3.scale(-1, 1, 1).then(Affine3.translation(1, 0, 0)));
        add("shear", Affine3.of(1, 0.25, 0, -0.125, 0, 1, 0, 0, 0.25, 0, 1, -0.125));
    }

    private void add(String name, Affine3 transform) {
        transformNames.add(name);
        transforms.add(transform);
    }

    @SubscribeEvent public void render(TickEvent.RenderTickEvent event) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.END || minecraft.player == null || minecraft.world == null) return;
        String now = minecraft.player.posX < 50 ? "writer" : "game";
        if (!now.equals(mode)) { mode = now; frames = 0; }
        if (catalog == null) catalog = bake(minecraft.getTextureMapBlocks());
        draw(minecraft, "writer".equals(mode));
        // The writer view is read first, so the captures come in the tour's order wherever the player joins.
        boolean due = !captured.containsKey(mode) && ("writer".equals(mode) || captured.containsKey("writer"));
        if (++frames == SETTLE && due) capture(minecraft);
    }

    private static PartCatalog bake(TextureMap atlas) {
        String[] names = {"minecraft:blocks/diamond_ore", "minecraft:blocks/redstone_block", "minecraft:blocks/gold_block",
            "minecraft:blocks/stone", "minecraft:blocks/glass_pane_top", "minecraft:blocks/log_oak"};
        Map<String, TextureAtlasSprite> sprites = new HashMap<>();
        for (String name : names) sprites.put(name, atlas.getAtlasSprite(name));
        // Unshaded throughout: face shade is the byte tests' (against Forge's diffuseLight), not the game path's here.
        List<MeshMaterial> materials = List.of(new MeshMaterial(names[0], 0xFFFFFFFF, -1, false),
                new MeshMaterial(names[1], 0xFFE0FFC0, 0, false),
                new MeshMaterial(names[2], 0xFF80FF80, -1, false, LightFloor.of(9, 3)),
                new MeshMaterial(names[3], 0xFFFFA060, -1, false),
                new MeshMaterial(names[4], 0xFFFFFFFF, 0, false),
                new MeshMaterial(names[5], 0xFFC080FF, -1, false));
        List<MeshQuad> quads = new ArrayList<>();
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(BOX, face, face.ordinal(), false));
        MeshPart part = new MeshPart(MeshDefinition.of(quads, materials), PartLayer.game(GameLayer.SOLID));
        return PartCatalog.bake(List.of(part), atlas, sprites, Map.of(), () -> { });
    }

    private void draw(Minecraft minecraft, boolean writer) {
        width = minecraft.displayWidth;
        height = minecraft.displayHeight;
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(0, width, 0, height, -1000, 1000);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.viewport(0, 0, width, height);
        GlStateManager.clearColor(0, 0, 0, 1);
        GlStateManager.clearDepth(1);
        GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        minecraft.entityRenderer.disableLightmap();
        GlStateManager.disableLighting();
        GlStateManager.disableBlend();
        GlStateManager.disableAlpha();
        GlStateManager.disableFog();
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.enableCull();
        GlStateManager.cullFace(GlStateManager.CullFace.BACK);
        GlStateManager.shadeModel(GL11.GL_SMOOTH);
        GlStateManager.color(1, 1, 1, 1);
        minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        List<BakedQuad> quads = catalog.quads(0);
        for (int row = 0; row < FORMATS.size(); row++) {
            VertexFormat format = FORMATS.get(row);
            boolean textured = format != DefaultVertexFormats.POSITION_COLOR;
            if (textured) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
            for (int column = 0; column < transforms.size(); column++) {
                GlStateManager.pushMatrix();
                GlStateManager.translate(CELL * (column + 0.5) + 40, height - CELL * (row + 0.5) - 60, 0);
                GlStateManager.scale(CELL * 0.45, CELL * 0.45, CELL * 0.45);
                GlStateManager.rotate(25, 1, 0, 0);
                GlStateManager.rotate(-35, 0, 1, 0);
                GlStateManager.translate(-0.5, -0.5, -0.5);
                cell(quads, transforms.get(column), format, writer);
                GlStateManager.popMatrix();
            }
        }
        GlStateManager.enableTexture2D();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.popMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.popMatrix();
        GlStateManager.enableAlpha();
    }

    private void cell(List<BakedQuad> quads, Affine3 transform, VertexFormat format, boolean writer) {
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        if (writer) {
            buffer.begin(GL11.GL_QUADS, format);
            PlainWriter.write(quads, transform, ARGB, LIGHT, buffer);
            tessellator.draw();
            return;
        }
        boolean reflected = determinant(transform) < 0;
        matrix.clear();
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 3; row++) matrix.put((float) transform.coefficient(row * 4 + column));
            matrix.put(column == 3 ? 1 : 0);
        }
        matrix.flip();
        GlStateManager.pushMatrix();
        GlStateManager.multMatrix(matrix);
        if (reflected) GL11.glFrontFace(GL11.GL_CW);
        buffer.begin(GL11.GL_QUADS, format);
        for (BakedQuad quad : quads) LightUtil.renderQuadColor(buffer, quad, quad.hasTintIndex() ? ARGB : -1);
        tessellator.draw();
        if (reflected) GL11.glFrontFace(GL11.GL_CCW);
        GlStateManager.popMatrix();
    }

    private static double determinant(Affine3 t) {
        double a = t.coefficient(0), b = t.coefficient(1), c = t.coefficient(2);
        double d = t.coefficient(4), e = t.coefficient(5), f = t.coefficient(6);
        double g = t.coefficient(8), h = t.coefficient(9), i = t.coefficient(10);
        return a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
    }

    private void capture(Minecraft minecraft) {
        ByteBuffer read = BufferUtils.createByteBuffer(width * height * 4);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, read);
        int[] pixels = new int[width * height];
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int at = (y * width + x) * 4;
                int rgb = (read.get(at) & 0xFF) << 16 | (read.get(at + 1) & 0xFF) << 8 | read.get(at + 2) & 0xFF;
                pixels[y * width + x] = rgb;
                image.setRGB(x, height - 1 - y, rgb);
            }
        }
        captured.put(mode, pixels);
        try {
            File shots = new File(minecraft.gameDir, "screenshots");
            shots.mkdirs();
            ImageIO.write(image, "png", new File(shots, "orthlib-writer-probe-" + captured.size() + "-" + mode + ".png"));
            if (captured.size() == 2) compare();
        } catch (IOException failure) {
            throw new IllegalStateException("the writer probe could not file its capture", failure);
        }
        System.out.println(CAPTURED + ": " + mode);
    }

    /** Per cell: pixels differing, the largest channel difference, and the lit pixels of each view. */
    private void compare() throws IOException {
        int[] a = captured.get("writer"), b = captured.get("game");
        StringBuilder json = new StringBuilder("{\n  \"width\": ").append(width).append(", \"height\": ").append(height)
                .append(",\n  \"argb\": \"").append(Integer.toHexString(ARGB)).append("\",\n  \"cells\": [\n");
        int totalDiffering = 0, totalMax = 0;
        for (int row = 0; row < FORMATS.size(); row++) {
            for (int column = 0; column < transforms.size(); column++) {
                int x0 = CELL * column + 40, y0 = height - CELL * (row + 1) - 60;
                int differing = 0, max = 0, litWriter = 0, litGame = 0;
                for (int y = Math.max(0, y0); y < Math.min(height, y0 + CELL); y++) {
                    for (int x = Math.max(0, x0); x < Math.min(width, x0 + CELL); x++) {
                        int p = a[y * width + x], q = b[y * width + x];
                        if (p != 0) litWriter++;
                        if (q != 0) litGame++;
                        if (p == q) continue;
                        differing++;
                        for (int shift = 0; shift < 24; shift += 8) {
                            max = Math.max(max, Math.abs((p >>> shift & 0xFF) - (q >>> shift & 0xFF)));
                        }
                    }
                }
                totalDiffering += differing;
                totalMax = Math.max(totalMax, max);
                json.append("    {\"format\": \"").append(FORMAT_NAMES.get(row)).append("\", \"transform\": \"")
                        .append(transformNames.get(column)).append("\", \"litWriter\": ").append(litWriter)
                        .append(", \"litGame\": ").append(litGame).append(", \"differing\": ").append(differing)
                        .append(", \"maxChannelDifference\": ").append(max).append('}')
                        .append(row == FORMATS.size() - 1 && column == transforms.size() - 1 ? "\n" : ",\n");
            }
        }
        json.append("  ],\n  \"differing\": ").append(totalDiffering).append(",\n  \"maxChannelDifference\": ")
                .append(totalMax).append("\n}\n");
        Files.createDirectories(out);
        Files.writeString(out.resolve("writer-probe.json"), json, StandardCharsets.UTF_8);
        System.out.println("OrthLib writer probe compared: differing=" + totalDiffering + " max=" + totalMax);
    }
}
