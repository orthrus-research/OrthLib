package dev.orthlib.verification.writer;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshPart;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.PartLayer;
import dev.orthlib.api.mesh.PartSelection;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.client.mesh.ItemTransforms;
import dev.orthlib.client.mesh.PartCatalog;
import dev.orthlib.client.mesh.PlainWriter;
import dev.orthlib.client.mesh.PlateProjection;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import javax.imageio.ImageIO;
import javax.vecmath.Matrix4f;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.common.property.IUnlistedProperty;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.commons.lang3.tuple.Pair;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * The item probe of OrthLib step O7: items posed by N7's transforms against the game's own, in the same frame. A grid
 * over the whole frame has a column for each of the eight views and five rows, spaced so that no item reaches a
 * neighbouring cell; west of x = 50 (the "orthlib" view) each cell is posed by N7, east of it (the "game" view) by the
 * game's own stone or iron pickaxe item model. Both views draw a cell the same way, {@link
 * ForgeHooksClient#handleCameraTransforms} then {@code RenderItem.renderItem(stack, model)}, the left hand for the two
 * left-hand views, except the orthlib view of the {@code writer} row.
 *
 * <ul>
 *   <li>{@code catalog}: a full cube with the stone sprite on six faces, baked into a {@code PartCatalog}; the catalog
 *       model with {@code ItemTransforms.block()}, against the same model posed by the game's stone item model.</li>
 *   <li>{@code stone}: the game's stone item quads, posed by {@code block()} against the game's stone item model.</li>
 *   <li>{@code plate}: those quads projected onto a facade plate (N5), posed both ways.</li>
 *   <li>{@code writer}: the catalog cube written by {@code PlainWriter} with N7's {@code Affine3} for the view, against
 *       the catalog model posed by the game's stone item model.</li>
 *   <li>{@code tool}: the game's iron pickaxe item quads, posed by {@code tool()} against its own item model.</li>
 * </ul>
 *
 * <p>When a view has held still for {@link #SETTLE} frames it is read back, filed in the screenshots folder and
 * announced with {@link #CAPTURED}, the orthlib view first; once both are read, their comparison per cell, and the lit
 * pixels on the grid's borders, go to {@code item-probe.json} in the output folder. The comparison is a record, not a
 * verdict.
 */
final class ItemProbeClient {
    static final String CAPTURED = "OrthLib item probe view captured";
    private static final int SETTLE = 40, WIDE = 155, HIGH = 140, LEFT = 20, TOP = 10, SCALE = 45;
    private static final List<TransformType> VIEWS = List.of(TransformType.GUI, TransformType.GROUND,
            TransformType.FIXED, TransformType.HEAD, TransformType.THIRD_PERSON_RIGHT_HAND,
            TransformType.THIRD_PERSON_LEFT_HAND, TransformType.FIRST_PERSON_RIGHT_HAND,
            TransformType.FIRST_PERSON_LEFT_HAND);
    private static final List<String> ROWS = List.of("catalog", "stone", "plate", "writer", "tool");

    private final Path out;
    private final Map<String, int[]> captured = new HashMap<>();
    private final List<IBakedModel[]> rows = new ArrayList<>();
    private final List<ItemStack> stacks = List.of(new ItemStack(Blocks.STONE), new ItemStack(Blocks.STONE),
            new ItemStack(Blocks.STONE), new ItemStack(Blocks.STONE), new ItemStack(Items.IRON_PICKAXE));
    private ItemTransforms standards;
    private PartCatalog catalog;
    private String mode;
    private int frames, width, height;

    ItemProbeClient(String out) { this.out = Path.of(out); }

    @SubscribeEvent public void render(TickEvent.RenderTickEvent event) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (event.phase != TickEvent.Phase.END || minecraft.player == null || minecraft.world == null) return;
        String now = minecraft.player.posX < 50 ? "orthlib" : "game";
        if (!now.equals(mode)) { mode = now; frames = 0; }
        if (rows.isEmpty()) prepare(minecraft);
        draw(minecraft, "orthlib".equals(mode) ? 0 : 1);
        boolean due = !captured.containsKey(mode) && ("orthlib".equals(mode) || captured.containsKey("orthlib"));
        if (++frames == SETTLE && due) capture(minecraft);
    }

    /** Each row: the orthlib model and the game model, as a pair. */
    private void prepare(Minecraft minecraft) {
        // The snapshot OrthLib read at the game's model bake, through its own handler.
        standards = ItemTransforms.current();
        TextureMap atlas = minecraft.getTextureMapBlocks();
        String stoneSprite = "minecraft:blocks/stone";
        List<MeshQuad> quads = new ArrayList<>();
        Bounds3 cube = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
        for (BoxFace face : BoxFace.values()) quads.add(MeshQuad.cuboidFace(cube, face, 0, false));
        MeshPart part = new MeshPart(MeshDefinition.of(quads, List.of(new MeshMaterial(stoneSprite, 0xFFFFFFFF, -1, true))),
                PartLayer.game(GameLayer.SOLID));
        TextureAtlasSprite sprite = atlas.getAtlasSprite(stoneSprite);
        catalog = PartCatalog.bake(List.of(part), atlas, Map.of(stoneSprite, sprite), Map.of(), () -> { });
        IBakedModel catalogModel = catalog.model(new Key(), key -> PartSelection.of(0), sprite, standards.block());
        IBakedModel stone = minecraft.getRenderItem().getItemModelWithOverrides(stacks.get(0), null, null);
        IBakedModel pickaxe = minecraft.getRenderItem().getItemModelWithOverrides(stacks.get(4), null, null);
        rows.add(new IBakedModel[] {catalogModel, new Posed(catalogModel, null, stone::handlePerspective)});
        rows.add(new IBakedModel[] {new Posed(stone, standards.block(), null), stone});
        // The game's stone quads projected onto a facade plate against the north face (N5), posed both ways.
        List<BakedQuad> stoneQuads = new ArrayList<>(stone.getQuads(null, null, 0));
        for (EnumFacing face : EnumFacing.values()) stoneQuads.addAll(stone.getQuads(null, face, 0));
        IBakedModel plate = new Posed(PlateProjection.project(stoneQuads, EnumFacing.NORTH, 0.125), stone);
        rows.add(new IBakedModel[] {new Posed(plate, standards.block(), null), new Posed(plate, null, stone::handlePerspective)});
        // The catalog cube written by PlainWriter under the Affine3 of N7's block view, against the game's pose of it.
        rows.add(new IBakedModel[] {null, new Posed(catalogModel, null, stone::handlePerspective)});
        rows.add(new IBakedModel[] {new Posed(pickaxe, standards.tool(), null), pickaxe});
    }

    private void draw(Minecraft minecraft, int side) {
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
        GlStateManager.disableFog();
        GlStateManager.disableBlend();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1f);
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.enableCull();
        GlStateManager.enableRescaleNormal();
        GlStateManager.enableTexture2D();
        GlStateManager.color(1, 1, 1, 1);
        RenderHelper.enableStandardItemLighting();
        minecraft.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        for (int row = 0; row < rows.size(); row++) {
            for (int column = 0; column < VIEWS.size(); column++) {
                TransformType view = VIEWS.get(column);
                boolean leftHand = view == TransformType.THIRD_PERSON_LEFT_HAND
                        || view == TransformType.FIRST_PERSON_LEFT_HAND;
                GlStateManager.pushMatrix();
                GlStateManager.translate(LEFT + WIDE * (column + 0.5), height - TOP - HIGH * (row + 0.5), 0);
                GlStateManager.scale(SCALE, SCALE, SCALE);
                IBakedModel model = rows.get(row)[side];
                if (model == null) {
                    written(view);
                } else {
                    IBakedModel posed = ForgeHooksClient.handleCameraTransforms(model, view, leftHand);
                    minecraft.getRenderItem().renderItem(stacks.get(row), posed);
                }
                GlStateManager.popMatrix();
            }
        }
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableRescaleNormal();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.popMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.popMatrix();
    }

    /**
     * The catalog cube written by {@link PlainWriter} into the game's {@code ITEM} format, its positions mapped by
     * N7's {@code Affine3} for the view after the item renderer's move of the block centre to the origin, in the GL
     * state {@code RenderItem.renderItem} sets. Untinted, so the colour is the baked one; {@code ITEM} has no lightmap.
     */
    private void written(TransformType view) {
        Affine3 pose = Affine3.translation(-0.5, -0.5, -0.5).then(standards.affine(standards.block(), view));
        GlStateManager.pushMatrix();
        GlStateManager.color(1, 1, 1, 1);
        GlStateManager.enableRescaleNormal();
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        PlainWriter.write(catalog.quads(0), pose, -1, 0, buffer);
        tessellator.draw();
        GlStateManager.popMatrix();
    }

    /** Lit pixels on the cell grid's borders, which a cell's item would cross if it reached its neighbour. */
    private int litOnBorders(int[] pixels) {
        int lit = 0;
        for (int row = 0; row <= rows.size(); row++) {
            int y = height - TOP - HIGH * row;
            if (y < 0 || y >= height) continue;
            for (int x = 0; x < width; x++) if (pixels[y * width + x] != 0) lit++;
        }
        for (int column = 0; column <= VIEWS.size(); column++) {
            int x = LEFT + WIDE * column;
            if (x >= width) continue;
            for (int y = 0; y < height; y++) if (pixels[y * width + x] != 0) lit++;
        }
        return lit;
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
            ImageIO.write(image, "png", new File(shots, "orthlib-item-probe-" + captured.size() + "-" + mode + ".png"));
            if (captured.size() == 2) compare();
        } catch (IOException failure) {
            throw new IllegalStateException("the item probe could not file its capture", failure);
        }
        System.out.println(CAPTURED + ": " + mode);
    }

    /** Per cell: pixels differing, the largest channel difference, and the lit pixels of each view. */
    private void compare() throws IOException {
        int[] a = captured.get("orthlib"), b = captured.get("game");
        StringBuilder json = new StringBuilder("{\n  \"width\": ").append(width).append(", \"height\": ").append(height)
                .append(",\n  \"cells\": [\n");
        int totalDiffering = 0, totalMax = 0;
        for (int row = 0; row < rows.size(); row++) {
            for (int column = 0; column < VIEWS.size(); column++) {
                int x0 = LEFT + WIDE * column, y0 = height - TOP - HIGH * (row + 1);
                int differing = 0, max = 0, litOrthlib = 0, litGame = 0;
                for (int y = Math.max(0, y0); y < Math.min(height, y0 + HIGH); y++) {
                    for (int x = Math.max(0, x0); x < Math.min(width, x0 + WIDE); x++) {
                        int p = a[y * width + x], q = b[y * width + x];
                        if (p != 0) litOrthlib++;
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
                json.append("    {\"row\": \"").append(ROWS.get(row)).append("\", \"view\": \"").append(VIEWS.get(column))
                        .append("\", \"litOrthlib\": ").append(litOrthlib).append(", \"litGame\": ").append(litGame)
                        .append(", \"differing\": ").append(differing).append(", \"maxChannelDifference\": ").append(max)
                        .append('}').append(row == rows.size() - 1 && column == VIEWS.size() - 1 ? "\n" : ",\n");
            }
        }
        json.append("  ],\n  \"litOnBordersOrthlib\": ").append(litOnBorders(a)).append(", \"litOnBordersGame\": ")
                .append(litOnBorders(b)).append(",\n  \"differing\": ").append(totalDiffering).append(",\n  \"maxChannelDifference\": ")
                .append(totalMax).append("\n}\n");
        Files.createDirectories(out);
        Files.writeString(out.resolve("item-probe.json"), json, StandardCharsets.UTF_8);
        System.out.println("OrthLib item probe compared: differing=" + totalDiffering + " max=" + totalMax);
    }

    /**
     * A probe model: another model's quads, posed either by the transforms given (through the game's default
     * perspective handling) or by another model's own perspective handling.
     */
    private static final class Posed implements IBakedModel {
        private final @Nullable IBakedModel quads;
        private final @Nullable List<BakedQuad> list;
        private final @Nullable ItemCameraTransforms transforms;
        private final @Nullable Function<TransformType, Pair<? extends IBakedModel, Matrix4f>> pose;

        Posed(IBakedModel quads, @Nullable ItemCameraTransforms transforms,
              @Nullable Function<TransformType, Pair<? extends IBakedModel, Matrix4f>> pose) {
            this.quads = quads; this.list = null; this.transforms = transforms; this.pose = pose;
        }

        /** A list of quads, all answered with no side, with another model's flags and sprite. */
        Posed(List<BakedQuad> list, IBakedModel like) {
            this.quads = like; this.list = List.copyOf(list); this.transforms = null; this.pose = null;
        }

        @Override public List<BakedQuad> getQuads(@Nullable IBlockState state, @Nullable EnumFacing side, long seed) {
            if (list != null) return side == null ? list : List.of();
            return quads.getQuads(state, side, seed);
        }
        @Override public boolean isAmbientOcclusion() { return quads.isAmbientOcclusion(); }
        @Override public boolean isGui3d() { return quads.isGui3d(); }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return quads.getParticleTexture(); }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        @SuppressWarnings("deprecation")
        @Override public ItemCameraTransforms getItemCameraTransforms() {
            return transforms != null ? transforms : ItemCameraTransforms.DEFAULT;
        }
        @Override public Pair<? extends IBakedModel, Matrix4f> handlePerspective(TransformType view) {
            if (pose == null) return IBakedModel.super.handlePerspective(view);
            return Pair.of(this, pose.apply(view).getRight());
        }
    }

    /** The catalog model's key, which the probe's selector ignores. */
    private static final class Key implements IUnlistedProperty<Integer> {
        @Override public String getName() { return "orthlib_item_probe"; }
        @Override public boolean isValid(Integer value) { return true; }
        @Override public Class<Integer> getType() { return Integer.class; }
        @Override public String valueToString(Integer value) { return value.toString(); }
    }
}
