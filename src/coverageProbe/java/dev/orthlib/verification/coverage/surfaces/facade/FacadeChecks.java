package dev.orthlib.verification.coverage.surfaces.facade;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Independent exact binary-fraction vectors; no donor implementation is invoked. */
public final class FacadeChecks {
    private static final double EPSILON = 2e-7;
    private static final double EDGE = 1.0 / 256;
    private static final double FAR = 519.0 / 4096;
    private static final int[] COLORS = {0x80000000, 0x40ff0000, 0xc000ff00, 0xff0000ff};
    private static final int[] LIGHT = {0, 0x00f00020, 0x002000f0, 0x00f000f0};
    private static final int[] NORMAL = {0x5a00007f, 0x5a007f00, 0x5a7f0000, 0x5a49b749};
    private static final double[][] SOURCE_UV = {{.125, .25}, {.75, .25}, {.75, .875}, {.125, .875}};
    private static final VertexFormat FORMAT = new VertexFormat()
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.POSITION, 3))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.UBYTE, VertexFormatElement.EnumUsage.COLOR, 4))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.FLOAT, VertexFormatElement.EnumUsage.UV, 2))
            .addElement(new VertexFormatElement(1, VertexFormatElement.EnumType.SHORT, VertexFormatElement.EnumUsage.UV, 2))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.NORMAL, 3))
            .addElement(new VertexFormatElement(0, VertexFormatElement.EnumType.BYTE, VertexFormatElement.EnumUsage.PADDING, 1));

    private FacadeChecks() { }

    public static void run(CoverageContext context) throws Exception {
        context.requireOwner();
        var sprite = new OracleSprite(0);
        List<Map<String, Object>> observations = new ArrayList<>();
        boolean vectors = true, attributes = true, immutable = true, planar = true;
        int count = 0;
        for (EnumFacing side : EnumFacing.VALUES) {
            for (Vector vector : vectors()) {
                double[][] sourceXyz = map(side, vector.source);
                double[][] expectedXyz = map(side, vector.projected);
                BakedQuad source = quad(sprite, sourceXyz, side, 3, false);
                int[] snapshot = source.getVertexData().clone();
                BakedQuad actual = NativeFacadeProjection.project(source, side, plate(side));
                double[][] actualXyz = NativeFacadeProjection.positions(actual);
                double[][] expectedUv = new double[4][2];
                double[][] actualUv = new double[4][2];
                for (int vertex = 0; vertex < 4; vertex++) {
                    double[] uv = vector.remap ? wallUv(side, vector.projected[vertex]) : SOURCE_UV[vertex];
                    expectedUv[vertex] = new double[]{sprite.getMinU() + uv[0] * ((double) sprite.getMaxU() - sprite.getMinU()),
                            sprite.getMinV() + uv[1] * ((double) sprite.getMaxV() - sprite.getMinV())};
                    actualUv[vertex] = new double[]{Float.intBitsToFloat(actual.getVertexData()[vertex * 8 + 4]),
                            Float.intBitsToFloat(actual.getVertexData()[vertex * 8 + 5])};
                    attributes &= actual.getVertexData()[vertex * 8 + 3] == snapshot[vertex * 8 + 3]
                            && actual.getVertexData()[vertex * 8 + 6] == LIGHT[vertex]
                            && actual.getVertexData()[vertex * 8 + 7] == NORMAL[vertex];
                }
                boolean geometry = near(expectedXyz, actualXyz) && near(expectedUv, actualUv)
                        && near(new double[][]{normal(expectedXyz)}, new double[][]{normal(actualXyz)});
                vectors &= geometry && actual.getTintIndex() == (vector.remap ? -1 : 3);
                attributes &= actual.getFace() == source.getFace() && actual.getSprite() == sprite
                        && actual.shouldApplyDiffuseLighting() == source.shouldApplyDiffuseLighting();
                immutable &= Arrays.equals(snapshot, source.getVertexData()) && actual.getVertexData() != source.getVertexData();
                boolean admitted = meshAdmits(actualXyz);
                planar &= admitted == vector.planar;
                Map<String, Object> observation = new LinkedHashMap<>();
                observation.put("side", side.name());
                observation.put("case", vector.name);
                observation.put("source_packed", snapshot);
                observation.put("source_after_packed", source.getVertexData());
                observation.put("result_storage_distinct", actual.getVertexData() != source.getVertexData());
                observation.put("actual_packed", actual.getVertexData());
                observation.put("source_tint", source.getTintIndex());
                observation.put("source_face", source.getFace().name());
                observation.put("actual_face", actual.getFace().name());
                observation.put("source_diffuse", source.shouldApplyDiffuseLighting());
                observation.put("actual_diffuse", actual.shouldApplyDiffuseLighting());
                observation.put("plate_minimum", plate(side).minimum());
                observation.put("plate_maximum", plate(side).maximum());
                observation.put("source_xyz", sourceXyz);
                observation.put("expected_xyz", expectedXyz);
                observation.put("actual_xyz", actualXyz);
                observation.put("expected_uv", expectedUv);
                observation.put("actual_uv", actualUv);
                observation.put("expected_tint", vector.remap ? -1 : 3);
                observation.put("actual_tint", actual.getTintIndex());
                observation.put("expected_geometric_normal", normal(expectedXyz));
                observation.put("actual_geometric_normal", normal(actualXyz));
                observation.put("relative_fourth_plane_residual", residual(actualXyz));
                observation.put("mesh_quad_admitted", admitted);
                observation.put("expected_mesh_quad_admission", vector.planar);
                observation.put("expected_argb", COLORS);
                observation.put("expected_packed_light", LIGHT);
                observation.put("expected_normal_and_padding_bytes", NORMAL);
                observation.put("preserved_normal_policy", "Native per-vertex bytes; not geometric recomputation");
                observations.add(observation);
                count++;
            }
        }
        context.check("facade_projection_vectors", vectors, count + " six-axis position/UV/tint vectors; absolute tolerance " + EPSILON);
        context.check("facade_packed_attribute_preservation", attributes, "Exact per-vertex RGBA, packed light, normal/padding bytes, face/sprite/diffuse metadata");
        context.check("facade_source_immutable", immutable, "Every borrowed packed source remains byte-identical and result storage is distinct");
        context.check("facade_planarity_boundary", planar, "Planar vectors admitted; two independently specified sloped failures per axis remain native and reject MeshQuad");
        Map<String, Object> tintReport = tintChecks(context, sprite);
        Map<String, Object> collectionReport = collectionChecks(context, sprite);
        Map<String, Object> viewReport = viewChecks(context);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("numeric_tolerance", EPSILON);
        report.put("native_layout", Map.of("stride_words", 8, "position_word", 0, "rgba_word", 3,
                "uv0_word", 4, "light_word", 6, "normal_padding_word", 7));
        report.put("source_atlas_bounds", new double[]{sprite.getMinU(), sprite.getMaxU(), sprite.getMinV(), sprite.getMaxV()});
        report.put("atlas_interpolation", "Inherited TextureAtlasSprite: float subtraction, cast input to float, multiply, divide16, add minimum");
        report.put("normal_policy", "Preserve native packed per-vertex normals; geometric normals recorded separately");
        report.put("light_policy", "Packed input preserved; final flat/AO world lighting is a separate native rendering observation");
        report.put("native_light_consumer_uv1", new double[][]{{0, 0}, {64.0 / 65535, 480.0 / 65535},
                {480.0 / 65535, 64.0 / 65535}, {480.0 / 65535, 480.0 / 65535}});
        report.put("limits", List.of("No MeshDefinition sufficiency claim for arbitrary native quads",
                "No GTCEu appearance-connection compatibility claim", "No foreign callback wall-time guarantee",
                "No production facade helper or cache introduced", "Model identity refresh is not an atlas reload qualification"));
        report.put("vectors", observations);
        report.put("tint", tintReport);
        report.put("collection", collectionReport);
        report.put("view", viewReport);
        context.data("facades_numeric", report);
    }

    private static List<Vector> vectors() {
        return List.of(
                new Vector("full_front", points(0,0,0, 1,0,0, 1,1,0, 0,1,0), points(0,0,0, 1,0,0, 1,1,0, 0,1,0), false, true),
                new Vector("full_opposite", points(0,0,1, 1,0,1, 1,1,1, 0,1,1), points(0,0,FAR, 1,0,FAR, 1,1,FAR, 0,1,FAR), false, true),
                new Vector("full_wall", points(0,0,0, 0,1,0, 0,1,1, 0,0,1), points(0,0,0, 0,1,0, EDGE,1-EDGE,FAR, EDGE,EDGE,FAR), true, true),
                new Vector("inset_wall", points(.25,.125,.25, .25,.875,.25, .25,.875,.75, .25,.125,.75),
                        points(.25,.125,513.0/4096, .25,.875,513.0/4096, .25,.875,517.0/4096, .25,.125,517.0/4096), true, true),
                new Vector("partial_plane", points(.25,.125,.5, .75,.125,.5, .75,.875,.5, .25,.875,.5),
                        points(.25,.125,515.0/4096, .75,.125,515.0/4096, .75,.875,515.0/4096, .25,.875,515.0/4096), false, true),
                new Vector("sloped_affine", points(.25,.25,.3125, .75,.25,.4375, .75,.75,.4375, .25,.75,.3125),
                        points(.25,.25,1027.0/8192, .75,.25,1029.0/8192, .75,.75,1029.0/8192, .25,.75,1027.0/8192), false, true),
                new Vector("sloped_threshold_nonplanar", points(.25,.25,0, .75,.25,.25, .75,.75,.5, .25,.75,.25),
                        points(.25,.25,0, .75,.25,513.0/4096, .75,.75,515.0/4096, .25,.75,513.0/4096), false, false),
                new Vector("sloped_edge_nonplanar", points(0,.25,.25, .5,.25,.375, .75,.75,.4375, .25,.75,.3125),
                        points(EDGE,.25,513.0/4096, .5,.25,514.0/4096, .75,.75,1029.0/8192, .25,.75,1027.0/8192), false, false));
    }

    /** Canonical (u,v,inward-depth) bases use u cross v = outward normal. */
    private static double[] map(EnumFacing side, double[] value) {
        double u = value[0], v = value[1], d = value[2];
        return switch (side) {
            case DOWN -> new double[]{u, d, v};
            case UP -> new double[]{v, 1-d, u};
            case NORTH -> new double[]{v, u, d};
            case SOUTH -> new double[]{u, v, 1-d};
            case WEST -> new double[]{d, v, u};
            case EAST -> new double[]{1-d, u, v};
        };
    }

    private static double[][] map(EnumFacing side, double[][] values) {
        double[][] result = new double[4][];
        for (int i = 0; i < 4; i++) result[i] = map(side, values[i]);
        return result;
    }

    /** Explicit global-plane UV table, independent of projection's axis-selection implementation. */
    private static double[] wallUv(EnumFacing side, double[] p) {
        return switch (side) {
            case DOWN, WEST -> new double[]{p[2], p[1]};
            case UP -> new double[]{p[1], 1-p[2]};
            case NORTH -> new double[]{p[1], p[2]};
            case SOUTH -> new double[]{p[1], 1-p[2]};
            case EAST -> new double[]{1-p[2], p[1]};
        };
    }

    private static Bounds3 plate(EnumFacing side) {
        return switch (side) {
            case DOWN -> Bounds3.of(0,0,0,1,.125,1);
            case UP -> Bounds3.of(0,.875,0,1,1,1);
            case NORTH -> Bounds3.of(0,0,0,1,1,.125);
            case SOUTH -> Bounds3.of(0,0,.875,1,1,1);
            case WEST -> Bounds3.of(0,0,0,.125,1,1);
            case EAST -> Bounds3.of(.875,0,0,1,1,1);
        };
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, double[][] xyz, EnumFacing face, int tint, boolean display) {
        int[] data = new int[32];
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = vertex * 8;
            for (int axis = 0; axis < 3; axis++) data[base + axis] = Float.floatToRawIntBits((float) xyz[vertex][axis]);
            int argb = display ? 0xffffffff : COLORS[vertex];
            data[base + 3] = (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
            data[base + 4] = Float.floatToRawIntBits(sprite.getInterpolatedU(SOURCE_UV[vertex][0] * 16));
            data[base + 5] = Float.floatToRawIntBits(sprite.getInterpolatedV(SOURCE_UV[vertex][1] * 16));
            data[base + 6] = display ? 0x00f000f0 : LIGHT[vertex];
            data[base + 7] = display ? (face.getXOffset() * 127 & 255) | (face.getYOffset() * 127 & 255) << 8
                    | (face.getZOffset() * 127 & 255) << 16 : NORMAL[vertex];
        }
        return new BakedQuad(data, tint, face, sprite, display || face.getIndex() % 2 == 0, FORMAT);
    }

    private static Map<String, Object> tintChecks(CoverageContext context, TextureAtlasSprite sprite) {
        int[] calls = {0};
        BakedQuad source = quad(sprite, map(EnumFacing.NORTH, vectors().getFirst().source), EnumFacing.NORTH, 3, false);
        int[] original = source.getVertexData().clone();
        BakedQuad tinted = NativeFacadeProjection.resolveItemTint(source, index -> { calls[0]++; return 0x004080c0; });
        int tintCalls = calls[0];
        int[] expectedPacked = {0x80000000, 0x40000040, 0xc0008000, 0xffc00000};
        boolean pass = calls[0] == 1 && tinted.getTintIndex() == 3 && Arrays.equals(original, source.getVertexData());
        for (int vertex = 0; vertex < 4; vertex++) pass &= tinted.getVertexData()[vertex * 8 + 3] == expectedPacked[vertex];
        BakedQuad wall = NativeFacadeProjection.project(quad(sprite, map(EnumFacing.NORTH, vectors().get(2).source), EnumFacing.NORTH, 3, false),
                EnumFacing.NORTH, plate(EnumFacing.NORTH));
        BakedQuad untinted = NativeFacadeProjection.resolveItemTint(wall, index -> { calls[0]++; return 0; });
        pass &= calls[0] == 1 && untinted.getTintIndex() == -1 && Arrays.equals(wall.getVertexData(), untinted.getVertexData());
        context.check("facade_tint_resolution", pass, "Native item tint 0x004080c0 multiplies RGB, keeps source alpha; remapped wall -1 skips lookup");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("lookup_argb", 0x004080c0);
        report.put("source_tint", source.getTintIndex());
        report.put("result_tint", tinted.getTintIndex());
        report.put("source_packed", original);
        report.put("source_after_packed", source.getVertexData());
        report.put("result_packed", tinted.getVertexData());
        report.put("lookup_calls_after_tint", tintCalls);
        report.put("wall_tint", wall.getTintIndex());
        report.put("wall_source_packed", wall.getVertexData());
        report.put("wall_result_packed", untinted.getVertexData());
        report.put("lookup_calls_after_wall", calls[0]);
        return report;
    }

    private static Map<String, Object> collectionChecks(CoverageContext context, TextureAtlasSprite sprite) {
        var collector = new NativeFacadeModel.Collector();
        var input = new ArrayList<BakedQuad>();
        for (int index = 0; index < 7; index++) input.add(quad(sprite, map(EnumFacing.NORTH, vectors().getFirst().source), EnumFacing.NORTH, index, true));
        var buckets = new BucketModel(input, sprite, true);
        IBlockState state = Blocks.STONE.getDefaultState();
        NativeFacadeModel snapshot = collector.collect(() -> buckets, state, 71, EnumFacing.NORTH, plate(EnumFacing.NORTH));
        List<String> initialRequests = List.copyOf(buckets.requests);
        boolean aggregate = buckets.calls == 7 && snapshot.allQuads().size() == 7 && snapshot.isAmbientOcclusion();
        for (int i = 0; i < 7; i++) aggregate &= snapshot.allQuads().get(i).getTintIndex() == i;
        for (EnumFacing side : EnumFacing.VALUES) aggregate &= snapshot.getQuads(state, side, 71).isEmpty();
        context.check("facade_general_and_face_quads", aggregate, "General then DOWN/UP/NORTH/SOUTH/WEST/EAST; projected snapshot emits all through general bucket");
        TextureAtlasSprite replacement = new OracleSprite(.125);
        BakedQuad changed = quad(replacement, map(EnumFacing.NORTH, vectors().getFirst().source), EnumFacing.NORTH, 19, true);
        NativeFacadeModel refreshed = collector.collect(() -> new NativeFacadeModel(List.of(changed), replacement, false),
                state, 71, EnumFacing.NORTH, plate(EnumFacing.NORTH));
        context.check("facade_visual_inputs_no_cache", refreshed.allQuads().size() == 1 && refreshed.allQuads().getFirst().getTintIndex() == 19
                        && refreshed.getParticleTexture() == replacement && !refreshed.isAmbientOcclusion()
                        && refreshed.allQuads().getFirst().getVertexData()[4] != snapshot.allQuads().getFirst().getVertexData()[4]
                        && snapshot.getParticleTexture() == sprite,
                "Same block/state/seed with new override, tint, AO and sprite identity creates fresh projected data; old snapshot stable");
        boolean reentrantRejected = rejects(() -> collector.collect(() -> collector.collect(() -> buckets, state, 71,
                EnumFacing.NORTH, plate(EnumFacing.NORTH)), state, 71, EnumFacing.NORTH, plate(EnumFacing.NORTH)));
        int recoveryCount = collector.collect(() -> buckets, state, 71, EnumFacing.NORTH, plate(EnumFacing.NORTH)).allQuads().size();
        List<BakedQuad> excess = java.util.Collections.nCopies(1025, changed);
        boolean excessRejected = rejects(() -> collector.collect(() -> new NativeFacadeModel(excess, replacement, false), state, 71,
                EnumFacing.NORTH, plate(EnumFacing.NORTH)));
        context.check("facade_model_callback_bounds", reentrantRejected && recoveryCount == 7 && excessRejected,
                "Reentrant model lookup and >1024 native quads reject; collector recovers after callback exception");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("initial_bucket_requests", initialRequests);
        report.put("initial_quad_count", snapshot.allQuads().size());
        report.put("initial_tints", snapshot.allQuads().stream().map(BakedQuad::getTintIndex).toList());
        report.put("initial_ao", snapshot.isAmbientOcclusion());
        report.put("refresh_quad_count", refreshed.allQuads().size());
        report.put("refresh_tints", refreshed.allQuads().stream().map(BakedQuad::getTintIndex).toList());
        report.put("refresh_ao", refreshed.isAmbientOcclusion());
        report.put("old_uv_word", snapshot.allQuads().getFirst().getVertexData()[4]);
        report.put("new_uv_word", refreshed.allQuads().getFirst().getVertexData()[4]);
        report.put("old_sprite_bounds", new double[]{sprite.getMinU(),sprite.getMaxU(),sprite.getMinV(),sprite.getMaxV()});
        report.put("new_sprite_bounds", new double[]{replacement.getMinU(),replacement.getMaxU(),replacement.getMinV(),replacement.getMaxV()});
        report.put("old_snapshot_retained_original_sprite", snapshot.getParticleTexture() == sprite);
        report.put("refreshed_sprite_is_replacement", refreshed.getParticleTexture() == replacement);
        report.put("reentrant_rejections", reentrantRejected ? 1 : 0);
        report.put("excess_input_quads", excess.size());
        report.put("excess_rejections", excessRejected ? 1 : 0);
        report.put("post_exception_recovery_quad_count", recoveryCount);
        return report;
    }

    private static Map<String, Object> viewChecks(CoverageContext context) {
        BlockPos base = new BlockPos(-9,64,-7);
        ViewWorld world = new ViewWorld();
        boolean baseAndBounds = true, lighting = true;
        List<Map<String, Object>> lightRows = new ArrayList<>();
        int outsideRejected = 0;
        for (EnumFacing side : EnumFacing.VALUES) {
            var view = new BoundedFacadeView(world, base, side, Blocks.STONE.getDefaultState());
            baseAndBounds &= view.getBlockState(new BlockPos(base.getX(),base.getY(),base.getZ())) == Blocks.STONE.getDefaultState();
            baseAndBounds &= view.getBlockState(base.offset(side)) == Blocks.DIRT.getDefaultState();
            BlockPos inward = base.offset(side.getOpposite()), outward = base.offset(side);
            int inwardValue = view.getCombinedLight(inward, 7);
            BlockPos inwardDelegated = world.lastLight;
            int outwardValue = view.getCombinedLight(outward, 7);
            BlockPos outwardDelegated = world.lastLight;
            int baseValue = view.getCombinedLight(base, 7);
            lighting &= inwardValue == world.light(base) && inwardDelegated.equals(base);
            lighting &= outwardValue == world.light(outward) && outwardDelegated.equals(outward);
            lighting &= baseValue == world.light(base) && world.lastMinimum == 7;
            int before = world.delegated;
            boolean outside = rejects(() -> view.getBlockState(base.add(2,0,0)));
            if (outside) outsideRejected++;
            baseAndBounds &= outside && world.delegated == before;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("side", side.name());
            row.put("inward_request", xyz(inward));
            row.put("inward_delegated", xyz(inwardDelegated));
            row.put("inward_value", inwardValue);
            row.put("outward_request", xyz(outward));
            row.put("outward_delegated", xyz(outwardDelegated));
            row.put("outward_value", outwardValue);
            row.put("base_value", baseValue);
            row.put("minimum_light", world.lastMinimum);
            row.put("outside_delegate_calls_before", before);
            row.put("outside_delegate_calls_after", world.delegated);
            lightRows.add(row);
        }
        var budget = new BoundedFacadeView(world, base, EnumFacing.NORTH, Blocks.STONE.getDefaultState());
        for (int i = 0; i < 128; i++) budget.getBlockState(base);
        boolean budgetRejected = rejects(() -> budget.getBlockState(base));
        baseAndBounds &= budgetRejected && budget.calls() == 128;
        context.check("facade_bounded_view", baseAndBounds, "Coordinate-equal base override, radius-one footprint before delegate calls, 128-call budget; no GTCEu appearance policy inferred");
        context.check("facade_light_view_six_axes", lighting, "Inward sample redirects to base; outward/base samples and minimum-light argument preserved on all six sides at negative X/Z");
        var view = new BoundedFacadeView(world, base, EnumFacing.NORTH, Blocks.STONE.getDefaultState());
        world.onState = () -> view.getBlockState(base.south());
        boolean nestedRejected = rejects(() -> view.getBlockState(base.north()));
        world.onState = null;
        boolean recovered = view.getBlockState(base.north()) == Blocks.DIRT.getDefaultState();
        context.check("facade_view_reentrant_callback", nestedRejected && recovered, "Nested delegate read rejects precisely; finally restores view for a subsequent independent read");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("base", xyz(base));
        report.put("world_light_formula", "((y & 15) << 20) | ((x & 15) << 4)");
        report.put("light_rows", lightRows);
        report.put("outside_rejections", outsideRejected);
        report.put("budget_admitted_calls", budget.calls());
        report.put("budget_rejections", budgetRejected ? 1 : 0);
        report.put("reentrant_rejections", nestedRejected ? 1 : 0);
        report.put("post_exception_recovered_dirt", recovered);
        return report;
    }

    private static int[] xyz(BlockPos position) { return new int[]{position.getX(),position.getY(),position.getZ()}; }

    /** Real native renderer may consume this six-face projected cuboid, with either flat or AO model policy. */
    public static IBakedModel representative(TextureAtlasSprite sprite) { return representative(sprite, true); }
    public static IBakedModel representative(TextureAtlasSprite sprite, boolean ao) {
        List<BakedQuad> output = new ArrayList<>();
        for (EnumFacing face : EnumFacing.VALUES) {
            BakedQuad source = quad(sprite, map(face, vectors().getFirst().source), face, -1, true);
            output.add(NativeFacadeProjection.project(source, EnumFacing.NORTH, plate(EnumFacing.NORTH)));
        }
        return new NativeFacadeModel(output, sprite, ao);
    }

    /** Named native models for caller-owned six-view framebuffer capture, including both nonplanar cases. */
    public static Map<String, IBakedModel> representatives(TextureAtlasSprite sprite) {
        Map<String, IBakedModel> result = new LinkedHashMap<>();
        for (EnumFacing side : EnumFacing.VALUES) {
            for (Vector vector : vectors()) {
                BakedQuad source = quad(sprite, map(side, vector.source), side, -1, true);
                BakedQuad projected = NativeFacadeProjection.project(source, side, plate(side));
                result.put(side.name().toLowerCase(java.util.Locale.ROOT) + "_" + vector.name,
                        new NativeFacadeModel(List.of(projected), sprite, true));
            }
            BakedQuad source = quad(sprite, map(side, vectors().getFirst().source), side, 3, true);
            BakedQuad tinted = NativeFacadeProjection.resolveItemTint(NativeFacadeProjection.project(source, side, plate(side)),
                    index -> 0xff4080c0);
            result.put(side.name().toLowerCase(java.util.Locale.ROOT) + "_tinted_front",
                    new NativeFacadeModel(List.of(tinted), sprite, true));
        }
        return java.util.Collections.unmodifiableMap(result);
    }

    private static boolean meshAdmits(double[][] points) {
        var vertices = new ArrayList<MeshVertex>();
        for (double[] p : points) vertices.add(new MeshVertex(new Point3(p[0],p[1],p[2]), 0, 0));
        try { MeshQuad.of(vertices, 0, Optional.empty()); return true; }
        catch (IllegalArgumentException expected) { return false; }
    }

    private static double[] normal(double[][] p) {
        double ax=p[1][0]-p[0][0], ay=p[1][1]-p[0][1], az=p[1][2]-p[0][2];
        double bx=p[2][0]-p[0][0], by=p[2][1]-p[0][1], bz=p[2][2]-p[0][2];
        double x=ay*bz-az*by, y=az*bx-ax*bz, z=ax*by-ay*bx;
        double length=Math.sqrt(x*x+y*y+z*z);
        return new double[]{x/length,y/length,z/length};
    }

    private static double residual(double[][] p) {
        double extent=0;
        for (double[] v : p) for (int i=0;i<3;i++) extent=Math.max(extent,Math.abs(v[i]-p[0][i]));
        double[] n=normal(p);
        return (n[0]*(p[3][0]-p[0][0])+n[1]*(p[3][1]-p[0][1])+n[2]*(p[3][2]-p[0][2]))/extent;
    }

    private static boolean near(double[][] expected, double[][] actual) {
        for (int row=0;row<expected.length;row++) for(int column=0;column<expected[row].length;column++)
            if (!Double.isFinite(actual[row][column]) || Math.abs(expected[row][column]-actual[row][column])>EPSILON) return false;
        return true;
    }

    private static boolean rejects(Runnable operation) {
        try { operation.run(); return false; }
        catch (IllegalArgumentException | IllegalStateException expected) { return true; }
    }

    private static double[][] points(double... components) {
        double[][] result=new double[4][3];
        for(int i=0;i<12;i++) result[i/3][i%3]=components[i];
        return result;
    }

    private record Vector(String name, double[][] source, double[][] projected, boolean remap, boolean planar) { }

    private static final class OracleSprite extends TextureAtlasSprite {
        OracleSprite(double offset) {
            super("orthlib_coverage_probe:facade_oracle");
            setIconWidth(16);
            setIconHeight(32);
            initSprite(64,128,16+(int)(offset*64),16,false);
        }
    }

    private static final class BucketModel implements IBakedModel {
        final List<BakedQuad> quads;
        final TextureAtlasSprite sprite;
        final boolean ao;
        int calls;
        final List<String> requests = new ArrayList<>();
        BucketModel(List<BakedQuad> quads, TextureAtlasSprite sprite, boolean ao) { this.quads=quads; this.sprite=sprite; this.ao=ao; }
        @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) {
            calls++;
            requests.add(side == null ? "GENERAL" : side.name());
            return List.of(quads.get(side==null?0:side.getIndex()+1));
        }
        @Override public boolean isAmbientOcclusion() { return ao; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return sprite; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private static final class ViewWorld implements IBlockAccess {
        int delegated, lastMinimum;
        BlockPos lastLight;
        Runnable onState;
        int light(BlockPos p) { return ((p.getY()&15)<<20)|((p.getX()&15)<<4); }
        @Override public IBlockState getBlockState(BlockPos p) { delegated++; if(onState!=null) onState.run(); return Blocks.DIRT.getDefaultState(); }
        @Override public int getCombinedLight(BlockPos p,int minimum) { delegated++; lastLight=p; lastMinimum=minimum; return light(p); }
        @Override public TileEntity getTileEntity(BlockPos p) { delegated++; return null; }
        @Override public boolean isAirBlock(BlockPos p) { delegated++; return false; }
        @Override public int getStrongPower(BlockPos p,EnumFacing side) { delegated++; return 0; }
        @Override public WorldType getWorldType() { delegated++; return WorldType.DEFAULT; }
        @Override public Biome getBiome(BlockPos p) { delegated++; return Biomes.PLAINS; }
        @Override public boolean isSideSolid(BlockPos p,EnumFacing side,boolean fallback) { delegated++; return true; }
    }
}
