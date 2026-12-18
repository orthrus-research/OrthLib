package dev.orthlib.verification.coverage.items;

import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.ForgeModContainer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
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
import java.util.Optional;

/** C13: explicit consumer order through both inherited native baked-item branches. */
public final class ItemTransparencyScenario implements CoverageScenario {
    private static final int SIZE = 160;
    private static final int RED = 0x80f02010, BLUE = 0xc01040f0;
    private final List<Map<String, Object>> cases = new ArrayList<>();
    private final List<Map<String, Object>> next = new ArrayList<>();
    private boolean done;

    @Override public String group() { return "item_transparency"; }

    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner();
        boolean originalEmissive = ForgeModContainer.allowEmissiveItems;
        try (var ordinary = new ItemPixelChecks(context)) {
            context.saveImage("baseline", ordinary.baseline().image());
            for (boolean emissive : new boolean[]{false, true}) for (boolean segmented : new boolean[]{false, true})
                for (boolean reverse : new boolean[]{false, true}) for (boolean back : new boolean[]{false, true})
                    for (boolean depthWrite : new boolean[]{false, true}) {
                        String id = (emissive ? "emissive" : "fallback") + "_" + (segmented ? "segments" : "unlit")
                            + "_" + (reverse ? "blue_red" : "red_blue") + "_" + (back ? "back" : "front")
                            + "_" + (depthWrite ? "write" : "readonly");
                        cases.add(draw(context, id, emissive, segmented, reverse, back, depthWrite));
                        try (var image = ordinary.compareNext(id)) {
                            context.saveImage("next_" + id, image.image());
                            next.add(capture("next_" + id, image.evidence()));
                        }
                    }
            int error = GL11.glGetError();
            var output = new LinkedHashMap<String, Object>();
            output.put("schema", 1); output.put("cases", cases); output.put("nextDraws", next);
            output.put("baseline", capture("baseline", ordinary.baseline().evidence()));
            output.put("ownerThreadId", Thread.currentThread().threadId()); output.put("glError", error);
            output.put("emissiveSettingBefore", originalEmissive); output.put("emissiveSettingAfter", ForgeModContainer.allowEmissiveItems);
            output.put("scope", "direct native baked-item FBO draws; explicit traversal and lighting segments; no camera sorting or owner ordering policy");
            context.data("cases", output);
            context.observed("transparentItemCases", cases.size()); context.observed("transparentNextItems", next.size());
            context.check("case_inventory", cases.size() == 32, "Both native branches, two lighting layouts, orders, views and depth-write choices");
            context.check("native_dispatch", cases.stream().allMatch(row -> ((List<?>) row.get("emissions")).size() == 4), "Four exact native quad appends per item");
            context.check("borrowed_words", cases.stream().allMatch(row -> yes(row, "borrowedUnchanged")), "Native rendering preserves all source quad words");
            context.check("host_state", cases.stream().allMatch(row -> yes(row, "stateRestored") && yes(row, "lightingRestored") && yes(row, "clientArraysRestored")), "Touched host state, lighting and arrays restore");
            context.check("owned_cleanup", cases.stream().allMatch(row -> yes(row, "ownedDeleted") && yes(row, "planRetired") && yes(row, "borrowedAtlasAlive")), "Owned plans and FBO resources retire; borrowed atlas remains live");
            context.check("next_item", next.size() == 32 && next.stream().allMatch(row -> yes(row, "equal") && ((Number) row.get("differingPixels")).intValue() == 0), "All next ordinary item pixels match the pristine baseline");
            context.check("emissive_setting", originalEmissive == ForgeModContainer.allowEmissiveItems, "Each temporary branch selection restores the native setting");
            context.check("gl_error", error == GL11.GL_NO_ERROR, "No pending native GL error");
        } finally { ForgeModContainer.allowEmissiveItems = originalEmissive; }
        done = true;
    }

    @Override public boolean frame(CoverageContext context) { return done; }
    private static boolean yes(Map<String, Object> row, String name) { return Boolean.TRUE.equals(row.get(name)); }
    private static Map<String, Object> capture(String id, Map<String, Object> row) {
        var result = new LinkedHashMap<>(row); result.put("capture", "screenshots/item_transparency-" + id + ".png"); return result;
    }

    private static Map<String, Object> draw(CoverageContext context, String id, boolean emissive, boolean segmented,
                                           boolean reverse, boolean back, boolean depthWrite) throws Exception {
        Object atlas = new Object();
        TextureAtlasSprite sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/iron_block");
        var materials = List.of(new MeshMaterial("minecraft:blocks/iron_block", RED, -1, false),
            new MeshMaterial("minecraft:blocks/iron_block", BLUE, -1, segmented));
        var quads = new ArrayList<MeshQuad>();
        for (int color : reverse ? new int[]{1, 0} : new int[]{0, 1}) {
            double x0 = color == 0 ? .05 : .3, x1 = color == 0 ? .7 : .95, z = color == 0 ? .25 : .75;
            var vertices = List.of(vertex(x0, .2, z), vertex(x1, .2, z), vertex(x1, .8, z), vertex(x0, .8, z));
            quads.add(MeshQuad.of(vertices, color, Optional.empty()));
            quads.add(MeshQuad.of(List.of(vertices.get(0), vertices.get(3), vertices.get(2), vertices.get(1)), color, Optional.empty()));
        }
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, materials), atlas, Map.of("minecraft:blocks/iron_block", sprite), context::requireOwner);
        var model = new ObservedModel(plan.borrowModel(atlas));
        List<int[]> before = model.words();
        var state = new CoverageState(); var lighting = new ItemLighting();
        var arraysBefore = ItemPixelChecks.clientArrays();
        int arrayBuffer = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int packRows = GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH), packSkipRows = GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS);
        int packSkipPixels = GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS), frontFace = GL11.glGetInteger(GL11.GL_FRONT_FACE);
        boolean previousEmissive = ForgeModContainer.allowEmissiveItems;
        Framebuffer target = null; int fbo = 0, texture = 0, depth = 0;
        var result = new LinkedHashMap<String, Object>();
        GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        try {
            ForgeModContainer.allowEmissiveItems = emissive;
            target = new Framebuffer(SIZE, SIZE, true); fbo = target.framebufferObject; texture = target.framebufferTexture; depth = target.depthBuffer;
            state.configure(SIZE); target.bindFramebuffer(true);
            GlStateManager.clearColor(16 / 255f, 32 / 255f, 48 / 255f, 1); GlStateManager.clearDepth(1);
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GlStateManager.disableTexture2D(); GlStateManager.disableAlpha(); GlStateManager.enableCull();
            GlStateManager.cullFace(GlStateManager.CullFace.BACK); GL11.glFrontFace(GL11.GL_CCW);
            GlStateManager.enableBlend(); GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            GlStateManager.depthMask(depthWrite); GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            // When the native segmented path enables lighting, global white ambient
            // and vertex color material preserve the same registered RGB and alpha.
            GlStateManager.disableLight(0); GlStateManager.disableLight(1);
            GlStateManager.enableColorMaterial(); GlStateManager.colorMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_AMBIENT_AND_DIFFUSE);
            GL11.glLightModelfv(GL11.GL_LIGHT_MODEL_AMBIENT, floats(1, 1, 1, 1));
            GL11.glMaterialfv(GL11.GL_FRONT_AND_BACK, GL11.GL_EMISSION, floats(0, 0, 0, 0));
            GlStateManager.enableLighting();
            GlStateManager.matrixMode(GL11.GL_PROJECTION); GlStateManager.loadIdentity(); GlStateManager.ortho(-.6, .6, -.6, .6, -2, 2);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW); GlStateManager.loadIdentity();
            if (back) GlStateManager.rotate(180, 0, 1, 0);
            model.active = true;
            context.minecraft.getRenderItem().renderItem(new ItemStack(Items.STICK), model);
            model.active = false;
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1); GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0); GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            BufferedImage image = read();
            try {
                context.saveImage(id, image); result.put("image", imageEvidence(image));
            } finally { image.flush(); }
            var depthSample = BufferUtils.createFloatBuffer(1);
            GL11.glReadPixels(SIZE / 2, SIZE / 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depthSample);
            result.put("centerDepth", depthSample.get(0));
        } finally {
            model.active = false; ForgeModContainer.allowEmissiveItems = previousEmissive;
            if (target != null) target.deleteFramebuffer();
            GL11.glPopClientAttrib(); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, arrayBuffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, packRows); GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, packSkipRows);
            GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, packSkipPixels); GL11.glFrontFace(frontFace);
            state.close(); lighting.close(); plan.close();
        }
        result.put("id", id); result.put("emissive", emissive); result.put("segmented", segmented); result.put("reverse", reverse);
        result.put("back", back); result.put("depthWrite", depthWrite); result.put("queries", model.queries); result.put("emissions", model.emissions);
        result.put("sourceWords", before); result.put("afterWords", model.words());
        result.put("borrowedUnchanged", java.util.stream.IntStream.range(0, 4).allMatch(i -> Arrays.equals(before.get(i), model.words().get(i))));
        result.put("stateBefore", state.before()); result.put("stateAfter", CoverageState.snapshot()); result.put("stateRestored", state.restored());
        result.put("lightingRestored", lighting.restored()); result.put("clientArraysBefore", arraysBefore); result.put("clientArraysAfter", ItemPixelChecks.clientArrays());
        result.put("clientArraysRestored", arraysBefore.equals(ItemPixelChecks.clientArrays()));
        result.put("ownedIds", List.of(fbo, texture, depth)); result.put("ownedDeleted", !GL30.glIsFramebuffer(fbo) && !GL11.glIsTexture(texture) && !GL30.glIsRenderbuffer(depth));
        result.put("planRetired", !plan.isUsable(atlas));
        result.put("borrowedAtlasAlive", GL11.glIsTexture(context.minecraft.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE).getGlTextureId()));
        return result;
    }

    private static MeshVertex vertex(double x, double y, double z) { return new MeshVertex(new Point3(x, y, z), x, y); }
    private static java.nio.FloatBuffer floats(float... values) { var result = BufferUtils.createFloatBuffer(values.length); result.put(values).flip(); return result; }
    private static float[] matrix(int key) { var data = BufferUtils.createFloatBuffer(16); GL11.glGetFloatv(key, data); float[] values = new float[16]; data.get(values); return values; }
    private static BufferedImage read() {
        ByteBuffer raw = BufferUtils.createByteBuffer(SIZE * SIZE * 4); GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, raw);
        var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int offset = (y * SIZE + x) * 4;
            image.setRGB(x, SIZE - 1 - y, ((raw.get(offset + 3) & 255) << 24) | ((raw.get(offset) & 255) << 16)
                | ((raw.get(offset + 1) & 255) << 8) | (raw.get(offset + 2) & 255));
        }
        return image;
    }
    private static Map<String, Object> imageEvidence(BufferedImage image) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int color = image.getRGB(x, y);
            digest.update((byte) (color >>> 16)); digest.update((byte) (color >>> 8)); digest.update((byte) color); digest.update((byte) (color >>> 24));
        }
        return Map.of("width", SIZE, "height", SIZE, "rgbaSha256", HexFormat.of().formatHex(digest.digest()));
    }

    private static final class ObservedModel implements IBakedModel {
        final IBakedModel delegate;
        final List<ObservedQuad> quads;
        final List<Map<String, Object>> queries = new ArrayList<>(), emissions = new ArrayList<>();
        boolean active;
        ObservedModel(IBakedModel delegate) {
            this.delegate = delegate;
            quads = delegate.getQuads(null, null, 0).stream().map(quad -> new ObservedQuad(this, quad)).toList();
        }
        List<int[]> words() { return quads.stream().map(quad -> quad.raw().clone()).toList(); }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            if (active) queries.add(Map.of("bucket", side == null ? "GENERAL" : side.name(), "count", side == null ? 4 : 0));
            return side == null ? List.copyOf(quads) : List.of();
        }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return false; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return delegate.getParticleTexture(); }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private static final class ObservedQuad extends BakedQuad {
        final ObservedModel owner;
        ObservedQuad(ObservedModel owner, BakedQuad quad) {
            super(quad.getVertexData().clone(), quad.getTintIndex(), quad.getFace(), quad.getSprite(), quad.shouldApplyDiffuseLighting(), quad.getFormat());
            this.owner = owner;
        }
        int[] raw() { return super.getVertexData(); }
        @Override public int[] getVertexData() {
            if (owner != null && owner.active) {
                var callers = StackWalker.getInstance().walk(frames -> frames.skip(1).limit(24)
                    .map(frame -> Map.<String, Object>of("class", frame.getClassName(), "method", frame.getMethodName())).toList());
                if (!callers.isEmpty() && callers.getFirst().get("class").equals("net.minecraftforge.client.model.pipeline.LightUtil")
                    && callers.getFirst().get("method").equals("renderQuadColor")) {
                    var row = new LinkedHashMap<String, Object>(); row.put("quad", owner.quads.indexOf(this)); row.put("callers", callers);
                    row.put("vertexCountBefore", Tessellator.getInstance().getBuffer().getVertexCount());
                    row.put("lighting", GL11.glIsEnabled(GL11.GL_LIGHTING)); row.put("diffuse", shouldApplyDiffuseLighting());
                    row.put("blend", GL11.glIsEnabled(GL11.GL_BLEND)); row.put("depth", GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
                    row.put("depthWrite", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK)); row.put("depthFunc", GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
                    row.put("modelView", matrix(GL11.GL_MODELVIEW_MATRIX)); row.put("projection", matrix(GL11.GL_PROJECTION_MATRIX));
                    row.put("blendFactors", List.of(GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
                        GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)));
                    owner.emissions.add(row);
                }
            }
            return super.getVertexData();
        }
    }
}
