package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.api.geometry.Point3;
import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshEmission;
import dev.orthlib.client.mesh.MeshFailure;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import dev.orthlib.verification.r3.CoverCases;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Complete finite cover-policy input corpus through actual native mesh packing and emission. */
public final class CoverNativeChecks {
    private CoverNativeChecks() { }

    public static void run(CoverageContext context) throws Exception {
        context.requireOwner();
        Object atlas = context.minecraft.getTextureMapBlocks();
        Map<String, TextureAtlasSprite> sprites = sprites(context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/iron_block"),
                context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone"));
        BufferedImage sheet = new BufferedImage(1536, 1536, BufferedImage.TYPE_INT_ARGB);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean packing = true, extents = true, colors = true, emission = true, state = true, stale = true;
        int rendered = 0, collisions = 0, plates = 0, fronts = 0, backs = 0;
        for (CoverCases.Case example : CoverCases.cases()) {
            var input = example.input(); var fixture = example.fixture();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", example.id()); row.put("input", input);
            row.put("expected_plate_quads", example.expectedPlateQuads());
            row.put("expected_front_quads", example.expectedFrontQuads());
            row.put("expected_back_quads", example.expectedBackQuads());
            row.put("collision", fixture.collisionBounds().map(b -> new double[]{b.minimum().x(), b.minimum().y(), b.minimum().z(),
                    b.maximum().x(), b.maximum().y(), b.maximum().z()}).orElse(null));
            if (fixture.collisionBounds().isPresent()) collisions++;
            plates += example.expectedPlateQuads(); fronts += example.expectedFrontQuads(); backs += example.expectedBackQuads();
            if (fixture.mesh().isEmpty()) {
                row.put("native_quads", List.of()); row.put("vertices", 0); row.put("render_case", null); row.put("tile", -1);
                rows.add(row); continue;
            }
            MeshPlan plan = MeshPlan.bake(fixture.mesh().orElseThrow(), atlas, sprites, context::requireOwner);
            BlockRenderLayer oldLayer = MinecraftForgeClient.getRenderLayer();
            try {
                ForgeHooksClient.setRenderLayer(BlockRenderLayer.valueOf(input.layer().name()));
                var model = plan.borrowModel(atlas);
                List<BakedQuad> quads = model.getQuads(Blocks.STONE.getDefaultState(), null, 19);
                List<Map<String, Object>> packed = new ArrayList<>();
                packing &= quads.size() == example.expectedPlateQuads() + example.expectedFrontQuads() + example.expectedBackQuads();
                for (int index = 0; index < quads.size(); index++) {
                    BakedQuad quad = quads.get(index);
                    String role = index < example.expectedPlateQuads() ? "plate" : index == example.expectedPlateQuads() ? "front" : "back";
                    packed.add(Map.of("role", role, "face", quad.getFace().name(), "words", quad.getVertexData().clone()));
                    int wanted = role.equals("plate") ? input.plateArgb() : 0xffffffff;
                    int nativeColor = (wanted & 0xff00ff00) | ((wanted >>> 16) & 255) | ((wanted & 255) << 16);
                    for (int vertex = 0; vertex < 4; vertex++) colors &= quad.getVertexData()[vertex * 7 + 3] == nativeColor;
                    packing &= quad.getVertexData().length == 28 && quad.getTintIndex() == -1 && quad.shouldApplyDiffuseLighting();
                }
                if (example.expectedPlateQuads() > 0) extents &= extent(quads.subList(0, example.expectedPlateQuads()), CoverCases.expectedPlateExtent(input.side(), input.thickness()));
                extents &= extent(List.of(quads.get(example.expectedPlateQuads())), CoverCases.expectedFrontExtent(input.side()));
                if (example.expectedBackQuads() > 0) extents &= extent(List.of(quads.getLast()), CoverCases.expectedBackExtent(input.side()));
                // Explicit owner-supplied request identity for this direct emitter. It is not a native chunk task token.
                Object request = example, replacement = new Object();
                var capture = new MeshCapture(new MeshCapture.Identity(request, context.minecraft.world, atlas), context::requireOwner,
                        () -> new MeshCapture.Identity(replacement, context.minecraft.world, atlas));
                MeshEmission rejected = plan.emit(capture, null, null, null, null, null, true, false, 19);
                stale &= rejected instanceof MeshEmission.Rejected failure && failure.reason() == MeshFailure.REQUEST_CHANGED;
                var result = SurfaceCapture.model(context, model, Blocks.STONE.getDefaultState(), context.origin.up(5),
                        EnumFacing.valueOf(input.side().name()), 64);
                try {
                    emission &= result.vertices() == quads.size() * 4 && result.foreground() > 100;
                    state &= result.restored();
                    SurfaceCapture.tile(sheet, result.image(), rendered, 24);
                    row.put("native_quads", packed); row.put("vertices", result.vertices()); row.put("tile", rendered);
                    row.put("render_case", "cover_" + example.id()); row.put("pixel_sha256", SurfaceCapture.pixelHash(result.image()));
                    row.put("foreground", result.foreground());
                    row.put("capture_state_restored", result.restored());
                    row.put("native_light_words", lightWords(result.packed()));
                    row.put("request_rejection", ((MeshEmission.Rejected) rejected).reason().name());
                } finally { result.image().flush(); }
                rendered++;
            } finally {
                ForgeHooksClient.setRenderLayer(oldLayer);
                state &= MinecraftForgeClient.getRenderLayer() == oldLayer;
                plan.close();
            }
            rows.add(row);
        }
        try { context.saveImage("covers", sheet); } finally { sheet.flush(); }
        context.check("cover_native_inventory", rows.size() == 2304 && rendered == 576 && collisions == 768 && plates == 2304 && fronts == 576 && backs == 48,
                "2304 finite policy inputs; 576 drawable native cases, 2304 plates/576 fronts/48 backs, 768 collision bounds");
        context.check("cover_native_packing", packing, "ITEM quad format, native face, tint and diffuse fields retained");
        context.check("cover_native_extents", extents, "All six planes and all positive plate thicknesses checked against independent extent tables");
        context.check("cover_native_colors", colors, "Native ABGR words distinguish plate paint and unpainted front/back");
        context.check("cover_native_emission", emission, "Every drawable policy case emitted to native BLOCK buffer and read back from its framebuffer tile");
        context.check("cover_request_admission", stale, "Every direct owner request rejected after identity replacement before any renderer or buffer access");
        context.check("cover_layer_state_restored", state, "Native layer restored in finally; each owned capture restored touched GL state and deleted owned attachments");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema", 1); report.put("rows", rows); report.put("tile_size", 64); report.put("columns", 24);
        report.put("rendered", rendered); report.put("background_argb", SurfaceCapture.BACKGROUND);
        report.put("capture_scope", "direct native renderer over an actual WorldClient; no native chunk request identity is inferred");
        report.put("plate_sprite", sprite(sprites.get("orthlib:verification/cover-plate")));
        report.put("front_sprite", sprite(sprites.get("orthlib:verification/cover-front")));
        report.put("exception_exit", failureExit(context, sprites.get("orthlib:verification/cover-front")));
        context.data("covers_native", report);
    }

    private static Map<String, Object> failureExit(CoverageContext context, TextureAtlasSprite sprite) throws Exception {
        Map<String, Object> before = CoverageState.snapshot(), extraBefore = SurfaceCapture.ExtraState.snapshot();
        BlockRenderLayer old = MinecraftForgeClient.getRenderLayer();
        boolean observed = false;
        try {
            ForgeHooksClient.setRenderLayer(BlockRenderLayer.TRANSLUCENT);
            SurfaceCapture.model(context, new ThrowingCover(sprite), Blocks.STONE.getDefaultState(), context.origin.up(5), EnumFacing.NORTH, 64);
        } catch (ExpectedExit expected) { observed = true; }
        finally { ForgeHooksClient.setRenderLayer(old); }
        boolean restored = before.equals(CoverageState.snapshot()) && extraBefore.equals(SurfaceCapture.ExtraState.snapshot())
                && MinecraftForgeClient.getRenderLayer() == old;
        context.check("cover_exception_exit", observed && restored,
                "A native cover model callback failure propagates while the caller restores its layer, buffer, framebuffer and touched GL state");
        return Map.of("observed", observed, "layer_before", String.valueOf(old), "layer_after", String.valueOf(MinecraftForgeClient.getRenderLayer()),
                "state_before", before, "state_after", CoverageState.snapshot(), "extra_before", extraBefore,
                "extra_after", SurfaceCapture.ExtraState.snapshot(), "restored", restored);
    }
    private static final class ExpectedExit extends RuntimeException { }
    private record ThrowingCover(TextureAtlasSprite sprite) implements IBakedModel {
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { throw new ExpectedExit(); }
        @Override public boolean isAmbientOcclusion() { return false; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    public static Map<String, TextureAtlasSprite> sprites(TextureAtlasSprite plate, TextureAtlasSprite front) {
        return Map.of("orthlib:verification/cover-plate", plate, "orthlib:verification/cover-front", front);
    }
    private static Map<String, Object> sprite(TextureAtlasSprite value) {
        return Map.of("name", value.getIconName(), "min_u", value.getMinU(), "max_u", value.getMaxU(), "min_v", value.getMinV(), "max_v", value.getMaxV());
    }
    private static int[] lightWords(int[] packed) {
        return java.util.stream.IntStream.range(0, packed.length / 7).map(vertex -> packed[vertex * 7 + 6]).distinct().sorted().toArray();
    }
    private static boolean extent(List<BakedQuad> quads, CoverCases.Extent expected) {
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (BakedQuad quad : quads) for (int vertex = 0; vertex < 4; vertex++) for (int axis = 0; axis < 3; axis++) {
            double value = Float.intBitsToFloat(quad.getVertexData()[vertex * 7 + axis]);
            min[axis] = Math.min(min[axis], value); max[axis] = Math.max(max[axis], value);
        }
        Point3 a = expected.minimum(), b = expected.maximum();
        return near(min[0], a.x()) && near(min[1], a.y()) && near(min[2], a.z())
                && near(max[0], b.x()) && near(max[1], b.y()) && near(max[2], b.z());
    }
    private static boolean near(double a, double b) { return Math.abs(a - b) <= 1e-6; }
}
