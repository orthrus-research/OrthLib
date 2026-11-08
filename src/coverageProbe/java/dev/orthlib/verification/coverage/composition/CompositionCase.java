package dev.orthlib.verification.coverage.composition;

import dev.orthlib.api.mesh.MeshDefinition;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Supplied consumer policy; ordered immutable passes have no mutable renderer-global state. */
record CompositionCase(String id,String family,Map<String,Object> inputs,List<Pass> passes) {
    CompositionCase {
        Objects.requireNonNull(id);Objects.requireNonNull(family);
        inputs=Map.copyOf(inputs);passes=List.copyOf(passes);
    }
    record Pass(String name,MeshDefinition definition,boolean fullbright) {
        Pass { Objects.requireNonNull(name);Objects.requireNonNull(definition); }
    }
}
