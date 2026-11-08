package dev.orthlib.api.mesh;

import java.util.List;

/**
 * A complete immutable local mesh and its material catalog. Quads preserve
 * supplied order; this type does not sort transparent geometry or choose native
 * rendering layers. Descriptions are safe for concurrent read-only use.
 */
public final class MeshDefinition {
    public static final int MAX_QUADS = 16_384;
    public static final int MAX_MATERIALS = 16_384;

    private final List<MeshQuad> quads;
    private final List<MeshMaterial> materials;

    private MeshDefinition(List<MeshQuad> quads, List<MeshMaterial> materials) {
        this.quads = quads;
        this.materials = materials;
    }

    /**
     * Admits one through 16,384 quads and materials. Both counts are checked
     * before allocation or element traversal. Copying visits only the admitted
     * counts and rejects missing/extra elements or a changed reported size.
     * Callers must keep both lists and their contents stable during admission;
     * arbitrary foreign list methods are not subject to a wall-time guarantee.
     */
    public static MeshDefinition of(List<MeshQuad> quads, List<MeshMaterial> materials) {
        int quadCount = MeshInputs.count(quads, 1, MAX_QUADS);
        int materialCount = MeshInputs.count(materials, 1, MAX_MATERIALS);
        List<MeshQuad> quadCopy = MeshInputs.copy(quads, quadCount);
        List<MeshMaterial> materialCopy = MeshInputs.copy(materials, materialCount);
        for (MeshQuad quad : quadCopy) {
            if (quad.material() >= materialCount) {
                throw new IllegalArgumentException("Quad references an absent material");
            }
        }
        return new MeshDefinition(quadCopy, materialCopy);
    }

    public List<MeshQuad> quads() { return quads; }
    public List<MeshMaterial> materials() { return materials; }
    public int quadCount() { return quads.size(); }
    public int materialCount() { return materials.size(); }
    public int vertexCount() { return Math.multiplyExact(quads.size(), 4); }
}
