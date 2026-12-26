package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.client.mesh.MeshPlan;
import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.common.ForgeModContainer;

import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Native direct-buffer lighting observations. Finite views deliberately control
 * lighting inputs; their rows do not claim live chunk-worker publication. One
 * separate row uses the actual current client world without a view wrapper.
 */
public final class NativeLightingCases {
    private static final int MATERIAL = 0x7F9FC76D;
    private static final int TINT_A = 0x31B347D5;
    private static final int TINT_B = 0xCCE3AF29;
    private static final long SEED = 0x4C49474854L;

    private NativeLightingCases() { }

    /**
     * The registered tint callback increments tintCalls, consumes throwTint with
     * getAndSet(false), throws when requested, and otherwise returns tintColor.
     * This method restores the callback controls, ambient-occlusion setting and
     * every owned model, including when a native assertion is negative.
     */
    public static void run(CoverageContext context, Object atlas, IBlockState tintState,
                           BlockPos position, AtomicInteger tintCalls, AtomicInteger tintColor,
                           AtomicBoolean throwTint) throws Exception {
        context.requireOwner();
        var rows = new ArrayList<Map<String, Object>>();
        var assertions = new ArrayList<Assertion>();
        var summary = new LinkedHashMap<String, Object>();
        int initialTint = tintColor.get();
        boolean initialThrow = throwTint.get();
        int initialCalls = tintCalls.get();
        int initialAo = context.minecraft.gameSettings.ambientOcclusion;
        TextureAtlasSprite sprite = context.minecraft.getTextureMapBlocks().getAtlasSprite("minecraft:blocks/stone");
        var renderer = new RoutingRenderer(context.minecraft.getBlockColors());
        var dark = new FiniteView(context.minecraft.world, position, tintState, 0, 0, false);
        var uneven = new FiniteView(context.minecraft.world, position, tintState, 0, 0, true);
        try (MeshPlan tinted = plan(context, atlas, sprite, MATERIAL, 0, false, BoxFace.MAX_Y);
             MeshPlan plain = plan(context, atlas, sprite, MATERIAL, -1, false, BoxFace.MAX_Y);
             MeshPlan white = plan(context, atlas, sprite, 0xFFFFFFFF, -1, false, BoxFace.MAX_Y)) {
            recordCheck(assertions, "lighting_forge_pipeline", ForgeModContainer.forgeLightPipelineEnabled,
                "Per-quad UV1 adapter requires the shipped Forge light pipeline; no vanilla-pipeline equivalence is inferred");
            summary.put("forgeLightPipelineEnabled", ForgeModContainer.forgeLightPipelineEnabled);
            summary.put("nativeByteOrder", ByteOrder.nativeOrder().toString());
            summary.put("spriteBounds", List.of(sprite.getMinU(), sprite.getMaxU(), sprite.getMinV(), sprite.getMaxV()));
            summary.put("position", List.of(position.getX(), position.getY(), position.getZ()));
            summary.put("finiteView", uneven.description());
            summary.put("inputLightConvention", "skyLevel << 20 | max(blockLevel, minimum) << 4");
            summary.put("outputLightConvention", "BLOCK UV1 low unsigned short = block coordinate; high = sky coordinate");
            summary.put("exceptionBoundary", "Owned native renderer only; failed preparation is discarded; same-renderer followup is an observed negative control, not an admitted reuse guarantee; fresh owned renderer recovery is required; shared native tasks may abort");
            tintColor.set(TINT_A);
            int callsBeforeA = tintCalls.get();
            Draw first = draw(renderer, dark, tinted.borrowModel(atlas), tintState, position, Mode.FLAT);
            rows.add(row("tint_a", "finite_view", first, MATERIAL, TINT_A));
            int callsAfterA = tintCalls.get();
            tintColor.set(TINT_B);
            Draw second = draw(renderer, dark, tinted.borrowModel(atlas), tintState, position, Mode.FLAT);
            rows.add(row("tint_b", "finite_view", second, MATERIAL, TINT_B));
            int callsAfterB = tintCalls.get();
            Draw untinted = draw(renderer, dark, plain.borrowModel(atlas), tintState, position, Mode.FLAT);
            rows.add(row("untinted_after_tinted", "finite_view", untinted, MATERIAL, null));
            recordCheck(assertions, "lighting_tint_rgb_alpha", allColor(first, tintedWord(MATERIAL, TINT_A))
                    && allColor(second, tintedWord(MATERIAL, TINT_B)),
                "Native flat block tint rounds RGB products and preserves material alpha; tint-handler alpha is ignored");
            recordCheck(assertions, "lighting_tint_consecutive", callsAfterA > callsBeforeA && callsAfterB > callsAfterA
                    && !Arrays.equals(first.words(), second.words()),
                "Two consecutive callbacks observe different tint values and produce different native BLOCK data");
            recordCheck(assertions, "lighting_untinted_after_tinted", allColor(untinted, rgbaWord(MATERIAL)),
                "An untinted quad following successful tinted draws receives no previous tint");
            summary.put("tintCallsBeforeA", callsBeforeA);
            summary.put("tintCallsAfterA", callsAfterA);
            summary.put("tintCallsAfterB", callsAfterB);

            boolean axes = true;
            for (int[] pair : List.of(new int[]{16, 208}, new int[]{224, 32})) {
                IBakedModel overridden = lightModel(plain.borrowModel(atlas), pair[0], pair[1]);
                Draw axis = draw(renderer, dark, overridden, tintState, position, Mode.FLAT);
                var axisRow = row("axis_" + pair[0] + "_" + pair[1], "finite_view", axis, MATERIAL, null);
                axisRow.put("requestedBlockCoordinate", pair[0]);
                axisRow.put("requestedSkyCoordinate", pair[1]);
                rows.add(axisRow);
                axes &= allLight(axis, pair[0], pair[1]);
            }
            recordCheck(assertions, "lighting_light_axes", axes,
                "Public quad-pipe adapter preserves distinct block and sky coordinates through native lighting into BLOCK shorts");
            Draw fullbright = draw(renderer, dark, lightModel(plain.borrowModel(atlas), 240, 240), tintState, position, Mode.FLAT);
            rows.add(row("emissive_enabled", "finite_view", fullbright, MATERIAL, null));
            Draw fallback = draw(renderer, dark, plain.borrowModel(atlas), tintState, position, Mode.FLAT);
            rows.add(row("emissive_disabled_fallback", "finite_view", fallback, MATERIAL, null));
            recordCheck(assertions, "lighting_fullbright", allLight(fullbright, 240, 240) && allColor(fullbright, rgbaWord(MATERIAL)),
                "Emissive overlay reaches (240,240) without changing material RGBA on the native flat/no-diffuse path");
            recordCheck(assertions, "lighting_emissive_fallback", allLight(fallback, 0, 0) && fallback.vertices() == 4
                    && equalExceptLight(fullbright, fallback),
                "Disabling the consumer emissive adapter retains identical overlay geometry, texture and color with ordinary dark light");

            boolean originsPreserved = true;
            int[] origins = {-30_000_000, -17, -16, -1, 0, 15, 16, 29_999_999};
            for (int index = 0; index < origins.length; index++) {
                int coordinate = origins[index];
                BlockPos remote = new BlockPos(coordinate, 64, -coordinate);
                var remoteView = new FiniteView(context.minecraft.world, remote, tintState, 0, 0, false);
                Draw local = draw(renderer, remoteView, plain.borrowModel(atlas), tintState, remote, Mode.FLAT, true);
                var localRow = row("local_origin_" + index, "finite_view", local, MATERIAL, null);
                localRow.put("origin", List.of(remote.getX(), remote.getY(), remote.getZ()));
                localRow.put("bufferTranslation", List.of(-(double) remote.getX(), -(double) remote.getY(), -(double) remote.getZ()));
                rows.add(localRow);
                originsPreserved &= allLocalTopPositions(local) && allColor(local, rgbaWord(MATERIAL))
                    && allLight(local, 0, 0) && equalTextureCoordinates(local, fallback);
            }
            recordCheck(assertions, "lighting_local_origins", originsPreserved,
                "Actual native adapter plus explicit borrowed-buffer translation preserves unit-local float geometry at negative, chunk-boundary and large origins; finite-view evidence only");

            boolean directions = true;
            for (BoxFace face : BoxFace.values()) {
                try (MeshPlan directed = plan(context, atlas, sprite, 0x7FFFFFFF, -1, true, face)) {
                    IBakedModel model = directed.borrowModel(atlas);
                    Draw directional = draw(renderer, dark, model, tintState, position, Mode.FLAT);
                    int expectedRgb = switch (face) {
                        case MIN_Y -> 128;
                        case MAX_Y -> 255;
                        case MIN_Z, MAX_Z -> 204;
                        case MIN_X, MAX_X -> 153;
                    };
                    var directionRow = row("direction_" + face.name().toLowerCase(java.util.Locale.ROOT),
                        "finite_view", directional, 0x7FFFFFFF, null);
                    directionRow.put("face", face.name());
                    directionRow.put("itemWords", model.getQuads(tintState, null, SEED).getFirst().getVertexData().clone());
                    directionRow.put("expectedRgb", expectedRgb);
                    rows.add(directionRow);
                    directions &= allColor(directional, expectedRgb | expectedRgb << 8 | expectedRgb << 16 | 127 << 24);
                }
            }
            recordCheck(assertions, "lighting_normal_directions", directions,
                "Six production-baked outward normals select native directional diffuse factors while material alpha remains 127");

            Draw flat = draw(renderer, uneven, white.borrowModel(atlas), tintState, position, Mode.FLAT);
            Draw smooth = draw(renderer, uneven, white.borrowModel(atlas), tintState, position, Mode.SMOOTH);
            rows.add(row("asymmetric_flat", "finite_view", flat, 0xFFFFFFFF, null));
            rows.add(row("asymmetric_smooth", "finite_view", smooth, 0xFFFFFFFF, null));
            recordCheck(assertions, "lighting_ao_asymmetry", succeeded(flat) && succeeded(smooth)
                    && flat.vertices() == 4 && smooth.vertices() == 4
                    && !Arrays.equals(flat.words(), smooth.words()) && distinctColors(smooth) > 1,
                "A declared asymmetric finite neighborhood produces different native flat/AO output and unequal AO vertex colors");

            context.minecraft.gameSettings.ambientOcclusion = 2;
            Draw automaticUnlit = draw(renderer, uneven, white.borrowModel(atlas), tintState, position, Mode.AUTO);
            var glowingView = new FiniteView(context.minecraft.world, position, Blocks.GLOWSTONE.getDefaultState(), 0, 0, true);
            Draw automaticLit = draw(renderer, glowingView, white.borrowModel(atlas), Blocks.GLOWSTONE.getDefaultState(), position, Mode.AUTO);
            rows.add(row("automatic_unlit", "finite_view", automaticUnlit, 0xFFFFFFFF, null));
            rows.add(row("automatic_self_lit", "finite_view", automaticLit, 0xFFFFFFFF, null));
            recordCheck(assertions, "lighting_self_lit_route", succeeded(automaticUnlit) && succeeded(automaticLit)
                    && automaticUnlit.smoothCalls() == 1 && automaticUnlit.flatCalls() == 0
                    && automaticLit.smoothCalls() == 0 && automaticLit.flatCalls() == 1,
                "Native renderModel selects AO for unlit state and flat for actual GLOWSTONE state; explicit MeshPlan.emit routing is not used as that proof");

            IBlockState worldState = context.minecraft.world.getBlockState(position);
            Draw world = draw(renderer, context.minecraft.world, white.borrowModel(atlas), worldState, position, Mode.AUTO);
            var worldRow = row("actual_world", "actual_world", world, 0xFFFFFFFF, null);
            worldRow.put("nativeWorldState", worldState.toString());
            worldRow.put("worldCombinedLight", context.minecraft.world.getCombinedLight(position, 0));
            rows.add(worldRow);
            recordCheck(assertions, "lighting_native_world", succeeded(world) && world.vertices() == 4 && allLightInRange(world),
                "Actual client world supplies the native direct-buffer state/light query; this row is not chunk-worker publication evidence");

            // The failing path uses our own renderer: any native thread-local
            // residue is observed without contaminating Minecraft's dispatcher.
            tintColor.set(TINT_A);
            throwTint.set(true);
            int beforeFailure = tintCalls.get();
            Draw failed = draw(renderer, dark, tinted.borrowModel(atlas), tintState, position, Mode.FLAT);
            rows.add(row("deliberate_tint_failure", "finite_view", failed, MATERIAL, TINT_A));
            int afterFailure = tintCalls.get();
            boolean failureObserved = failed.failure() != null && afterFailure > beforeFailure && !throwTint.get();
            recordCheck(assertions, "lighting_tint_failure_observed", failureObserved,
                "Registered native tint callback throws after invocation and the owned host discards its failed buffer");
            throwTint.set(false);
            int beforeNext = tintCalls.get();
            Draw next = draw(renderer, dark, plain.borrowModel(atlas), tintState, position, Mode.FLAT);
            int unexpectedNextCalls = tintCalls.get() - beforeNext;
            var nextRow = row("untinted_after_tint_failure", "finite_view", next, MATERIAL, null);
            nextRow.put("unexpectedTintCallbacks", unexpectedNextCalls);
            rows.add(nextRow);
            recordCheck(assertions, "lighting_failure_reuse_observed", failureObserved && next.flatCalls() == 1,
                "Same-owned-renderer untinted followup is actually attempted and classified; failed-renderer reuse safety is not admitted");
            int beforeRecovery = tintCalls.get();
            Draw recovered = draw(new RoutingRenderer(context.minecraft.getBlockColors()), dark,
                plain.borrowModel(atlas), tintState, position, Mode.FLAT);
            int unexpectedRecoveryCalls = tintCalls.get() - beforeRecovery;
            var recoveryRow = row("fresh_owned_renderer_recovery", "finite_view", recovered, MATERIAL, null);
            recoveryRow.put("unexpectedTintCallbacks", unexpectedRecoveryCalls);
            rows.add(recoveryRow);
            recordCheck(assertions, "lighting_owned_renderer_recovery", succeeded(recovered)
                    && Arrays.equals(fallback.words(), recovered.words()) && unexpectedRecoveryCalls == 0,
                "Replacing only the fixture-owned native renderer after discarded preparation restores the exact untinted baseline");
            boolean reuseClean = Arrays.equals(fallback.words(), next.words()) && succeeded(next) && unexpectedNextCalls == 0;
            summary.put("failureCallbackCount", afterFailure - beforeFailure);
            summary.put("reusedUnexpectedTintCallbacks", unexpectedNextCalls);
            summary.put("freshUnexpectedTintCallbacks", unexpectedRecoveryCalls);
            summary.put("immediateFailureFollowupClean", reuseClean);
            summary.put("reusedRendererClassification", !succeeded(next) ? "failed" : reuseClean ? "clean" : "residue");
        } finally {
            context.minecraft.gameSettings.ambientOcclusion = initialAo;
            tintColor.set(initialTint);
            throwTint.set(initialThrow);
            summary.put("observedTintCalls", tintCalls.get() - initialCalls);
            summary.put("rows", rows);
            summary.put("checks", assertions);
            summary.put("schema", "orthlib.coverage.native-lighting.v1");
            context.observed("lighting_tint_calls", tintCalls.get() - initialCalls);
            context.observed("lighting_forge_pipeline", ForgeModContainer.forgeLightPipelineEnabled);
            context.data("lighting", summary);
        }
        RuntimeException firstFailure = null;
        for (Assertion assertion : assertions) {
            try { context.check(assertion.id(), assertion.passed(), assertion.detail()); }
            catch (RuntimeException failure) {
                if (firstFailure == null) firstFailure = failure;
                else firstFailure.addSuppressed(failure);
            }
        }
        if (firstFailure != null) throw firstFailure;
    }

    private record Assertion(String id, boolean passed, String detail) { }

    private static void recordCheck(List<Assertion> assertions, String id, boolean passed, String detail) {
        assertions.add(new Assertion(id, passed, detail));
    }

    private static MeshPlan plan(CoverageContext context, Object atlas, TextureAtlasSprite sprite,
                                 int argb, int tint, boolean diffuse, BoxFace face) {
        var definition = MeshDefinition.of(List.of(MeshQuad.cuboidFace(Bounds3.of(0, 0, 0, 1, 1, 1), face, 0, false)),
            List.of(new MeshMaterial("minecraft:blocks/stone", argb, tint, diffuse)));
        return MeshPlan.bake(definition, atlas, Map.of("minecraft:blocks/stone", sprite), context::requireOwner);
    }

    private enum Mode { FLAT, SMOOTH, AUTO }

    private record Draw(Mode mode, int vertices, int strideBytes, int[] words, String failure,
                        int flatCalls, int smoothCalls) { }

    private static Draw draw(RoutingRenderer renderer, IBlockAccess view, IBakedModel model,
                             IBlockState state, BlockPos position, Mode mode) {
        return draw(renderer, view, model, state, position, mode, false);
    }

    private static Draw draw(RoutingRenderer renderer, IBlockAccess view, IBakedModel model,
                             IBlockState state, BlockPos position, Mode mode, boolean localTranslation) {
        // This owner lends its begun buffer to native rendering, then finalizes
        // and discards it. There is no Tessellator singleton or GL submission.
        var target = new BufferBuilder(1024);
        int beforeFlat = renderer.flatCalls, beforeSmooth = renderer.smoothCalls;
        String failure = null;
        target.begin(7, DefaultVertexFormats.BLOCK);
        if (localTranslation) target.setTranslation(-(double) position.getX(), -(double) position.getY(), -(double) position.getZ());
        try {
            switch (mode) {
                case FLAT -> renderer.renderModelFlat(view, model, state, position, target, false, SEED);
                case SMOOTH -> renderer.renderModelSmooth(view, model, state, position, target, false, SEED);
                case AUTO -> renderer.renderModel(view, model, state, position, target, false, SEED);
            }
        } catch (RuntimeException exception) {
            failure = exception.getClass().getName() + ": " + exception.getMessage();
        } finally {
            target.finishDrawing();
        }
        int vertices = target.getVertexCount();
        int[] words = new int[vertices * DefaultVertexFormats.BLOCK.getIntegerSize()];
        var bytes = target.getByteBuffer().duplicate().order(ByteOrder.nativeOrder());
        bytes.position(0);
        bytes.asIntBuffer().get(words);
        target.reset();
        target.setTranslation(0, 0, 0);
        return new Draw(mode, vertices, DefaultVertexFormats.BLOCK.getSize(), words, failure,
            renderer.flatCalls - beforeFlat, renderer.smoothCalls - beforeSmooth);
    }

    private static LinkedHashMap<String, Object> row(String id, String scope, Draw draw, int material, Integer tint) {
        var row = new LinkedHashMap<String, Object>();
        row.put("id", id); row.put("scope", scope); row.put("mode", draw.mode().name());
        row.put("vertices", draw.vertices()); row.put("strideBytes", draw.strideBytes()); row.put("words", draw.words());
        row.put("materialArgb", material); row.put("tintArgb", tint); row.put("failure", draw.failure());
        row.put("flatCalls", draw.flatCalls()); row.put("smoothCalls", draw.smoothCalls());
        return row;
    }

    private static boolean succeeded(Draw draw) { return draw.failure() == null; }

    private static boolean allColor(Draw draw, int rgba) {
        if (!succeeded(draw) || draw.vertices() != 4 || draw.strideBytes() != 28) return false;
        for (int vertex = 0; vertex < draw.vertices(); vertex++) if (draw.words()[vertex * 7 + 3] != rgba) return false;
        return true;
    }

    private static int rgbaWord(int argb) {
        return (argb >>> 16 & 255) | (argb >>> 8 & 255) << 8 | (argb & 255) << 16 | (argb >>> 24) << 24;
    }

    private static int tintedWord(int argb, int tint) {
        int red = Math.round((argb >>> 16 & 255) * (tint >>> 16 & 255) / 255f);
        int green = Math.round((argb >>> 8 & 255) * (tint >>> 8 & 255) / 255f);
        int blue = Math.round((argb & 255) * (tint & 255) / 255f);
        return red | green << 8 | blue << 16 | (argb >>> 24) << 24;
    }

    private static boolean allLight(Draw draw, int block, int sky) {
        if (!succeeded(draw) || draw.vertices() != 4 || draw.strideBytes() != 28) return false;
        int expected = block | sky << 16;
        for (int vertex = 0; vertex < draw.vertices(); vertex++) if (draw.words()[vertex * 7 + 6] != expected) return false;
        return true;
    }

    private static boolean allLightInRange(Draw draw) {
        if (!succeeded(draw) || draw.strideBytes() != 28) return false;
        for (int vertex = 0; vertex < draw.vertices(); vertex++) {
            int packed = draw.words()[vertex * 7 + 6];
            if ((packed & 65535) > 240 || (packed >>> 16 & 65535) > 240) return false;
        }
        return true;
    }

    private static boolean equalExceptLight(Draw first, Draw second) {
        if (!succeeded(first) || !succeeded(second) || first.words().length != second.words().length) return false;
        for (int index = 0; index < first.words().length; index++) {
            if (index % 7 != 6 && first.words()[index] != second.words()[index]) return false;
        }
        return true;
    }

    private static long distinctColors(Draw draw) {
        return java.util.stream.IntStream.range(0, draw.vertices()).map(vertex -> draw.words()[vertex * 7 + 3]).distinct().count();
    }

    private static boolean allLocalTopPositions(Draw draw) {
        if (!succeeded(draw) || draw.vertices() != 4 || draw.strideBytes() != 28) return false;
        float[][] expected = {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}};
        for (int vertex = 0; vertex < 4; vertex++) for (int axis = 0; axis < 3; axis++) {
            float actual = Float.intBitsToFloat(draw.words()[vertex * 7 + axis]);
            if (actual != expected[vertex][axis]) return false;
        }
        return true;
    }

    private static boolean equalTextureCoordinates(Draw first, Draw second) {
        if (!succeeded(first) || !succeeded(second) || first.words().length != second.words().length) return false;
        for (int vertex = 0; vertex < first.vertices(); vertex++) for (int offset = 4; offset <= 5; offset++) {
            if (first.words()[vertex * 7 + offset] != second.words()[vertex * 7 + offset]) return false;
        }
        return true;
    }

    static IBakedModel lightModel(IBakedModel delegate, int block, int sky) {
        var quads = delegate.getQuads(null, null, SEED).stream().map(quad -> (BakedQuad) new LightQuad(quad, block, sky)).toList();
        return new IBakedModel() {
            @Override public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long seed) { return side == null ? quads : List.of(); }
            @Override public boolean isAmbientOcclusion() { return delegate.isAmbientOcclusion(); }
            @Override public boolean isGui3d() { return delegate.isGui3d(); }
            @Override public boolean isBuiltInRenderer() { return false; }
            @Override public TextureAtlasSprite getParticleTexture() { return delegate.getParticleTexture(); }
            @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
        };
    }

    /** Native consumer helper: shared quad storage remains read-only. */
    private static final class LightQuad extends BakedQuad {
        private final int block, sky;
        LightQuad(BakedQuad source, int block, int sky) {
            super(source.getVertexData(), source.getTintIndex(), source.getFace(), source.getSprite(),
                source.shouldApplyDiffuseLighting(), source.getFormat());
            this.block = block; this.sky = sky;
        }
        @Override public void pipe(IVertexConsumer target) {
            super.pipe(new IVertexConsumer() {
                @Override public VertexFormat getVertexFormat() { return target.getVertexFormat(); }
                @Override public void setQuadTint(int tint) { target.setQuadTint(tint); }
                @Override public void setQuadOrientation(EnumFacing face) { target.setQuadOrientation(face); }
                @Override public void setApplyDiffuseLighting(boolean diffuse) { target.setApplyDiffuseLighting(diffuse); }
                @Override public void setTexture(TextureAtlasSprite texture) { target.setTexture(texture); }
                @Override public void put(int elementIndex, float... values) {
                    var element = getVertexFormat().getElement(elementIndex);
                    if (element.getUsage() == VertexFormatElement.EnumUsage.UV && element.getIndex() == 1) {
                        target.put(elementIndex, 2f * block / 65535f, 2f * sky / 65535f);
                    } else target.put(elementIndex, values);
                }
            });
        }
    }

    private static final class RoutingRenderer extends ForgeBlockModelRenderer {
        int flatCalls, smoothCalls;
        RoutingRenderer(BlockColors colors) { super(colors); }
        @Override public boolean renderModelFlat(IBlockAccess view, IBakedModel model, IBlockState state,
                                                  BlockPos position, BufferBuilder target, boolean sides, long seed) {
            flatCalls++;
            return super.renderModelFlat(view, model, state, position, target, sides, seed);
        }
        @Override public boolean renderModelSmooth(IBlockAccess view, IBakedModel model, IBlockState state,
                                                    BlockPos position, BufferBuilder target, boolean sides, long seed) {
            smoothCalls++;
            return super.renderModelSmooth(view, model, state, position, target, sides, seed);
        }
    }

    private static final class FiniteView implements IBlockAccess {
        private final IBlockAccess delegate;
        private final BlockPos center;
        private final IBlockState state;
        private final int block, sky;
        private final boolean asymmetric;
        FiniteView(IBlockAccess delegate, BlockPos center, IBlockState state, int block, int sky, boolean asymmetric) {
            this.delegate = delegate; this.center = center; this.state = state;
            this.block = block; this.sky = sky; this.asymmetric = asymmetric;
        }
        @Override public TileEntity getTileEntity(BlockPos position) { return null; }
        @Override public int getCombinedLight(BlockPos position, int minimum) {
            int dx = position.getX() - center.getX(), dz = position.getZ() - center.getZ();
            int blockValue = asymmetric ? (dx < 0 ? 3 : 0) : block;
            int skyValue = asymmetric ? (dz < 0 ? 15 : 2) : sky;
            return Math.max(blockValue, minimum) << 4 | skyValue << 20;
        }
        @Override public IBlockState getBlockState(BlockPos position) {
            if (position.equals(center)) return state;
            int dx = position.getX() - center.getX(), dy = position.getY() - center.getY(), dz = position.getZ() - center.getZ();
            if (asymmetric && dy >= 0 && dy <= 1 && ((dx == 1 && dz >= 0 && dz <= 1) || (dz == 1 && dx == 0))) {
                return Blocks.STONE.getDefaultState();
            }
            return Blocks.AIR.getDefaultState();
        }
        @Override public boolean isAirBlock(BlockPos position) { return getBlockState(position).getBlock() == Blocks.AIR; }
        @Override public Biome getBiome(BlockPos position) { return delegate.getBiome(position); }
        @Override public int getStrongPower(BlockPos position, EnumFacing face) { return 0; }
        @Override public WorldType getWorldType() { return delegate.getWorldType(); }
        @Override public boolean isSideSolid(BlockPos position, EnumFacing face, boolean fallback) {
            return getBlockState(position).isSideSolid(this, position, face);
        }
        List<Map<String, Object>> description() {
            var result = new ArrayList<Map<String, Object>>();
            for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) for (int z = -1; z <= 1; z++) {
                BlockPos position = center.add(x, y, z);
                result.add(Map.of("offset", List.of(x, y, z), "state", getBlockState(position).toString(),
                    "combinedLight", getCombinedLight(position, 0)));
            }
            return result;
        }
    }
}
