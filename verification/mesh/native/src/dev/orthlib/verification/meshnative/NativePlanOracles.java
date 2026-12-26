package dev.orthlib.verification.meshnative;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshPlan;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

/** Semantic and retained-graph evidence, executed separately from statistical timing. */
public final class NativePlanOracles {
    private static long assertions;
    private static final List<String> checks = new ArrayList<>();
    private NativePlanOracles() { }

    public static void main(String[] arguments) throws Exception {
        List<Map<String, Object>> footprints = new ArrayList<>();
        for (int count : new int[] {1, 6, 7, 256, 4096}) {
            for (int materials : new int[] {1, 32}) {
                NativeInputs inputs = new NativeInputs(count, materials);
                for (Map<String, TextureAtlasSprite> sprites : List.of(inputs.sprites, inputs.replacementSprites)) {
                    Object atlas = new Object();
                    MeshPlan plan = MeshPlan.bake(inputs.definition, atlas, sprites, () -> { });
                    NativePacking.Batch nativeBatch = NativePacking.pack(inputs.definition, sprites, NativePacking.Strategy.NATIVE_BUILDER);
                    NativePacking.Batch directBatch = NativePacking.pack(inputs.definition, sprites, NativePacking.Strategy.DIRECT_ITEM);
                    compare(plan.borrowModel(atlas), nativeBatch, directBatch);
                    plan.close();
                }
                if (count != 7) footprints.add(footprint(inputs));
            }
        }
        checks.add("all_registered_inputs_match_actual_exported_plan_words_and_metadata");
        checks.add("same_final_packed_retention_for_native_and_direct_stages");
        NativeInputs maximum = new NativeInputs(16_384, 16_384);
        Object maximumAtlas = new Object();
        MeshPlan maximumPlan = MeshPlan.bake(maximum.definition, maximumAtlas, maximum.sprites, () -> { });
        compare(maximumPlan.borrowModel(maximumAtlas), NativePacking.pack(maximum.definition, maximum.sprites, NativePacking.Strategy.NATIVE_BUILDER),
                NativePacking.pack(maximum.definition, maximum.sprites, NativePacking.Strategy.DIRECT_ITEM));
        maximumPlan.close();
        footprints.add(footprint(maximum));
        checks.add("maximum_16384_quads_and_materials_match_and_owned_graph_is_measured");
        channelAndNormalCases();
        invalidCases();
        concurrentPipe();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "passed"); result.put("checks", checks); result.put("assertions", assertions);
        result.put("retention", footprints);
        result.put("retentionScope", "Actual JVM shallow sizes plus owned reachable graph; borrowed sprites, atlas, owner callbacks, native format elements, enums/classes and shared material ID strings are excluded explicitly. Primitive-array shallow bytes include their headers.");
        result.put("unpackedScope", "Counterfactual retained UnpackedBakedQuad only; production already discards those float arrays and retains packed BakedQuad.");
        result.put("sourceAdmissionScope", "Fresh Point3/MeshVertex/MeshQuad/MeshMaterial/MeshDefinition admission; prior affine transformation of detached caller coordinates is excluded.");
        result.put("publicationGraphScope", "Union of two completed plan graphs immediately before publication; excludes temporary construction staging and is not a maximum heap or GC estimate.");
        result.put("nativeQualification", "Standalone MCP-mapped native-class execution only; installed SRG lighting, GPU and chunk publication receipts are separate.");
        System.out.println(json(result));
    }

    private static void compare(IBakedModel production, NativePacking.Batch nativeBatch, NativePacking.Batch directBatch) {
        compareQuads(production.getQuads(null, null, 0), nativeBatch.general(), directBatch.general());
        for (EnumFacing side : EnumFacing.values()) compareQuads(production.getQuads(null, side, 0), nativeBatch.quads(side), directBatch.quads(side));
    }

    private static void compareQuads(List<BakedQuad> expected, List<BakedQuad> nativeQuads, List<BakedQuad> directQuads) {
        require(expected.size() == nativeQuads.size() && expected.size() == directQuads.size(), "Exact cull-bucket cardinality");
        for (int index = 0; index < expected.size(); index++) {
            BakedQuad reference = expected.get(index);
            for (BakedQuad candidate : List.of(nativeQuads.get(index), directQuads.get(index))) {
                int[] before = reference.getVertexData().clone();
                int[] candidateBefore = candidate.getVertexData().clone();
                require(Arrays.equals(before, candidate.getVertexData()), "Every native ITEM word matches actual MeshPlan");
                require(reference.getFace() == candidate.getFace() && reference.getTintIndex() == candidate.getTintIndex()
                        && reference.getSprite() == candidate.getSprite()
                        && reference.shouldApplyDiffuseLighting() == candidate.shouldApplyDiffuseLighting()
                        && reference.getFormat().equals(candidate.getFormat()), "Native metadata parity");
                RecordingConsumer first = new RecordingConsumer(1), second = new RecordingConsumer(1);
                reference.pipe(first); candidate.pipe(second);
                require(first.quadCount() == 1 && second.quadCount() == 1 && first.count() > 0, "Native pipe emitted bounded attributes");
                require(Arrays.equals(first.snapshot(), second.snapshot()), "Actual native pipe produces equal complete attribute sequence");
                require(Arrays.equals(before, reference.getVertexData()), "Native pipe did not mutate borrowed input words");
                require(Arrays.equals(candidateBefore, candidate.getVertexData()), "Native pipe did not mutate candidate input words");
            }
        }
    }

    private static Map<String, Object> footprint(NativeInputs inputs) throws ReflectiveOperationException {
        Object firstAtlas = new Object(), secondAtlas = new Object();
        Runnable owner = () -> { };
        MeshPlan old = MeshPlan.bake(inputs.definition, firstAtlas, inputs.sprites, owner);
        MeshPlan next = MeshPlan.bake(inputs.definition, secondAtlas, inputs.replacementSprites, owner);
        NativePacking.Batch nativeBatch = NativePacking.pack(inputs.definition, inputs.sprites, NativePacking.Strategy.NATIVE_BUILDER);
        NativePacking.Batch directBatch = NativePacking.pack(inputs.definition, inputs.sprites, NativePacking.Strategy.DIRECT_ITEM);
        Set<Object> borrowed = Collections.newSetFromMap(new IdentityHashMap<>());
        borrowed.add(firstAtlas); borrowed.add(secondAtlas); borrowed.add(owner);
        borrowed.addAll(inputs.sprites.values()); borrowed.addAll(inputs.replacementSprites.values());
        for (MeshMaterial material : inputs.definition.materials()) borrowed.add(material.spriteId());
        var production = OwnedFootprint.of(List.of(old), borrowed);
        var replacement = OwnedFootprint.of(List.of(next), borrowed);
        var peak = OwnedFootprint.of(List.of(old, next), borrowed);
        var nativeGraph = OwnedFootprint.of(List.of(nativeBatch), borrowed);
        var directGraph = OwnedFootprint.of(List.of(directBatch), borrowed);
        require(nativeGraph.bytes() == directGraph.bytes() && nativeGraph.objects() == directGraph.objects()
                && nativeGraph.types().equals(directGraph.types()), "Both packing stages retain the same ordinary native graph");
        require(peak.bytes() >= production.bytes() && peak.bytes() >= replacement.bytes()
                && peak.bytes() <= production.bytes() + replacement.bytes(), "Completed publication graph counts shared objects once");
        long payload = inputs.definition.quadCount() * 4L * 28;
        require(old.packedVertexBytes() == payload && production.bytes() > payload, "Actual owned graph includes headers and model/container overhead");
        old.close(); next.close();
        require(OwnedFootprint.of(List.of(old), borrowed).bytes() == production.bytes(), "Logical close does not claim physical CPU graph reclamation");
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("quads", inputs.definition.quadCount()); row.put("materials", inputs.definition.materialCount());
        row.put("effectiveMaterialDiversity", Math.min(inputs.definition.quadCount(), inputs.definition.materialCount()));
        row.put("packedVertexPayloadBytes", payload);
        row.put("productionPlanOwned", graph(production)); row.put("completedOldPlusNewPublicationGraph", graph(peak));
        row.put("nativeBuilderFinalBatchOwned", graph(nativeGraph)); row.put("directFinalBatchOwned", graph(directGraph));
        row.put("sourceDescriptionOwnedExcludingBorrowedIds", graph(OwnedFootprint.of(List.of(inputs.definition), borrowed)));
        row.put("counterfactualRetainedUnpackedQuads", graph(OwnedFootprint.of(List.of(NativePacking.unpacked(inputs.definition, inputs.sprites)), borrowed)));
        row.put("constructionStagingComponents", ConstructionStaging.report(inputs.definition, borrowed));
        return row;
    }

    private static Map<String, Object> graph(OwnedFootprint.Result result) {
        return Map.of("bytesIncludingHeaders", result.bytes(), "primitiveArrayShallowBytesIncludingHeaders", result.primitiveArrayShallowBytes(),
                "objects", result.objects(), "types", result.types(), "sharedExcludedObjectTypes", result.sharedExclusions());
    }

    private static void channelAndNormalCases() {
        NativeInputs base = new NativeInputs(1, 1);
        MeshQuad face = base.definition.quads().getFirst();
        String spriteId = base.definition.materials().getFirst().spriteId();
        for (int value = 0; value < 256; value++) {
            for (int channel = 0; channel < 4; channel++) {
                int shift = channel * 8;
                int argb = 0xa35b71c9 & ~(255 << shift) | value << shift;
                MeshDefinition definition = MeshDefinition.of(List.of(face), List.of(new MeshMaterial(spriteId, argb, value % 2 == 0 ? -1 : value, value % 3 != 0)));
                Object atlas = new Object();
                MeshPlan actual = MeshPlan.bake(definition, atlas, base.sprites, () -> { });
                compare(actual.borrowModel(atlas), NativePacking.pack(definition, base.sprites, NativePacking.Strategy.NATIVE_BUILDER),
                        NativePacking.pack(definition, base.sprites, NativePacking.Strategy.DIRECT_ITEM));
                actual.close();
            }
        }
        for (int index = 0; index < 64; index++) {
            double angle = (index + 0.25) * Math.PI / 32;
            MeshQuad transformed = face.transformed(Affine3.of(Math.cos(angle), -Math.sin(angle), 0.125, 0,
                    Math.sin(angle), Math.cos(angle), 0, 0, 0, 0.25, index % 2 == 0 ? 1.5 : -1.5, 0));
            MeshDefinition definition = MeshDefinition.of(List.of(transformed), base.definition.materials());
            Object atlas = new Object();
            MeshPlan actual = MeshPlan.bake(definition, atlas, base.sprites, () -> { });
            compare(actual.borrowModel(atlas), NativePacking.pack(definition, base.sprites, NativePacking.Strategy.NATIVE_BUILDER),
                    NativePacking.pack(definition, base.sprites, NativePacking.Strategy.DIRECT_ITEM));
            actual.close();
        }
        int exactNegativeHalfCases = 0;
        for (int integer = -126; integer < 0; integer++) {
            float boundary = (integer + 0.5f) / 127f;
            for (float target : new float[] {Math.nextDown(boundary), boundary, Math.nextUp(boundary)}) {
                double z = Math.sqrt(1 - (double) target * target);
                MeshQuad rounding = MeshQuad.of(List.of(
                        new MeshVertex(new Point3(0, 0, 0), 0, 0),
                        new MeshVertex(new Point3(0, 1, 0), 0, 1),
                        new MeshVertex(new Point3(-z, 1, target), 1, 1),
                        new MeshVertex(new Point3(-z, 0, target), 1, 0)), 0, Optional.empty());
                if ((float) rounding.normal().x() * 127f == integer + 0.5f) exactNegativeHalfCases++;
                MeshDefinition definition = MeshDefinition.of(List.of(rounding), base.definition.materials());
                Object atlas = new Object();
                MeshPlan actual = MeshPlan.bake(definition, atlas, base.sprites, () -> { });
                compare(actual.borrowModel(atlas), NativePacking.pack(definition, base.sprites, NativePacking.Strategy.NATIVE_BUILDER),
                        NativePacking.pack(definition, base.sprites, NativePacking.Strategy.DIRECT_ITEM));
                actual.close();
            }
        }
        require(exactNegativeHalfCases > 100, "Negative half-rounding boundaries are actually reached after normal admission");
        checks.add("every_8bit_channel_value_and_adverse_normal_matches_native_packing");
        checks.add("signed_normal_negative_half_rounding_and_adjacent_floats_match_native");
    }

    private static void invalidCases() {
        NativeInputs inputs = new NativeInputs(1, 1);
        String id = inputs.definition.materials().getFirst().spriteId();
        TextureAtlasSprite bad = new NativeInputs.Sprite(id, 0, false) {
            @Override public float getInterpolatedU(double value) { return Float.NaN; }
        };
        for (NativePacking.Strategy strategy : NativePacking.Strategy.values()) {
            rejects(() -> NativePacking.pack(inputs.definition, Map.of(id, bad), strategy), "Nonfinite native interpolation");
        }
        rejects(() -> MeshPlan.bake(inputs.definition, new Object(), Map.of(id, bad), () -> { }), "Actual plan also rejects nonfinite native interpolation");
        MeshQuad collapsed = MeshQuad.of(List.of(vertex(1, 0), vertex(1 + 1e-12, 0), vertex(1 + 1e-12, 1), vertex(1, 1)), 0, Optional.empty());
        MeshDefinition definition = MeshDefinition.of(List.of(collapsed), inputs.definition.materials());
        for (NativePacking.Strategy strategy : NativePacking.Strategy.values()) rejects(() -> NativePacking.pack(definition, inputs.sprites, strategy), "Native float collapse");
        rejects(() -> MeshPlan.bake(definition, new Object(), inputs.sprites, () -> { }), "Actual plan also rejects native float collapse");
        checks.add("packing_candidates_preserve_native_float_and_uv_admission");
    }

    private static void concurrentPipe() throws Exception {
        NativeInputs inputs = new NativeInputs(256, 32);
        Object atlas = new Object();
        MeshPlan plan = MeshPlan.bake(inputs.definition, atlas, inputs.sprites, () -> { });
        IBakedModel model = plan.borrowModel(atlas);
        ArrayList<BakedQuad> all = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing side : EnumFacing.values()) all.addAll(model.getQuads(null, side, 0));
        RecordingConsumer oracle = new RecordingConsumer(all.size());
        for (BakedQuad quad : all) quad.pipe(oracle);
        int[] expected = oracle.snapshot();
        try (var executor = Executors.newFixedThreadPool(4)) {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) tasks.add(() -> {
                RecordingConsumer sink = new RecordingConsumer(all.size());
                for (int iteration = 0; iteration < 32; iteration++) {
                    sink.reset(); for (BakedQuad quad : all) quad.pipe(sink);
                    if (!Arrays.equals(expected, sink.snapshot())) throw new AssertionError("Concurrent native pipe changed immutable packed input");
                }
                return true;
            });
            for (var future : tasks.stream().map(executor::submit).toList()) require(future.get(30, TimeUnit.SECONDS), "Four independent native sinks");
        }
        plan.close();
        checks.add("four_workers_share_packed_quads_with_distinct_bounded_native_sinks");
    }

    private static MeshVertex vertex(double x, double y) { return new MeshVertex(new Point3(x, y, 0), 0, 0); }
    private static void require(boolean condition, String detail) { assertions++; if (!condition) throw new AssertionError(detail); }
    private static void rejects(Runnable action, String detail) {
        assertions++;
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(detail);
    }

    private static String json(Object value) {
        if (value == null) return "null";
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?, ?> map) {
            List<String> entries = new ArrayList<>();
            for (var entry : map.entrySet()) entries.add(json(entry.getKey().toString()) + ":" + json(entry.getValue()));
            return "{" + String.join(",", entries) + "}";
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> entries = new ArrayList<>(); for (Object entry : iterable) entries.add(json(entry));
            return "[" + String.join(",", entries) + "]";
        }
        return "\"" + value.toString().replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
    }
}
