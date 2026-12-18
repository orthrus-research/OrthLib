package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;

/**
 * Baked quads carry the game's own format objects, not copies. Renderers may compare formats by
 * identity: Quadrature's direct terrain lighter takes a quad only when its format is
 * {@code DefaultVertexFormats.ITEM} itself, and sends every other quad through Forge's lighter.
 */
class SharedFormatTest {
    private static final Bounds3 UNIT = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
    private static final String SPRITE = "orthlib:test";

    @Test void everyQuadCarriesTheGamesOwnFormat() {
        List<MeshMaterial> materials = List.of(new MeshMaterial(SPRITE, 0x80a06020, 3, true),
                new MeshMaterial(SPRITE, 0x80a06020, 3, true, LightFloor.of(7, 11)));
        ArrayList<MeshQuad> quads = new ArrayList<>();
        for (BoxFace face : BoxFace.values()) {
            for (int material = 0; material < 2; material++) {
                MeshQuad general = MeshQuad.cuboidFace(UNIT, face, material, false);
                quads.add(general);
                quads.add(MeshQuad.of(general.vertices(), material, Optional.of(face)));
            }
        }
        Object atlas = new Object();
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, materials), atlas,
                Map.of(SPRITE, new LightFloorBakeTest.Sprite()), () -> { });
        List<BakedQuad> baked = all(plan.borrowModel(atlas));
        assertEquals(quads.size(), baked.size());
        int item = 0, block = 0;
        for (BakedQuad quad : baked) {
            if (quad.getFormat() == DefaultVertexFormats.ITEM) item++;
            else if (quad.getFormat() == DefaultVertexFormats.BLOCK) block++;
            else fail("Quad format is neither the game's ITEM nor its BLOCK object");
        }
        assertEquals(12, item);
        assertEquals(12, block);
    }

    /** Mirrors the quad-side conditions of Quadrature's {@code TableLighter.putQuad} (../Quadrature). */
    @Test void quadratureDirectPathTakesUnflooredQuadsOnly() {
        Object atlas = new Object();
        LightFloorBakeTest.Sprite sprite = new LightFloorBakeTest.Sprite();
        for (BoxFace face : BoxFace.values()) {
            MeshQuad source = MeshQuad.cuboidFace(UNIT, face, 0, false);
            BakedQuad plain = bakeOne(source, new MeshMaterial(SPRITE, -1, -1, true), atlas, sprite);
            BakedQuad floored = bakeOne(source, new MeshMaterial(SPRITE, -1, -1, true, LightFloor.full()), atlas, sprite);
            assertTrue(takesDirectPath(plain), face.name());
            assertFalse(takesDirectPath(floored), face.name() + ": a floored quad keeps Forge's lighter");
            BakedQuad copied = new BakedQuad(plain.getVertexData(), plain.getTintIndex(), plain.getFace(),
                    plain.getSprite(), plain.shouldApplyDiffuseLighting(), new VertexFormat(DefaultVertexFormats.ITEM));
            assertEquals(DefaultVertexFormats.ITEM, copied.getFormat());
            assertFalse(takesDirectPath(copied), face.name() + ": an equal copy of ITEM is not ITEM");
        }
    }

    private static boolean takesDirectPath(BakedQuad quad) {
        if (quad.getFormat() != DefaultVertexFormats.ITEM) return false;
        int[] data = quad.getVertexData();
        if (data.length < 4 * 7) return false;
        int firstNormal = data[6];
        return !(normal(firstNormal, 0) == -1 && normal(firstNormal, 8) == -1 && normal(firstNormal, 16) == -1);
    }

    private static float normal(int packed, int shift) { return ((float) (byte) (packed >>> shift)) / 127; }

    private static BakedQuad bakeOne(MeshQuad quad, MeshMaterial material, Object atlas, LightFloorBakeTest.Sprite sprite) {
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(List.of(quad), List.of(material)), atlas, Map.of(SPRITE, sprite), () -> { });
        return plan.borrowModel(atlas).getQuads(null, null, 0).getFirst();
    }

    private static List<BakedQuad> all(IBakedModel model) {
        ArrayList<BakedQuad> result = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing side : EnumFacing.values()) result.addAll(model.getQuads(null, side, 0));
        return result;
    }
}
