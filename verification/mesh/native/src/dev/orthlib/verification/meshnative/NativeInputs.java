package dev.orthlib.verification.meshnative;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Detached caller inputs shared by every measured construction strategy. */
final class NativeInputs {
    record RawVertex(double x, double y, double z, double u, double v) { }
    record RawQuad(List<RawVertex> vertices, int material, Optional<BoxFace> cullFace) { }
    record RawMaterial(String sprite, int argb, int tint, boolean diffuse) { }

    final List<RawQuad> rawQuads;
    final List<RawMaterial> rawMaterials;
    final MeshDefinition definition;
    final Map<String, TextureAtlasSprite> sprites;
    final Map<String, TextureAtlasSprite> replacementSprites;

    NativeInputs(int quads, int materials) {
        if (quads < 1 || quads > 16_384 || materials < 1 || materials > 16_384) throw new IllegalArgumentException();
        ArrayList<RawMaterial> catalog = new ArrayList<>();
        LinkedHashMap<String, TextureAtlasSprite> first = new LinkedHashMap<>(), second = new LinkedHashMap<>();
        for (int material = 0; material < materials; material++) {
            String id = "orthlib:benchmark_" + material;
            int argb = material % 7 == 0 ? 0xffffffff : (64 + material * 17 & 255) << 24
                    | (31 + material * 37 & 255) << 16 | (71 + material * 53 & 255) << 8 | (193 + material * 11 & 255);
            catalog.add(new RawMaterial(id, argb, material % 3 == 0 ? -1 : material, material % 5 != 2));
            first.put(id, new Sprite(id, material, false)); second.put(id, new Sprite(id, material, true));
        }
        BoxFace[] directions = BoxFace.values();
        ArrayList<RawQuad> geometry = new ArrayList<>();
        for (int quad = 0; quad < quads; quad++) {
            double inset = (quad % 5) / 32.0;
            Bounds3 bounds = new Bounds3(new Point3(-0.125 + inset, 0.125, 0.0625), new Point3(0.875, 0.75 - inset / 2, 0.9375));
            MeshQuad face = MeshQuad.cuboidFace(bounds, directions[quad % 6], quad % materials, true);
            if (quad % 7 == 6) {
                face = face.transformed(Affine3.of(-1.25, 0.1875, 0, 0.75, 0, 0.75, 0.125, -0.25, 0, 0, 1.5, 0.125));
            }
            Optional<BoxFace> cull = quad % 3 == 1 ? Optional.of(directions[quad % 6]) : Optional.empty();
            geometry.add(new RawQuad(face.vertices().stream().map(v -> new RawVertex(v.position().x(), v.position().y(),
                    v.position().z(), v.u(), v.v())).toList(), quad % materials, cull));
        }
        rawQuads = List.copyOf(geometry); rawMaterials = List.copyOf(catalog);
        sprites = Map.copyOf(first); replacementSprites = Map.copyOf(second);
        definition = admit();
    }

    MeshDefinition admit() {
        ArrayList<MeshMaterial> materials = new ArrayList<>(rawMaterials.size());
        for (RawMaterial raw : rawMaterials) materials.add(new MeshMaterial(raw.sprite(), raw.argb(), raw.tint(), raw.diffuse()));
        ArrayList<MeshQuad> quads = new ArrayList<>(rawQuads.size());
        for (RawQuad raw : rawQuads) {
            ArrayList<MeshVertex> vertices = new ArrayList<>(4);
            for (RawVertex vertex : raw.vertices()) vertices.add(new MeshVertex(new Point3(vertex.x(), vertex.y(), vertex.z()), vertex.u(), vertex.v()));
            quads.add(MeshQuad.of(vertices, raw.material(), raw.cullFace()));
        }
        return MeshDefinition.of(quads, materials);
    }

    static class Sprite extends TextureAtlasSprite {
        Sprite(String id, int index, boolean alternate) {
            super(id);
            setIconWidth(16); setIconHeight(16);
            int columns = index < 32 ? 8 : 128;
            int extent = index < 32 ? 256 : 4096;
            initSprite(extent, extent, (index % columns) * 24 + (alternate ? 4 : 0), (index / columns) * 24 + (alternate ? 4 : 0), false);
        }
    }
}
