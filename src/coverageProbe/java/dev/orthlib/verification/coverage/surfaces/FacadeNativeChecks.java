package dev.orthlib.verification.coverage.surfaces;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.surfaces.facade.FacadeChecks;
import dev.orthlib.verification.coverage.surfaces.facade.NativeFacadeModel;
import dev.orthlib.verification.coverage.surfaces.facade.BoundedFacadeView;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.ForgeModContainer;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every declared projected-native model rendered in both native lighting paths and six views. */
public final class FacadeNativeChecks {
    private FacadeNativeChecks() { }
    public static void run(CoverageContext context) throws Exception {
        FacadeChecks.run(context);
        context.check("facade_native_pipeline", ForgeModContainer.forgeLightPipelineEnabled,
                "Selected supplied Forge native lighter accepts per-vertex native formats; disabled vanilla-stride fallback is outside this fixture profile");
        var sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone");
        Map<String, IBakedModel> models = FacadeChecks.representatives(sprite);
        BufferedImage sheet = new BufferedImage(1152, 2304, BufferedImage.TYPE_INT_ARGB);
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> diagnostics = new ArrayList<>();
        List<String> emissionFailures = new ArrayList<>(), invisibleModels = new ArrayList<>();
        boolean emission = true, states = true, visible = true;
        int tile = 0;
        for (var entry : models.entrySet()) {
            int modelForeground = 0;
            int firstTile = tile;
            boolean modelEmission = true, modelState = true;
            List<String> modelFailures = new ArrayList<>();
            var source = entry.getValue();
            for (boolean smooth : List.of(false, true)) {
                IBakedModel model = new NativeFacadeModel(source.getQuads(Blocks.STONE.getDefaultState(), null, 19), sprite, smooth);
                for (EnumFacing view : EnumFacing.VALUES) {
                    var attachment = EnumFacing.valueOf(entry.getKey().substring(0, entry.getKey().indexOf('_')).toUpperCase(java.util.Locale.ROOT));
                    var access = new BoundedFacadeView(context.minecraft.world, context.origin.up(5), attachment, Blocks.STONE.getDefaultState());
                    Framing framing = framing(entry.getKey(), source, view);
                    var result = SurfaceCapture.model(context, model, Blocks.STONE.getDefaultState(), context.origin.up(5), view, 64, access, framing.projection());
                    try {
                        String id = "facade_" + entry.getKey() + "_" + (smooth ? "smooth" : "flat") + "_" + view.name().toLowerCase(java.util.Locale.ROOT);
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("id", id); row.put("model", entry.getKey()); row.put("smooth", smooth); row.put("view", view.name());
                        row.put("tile", tile); row.put("vertices", result.vertices()); row.put("block_words", result.packed());
                        row.put("foreground", result.foreground()); row.put("pixel_sha256", SurfaceCapture.pixelHash(result.image()));
                        row.put("view_reads", access.calls());
                        row.put("capture_state_restored", result.restored());
                        row.put("framing_policy", framing.policy()); row.put("frustum", framing.projection().bounds());
                        row.put("projected_extent", framing.projectedExtent());
                        SurfaceCapture.tile(sheet, result.image(), tile++, 18); rows.add(row);
                        boolean emitted = result.vertices() == 4 && result.packed().length == 28 && access.calls() > 0 && access.calls() <= 128;
                        if (!emitted) { emissionFailures.add(id); modelFailures.add(id); }
                        emission &= emitted; modelEmission &= emitted; modelState &= result.restored();
                        states &= result.restored(); modelForeground += result.foreground();
                    } finally { result.image().flush(); }
                }
            }
            visible &= modelForeground > 50;
            if (modelForeground <= 50) invisibleModels.add(entry.getKey());
            diagnostics.add(Map.of("model", entry.getKey(), "first_tile", firstTile, "tiles", tile - firstTile,
                    "foreground", modelForeground, "visible", modelForeground > 50, "emission_valid", modelEmission,
                    "state_restored", modelState, "emission_failure_cases", modelFailures));
        }
        try { context.saveImage("facades", sheet); } finally { sheet.flush(); }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("schema", 1); report.put("rows", rows); report.put("tile_size", 64); report.put("columns", 18);
        report.put("background_argb", SurfaceCapture.BACKGROUND);
        report.put("forge_light_pipeline_enabled", ForgeModContainer.forgeLightPipelineEnabled);
        report.put("model_diagnostics", diagnostics);
        report.put("emission_valid", emission); report.put("visibility_valid", visible); report.put("state_restored", states);
        report.put("framing_scope", "Only face-on inset_wall views fit their projected X/Y bounds independently with one-eighth margins; diagnostic magnification, not native world appearance. Edge-on views and all other models retain unit-block framing.");
        report.put("scope", "Native consumer adapter preserves arbitrary native attributes; this is not an expansion of MeshDefinition planar/uniform-material contracts");
        // Preserve every bounded raw row even when an aggregate assertion fails.
        context.data("facades_native", report);
        context.check("facade_native_inventory", models.size() == 54 && rows.size() == 648,
                "54 projected native models, flat/smooth renderer paths, six cardinal views; each tile is an actual framebuffer readback");
        context.check("facade_native_emission", emission && visible,
                "Exact native emission and per-model visibility; emission failures=" + emissionFailures.size()
                        + ", first=" + emissionFailures.stream().limit(8).toList() + "; invisible=" + invisibleModels);
        context.check("facade_native_state_restored", states, "All 648 native upload/capture scopes restore touched state and delete their owned attachments");
    }

    private record Framing(String policy, SurfaceCapture.Projection projection, double[] projectedExtent) { }

    private static Framing framing(String name, IBakedModel source, EnumFacing view) {
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        for (BakedQuad quad : source.getQuads(Blocks.STONE.getDefaultState(), null, 19)) {
            int stride = quad.getFormat().getIntegerSize();
            for (int vertex = 0; vertex < 4; vertex++) {
                double x = Float.intBitsToFloat(quad.getVertexData()[vertex * stride]) - .5;
                double y = Float.intBitsToFloat(quad.getVertexData()[vertex * stride + 1]) - .5;
                double z = Float.intBitsToFloat(quad.getVertexData()[vertex * stride + 2]) - .5;
                double sx = switch (view) { case NORTH -> -x; case SOUTH, UP, DOWN -> x; case WEST -> z; case EAST -> -z; };
                double sy = switch (view) { case UP -> -z; case DOWN -> z; default -> y; };
                minX = Math.min(minX, sx); maxX = Math.max(maxX, sx);
                minY = Math.min(minY, sy); maxY = Math.max(maxY, sy);
            }
        }
        double[] extent = {minX, maxX, minY, maxY};
        double width = maxX - minX, height = maxY - minY;
        if (name.endsWith("_inset_wall") && width > 0 && height > 0) {
            return new Framing("inset_wall_fit_xy", new SurfaceCapture.Projection(minX - width / 8, maxX + width / 8,
                    minY - height / 8, maxY + height / 8), extent);
        }
        return new Framing("unit_block", SurfaceCapture.UNIT_BLOCK, extent);
    }
}
