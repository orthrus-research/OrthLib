package dev.orthlib.api.mesh;

import java.util.Objects;

/**
 * One prepared part of a look: a mesh description and the layer its quads are drawn in. Pure data with no game class.
 * A look is a list of parts; a consumer adds each part to a catalog once for each orientation it can take.
 */
public record MeshPart(MeshDefinition mesh, PartLayer layer) {
    public MeshPart {
        Objects.requireNonNull(mesh);
        Objects.requireNonNull(layer);
    }
}
