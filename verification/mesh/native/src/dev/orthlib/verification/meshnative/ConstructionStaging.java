package dev.orthlib.verification.meshnative;

import dev.orthlib.api.mesh.MeshDefinition;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/** Representative preparation components; neither their sum nor overlap is a measured live peak. */
final class ConstructionStaging {
    private ConstructionStaging() { }

    static Map<String, Object> report(MeshDefinition definition, Set<Object> borrowed)
            throws ReflectiveOperationException {
        Objects.requireNonNull(definition);
        Set<Object> excluded = Collections.newSetFromMap(new IdentityHashMap<>());
        excluded.addAll(Objects.requireNonNull(borrowed));
        // Entries represent borrowed sprites or already accounted native quads. Only their
        // reference containers are measured here; marker cardinality cannot affect capacity.
        Object marker = new Object();
        excluded.add(marker);

        var builder = new UnpackedBakedQuad.Builder(DefaultVertexFormats.ITEM);
        builder.setContractUVs(false);
        builder.setQuadTint(-1);
        builder.setQuadOrientation(EnumFacing.UP);
        builder.setApplyDiffuseLighting(true);
        for (int vertex = 0; vertex < 4; vertex++) {
            for (int element = 0; element < DefaultVertexFormats.ITEM.getElementCount(); element++) {
                builder.put(element, 0, 0, 0, 0);
            }
        }
        Object unpackedData = floatData(builder);
        float[][] geometryScratch = new float[4][3];
        ArrayList<Object> resolvedSprites = new ArrayList<>(definition.materialCount());
        for (int index = 0; index < definition.materialCount(); index++) resolvedSprites.add(marker);

        // Match MeshPlan.bake's default-growth ArrayLists, six mutable face buckets,
        // stableFaces intermediary, and List.copyOf / Map.copyOf publication containers.
        ArrayList<Object> general = new ArrayList<>();
        EnumMap<EnumFacing, List<Object>> faces = new EnumMap<>(EnumFacing.class);
        for (EnumFacing face : EnumFacing.values()) faces.put(face, new ArrayList<>());
        for (var quad : definition.quads()) {
            if (quad.cullFace().isPresent()) faces.get(NativePacking.face(quad.cullFace().get())).add(marker);
            else general.add(marker);
        }
        EnumMap<EnumFacing, List<Object>> stableFaces = new EnumMap<>(EnumFacing.class);
        faces.forEach((face, quads) -> stableFaces.put(face, List.copyOf(quads)));
        List<Object> finalGeneral = List.copyOf(general);
        Map<EnumFacing, List<Object>> finalFaces = Map.copyOf(stableFaces);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("quads", definition.quadCount());
        result.put("materials", definition.materialCount());
        result.put("nativeBuilderBeforeBuild", graph(OwnedFootprint.of(List.of(builder), excluded)));
        result.put("nativeBuilderFloatArraysSubset", graph(OwnedFootprint.of(List.of(unpackedData), excluded)));
        // Cast preserves the two-dimensional array as one graph root rather than varargs elements.
        result.put("oneQuadFloatGeometryScratch", graph(OwnedFootprint.of(List.of((Object) geometryScratch), excluded)));
        result.put("resolvedSpriteReferenceList", graph(OwnedFootprint.of(List.of(resolvedSprites), excluded)));
        result.put("mutableQuadBuckets", graph(OwnedFootprint.of(List.of(general, faces), excluded)));
        result.put("finalCopiedQuadContainers", graph(OwnedFootprint.of(List.of(finalGeneral, finalFaces), excluded)));
        result.put("mutableStableAndFinalContainerUnion", graph(OwnedFootprint.of(
                List.of(general, faces, stableFaces, finalGeneral, finalFaces), excluded)));
        result.put("scope", "Exact reachable sizes for representative component objects on this JVM. Native builder is populated but not built, with the shared ITEM format excluded. Reference-container capacities and cull distribution match this definition; marker entries stand for borrowed sprites or separately counted quads. Float-array sizes include every nested array header.");
        result.put("overlapScope", "The container union deliberately retains mutable buckets, the stable EnumMap intermediary and final copied containers simultaneously. It is a source-level coexistence scenario, not proof that a compiled production method keeps all those locals live.");
        result.put("notAdditive", "Float arrays are already included in the builder graph; final containers are included in the overlap graph and in a completed plan. Shared objects are counted once within each row, not across rows. Do not sum these categories with plan retention.");
        result.put("peakClaim", "No total construction peak or conservative total bound is claimed. Unpacked-to-packed transition objects, temporary varargs, copy helpers, iterators and JIT liveness or scalar replacement are not established by these component snapshots. Allocation B/op is a separate measurement and is not live peak memory.");
        return result;
    }

    private static Object floatData(Object builder) throws ReflectiveOperationException {
        Object result = null;
        for (Class<?> type = builder.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType() != float[][][].class) continue;
                field.setAccessible(true);
                if (result != null) throw new IllegalStateException("Ambiguous native builder float data");
                result = Objects.requireNonNull(field.get(builder), "Native builder float data");
            }
        }
        if (result == null) throw new IllegalStateException("Qualified native builder has no float data graph");
        return result;
    }

    private static Map<String, Object> graph(OwnedFootprint.Result result) {
        return Map.of("bytesIncludingHeaders", result.bytes(),
                "primitiveArrayShallowBytesIncludingHeaders", result.primitiveArrayShallowBytes(),
                "objects", result.objects(), "types", result.types(), "sharedExclusions", result.sharedExclusions());
    }
}
