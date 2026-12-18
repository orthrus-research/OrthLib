package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.LightFloor;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.junit.jupiter.api.Test;

/** Packed bytes of light floors, against vertices written through the game's own buffer. */
class LightFloorBakeTest {
    private static final Bounds3 UNIT = new Bounds3(new Point3(0, 0, 0), new Point3(1, 1, 1));
    private static final String SPRITE = "orthlib:test";

    @Test void floorsPackAsTheGamesOwnBlockVertices() {
        ArrayList<MeshMaterial> materials = new ArrayList<>();
        ArrayList<MeshQuad> quads = new ArrayList<>();
        BoxFace[] faces = BoxFace.values();
        for (int block = 0; block <= 15; block++) {
            for (int sky = 0; sky <= 15; sky++) {
                if (block == 0 && sky == 0) continue;
                quads.add(MeshQuad.cuboidFace(UNIT, faces[materials.size() % 6], materials.size(), false));
                materials.add(new MeshMaterial(SPRITE, 0x80a06020, -1, true, LightFloor.of(block, sky)));
            }
        }
        Sprite sprite = new Sprite();
        Object atlas = new Object();
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, materials), atlas, Map.of(SPRITE, sprite), () -> { });
        List<BakedQuad> baked = plan.borrowModel(atlas).getQuads(null, null, 0);
        assertEquals(255, baked.size());
        assertEquals(255L * 4 * 28, plan.packedVertexBytes());
        for (int index = 0; index < baked.size(); index++) {
            BakedQuad quad = baked.get(index);
            LightFloor floor = materials.get(index).lightFloor();
            assertSame(DefaultVertexFormats.BLOCK, quad.getFormat());
            assertEquals(-1, quad.getTintIndex());
            assertTrue(quad.shouldApplyDiffuseLighting());
            BufferBuilder oracle = new BufferBuilder(64);
            oracle.begin(7, DefaultVertexFormats.BLOCK);
            for (MeshVertex vertex : quads.get(index).vertices()) {
                oracle.pos(vertex.position().x(), vertex.position().y(), vertex.position().z())
                        .color(0xa0, 0x60, 0x20, 0x80)
                        .tex(sprite.getInterpolatedU(vertex.u() * 16), sprite.getInterpolatedV(vertex.v() * 16))
                        .lightmap(floor.sky() << 4, floor.block() << 4)
                        .endVertex();
            }
            assertArrayEquals(words(oracle, 28), quad.getVertexData(), "floor " + floor);
            for (int vertex = 0; vertex < 4; vertex++) {
                int lightmap = quad.getVertexData()[vertex * 7 + 6];
                assertEquals(floor.block() * 16, lightmap & 0xFFFF);
                assertEquals(floor.sky() * 16, lightmap >>> 16);
            }
        }
    }

    @Test void unflooredQuadsKeepTheirItemBytes() {
        Sprite sprite = new Sprite();
        Object atlas = new Object();
        MeshMaterial plain = new MeshMaterial(SPRITE, 0x80a06020, 3, false);
        for (BoxFace face : BoxFace.values()) {
            MeshQuad source = MeshQuad.cuboidFace(UNIT, face, 0, false);
            MeshPlan plan = MeshPlan.bake(MeshDefinition.of(List.of(source), List.of(plain)), atlas, Map.of(SPRITE, sprite), () -> { });
            BakedQuad quad = plan.borrowModel(atlas).getQuads(null, null, 0).getFirst();
            assertSame(DefaultVertexFormats.ITEM, quad.getFormat());
            BufferBuilder oracle = new BufferBuilder(64);
            oracle.begin(7, new VertexFormat(DefaultVertexFormats.ITEM));
            Point3 normal = source.normal();
            for (MeshVertex vertex : source.vertices()) {
                oracle.pos(vertex.position().x(), vertex.position().y(), vertex.position().z())
                        .color(0xa0, 0x60, 0x20, 0x80)
                        .tex(sprite.getInterpolatedU(vertex.u() * 16), sprite.getInterpolatedV(vertex.v() * 16))
                        .normal((float) normal.x(), (float) normal.y(), (float) normal.z())
                        .endVertex();
            }
            assertArrayEquals(words(oracle, 28), quad.getVertexData(), face.name());
        }
    }

    @Test void oneModelHoldsBothFormats() {
        Sprite sprite = new Sprite();
        Object atlas = new Object();
        List<MeshMaterial> materials = List.of(new MeshMaterial(SPRITE, -1, -1, true),
                new MeshMaterial(SPRITE, -1, -1, true, LightFloor.full()));
        List<MeshQuad> quads = List.of(MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false),
                MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 1, false), MeshQuad.cuboidFace(UNIT, BoxFace.MIN_Z, 0, false));
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(quads, materials), atlas, Map.of(SPRITE, sprite), () -> { });
        List<BakedQuad> baked = plan.borrowModel(atlas).getQuads(null, null, 0);
        assertSame(DefaultVertexFormats.ITEM, baked.get(0).getFormat());
        assertSame(DefaultVertexFormats.BLOCK, baked.get(1).getFormat());
        assertSame(DefaultVertexFormats.ITEM, baked.get(2).getFormat());
        assertEquals(0x00F000F0, baked.get(1).getVertexData()[6]);
        for (BakedQuad quad : baked) assertEquals(28, quad.getVertexData().length);
        assertEquals(3L * 4 * 28, plan.packedVertexBytes());
    }

    /**
     * The item renderer takes Forge's slow path for a quad whose format is not its buffer's.
     * A floored quad has no normal, so its item vertices carry a zero normal; the rest is kept.
     */
    @Test void aFlooredQuadDrawnAsAnItemHasNoNormal() {
        Sprite sprite = new Sprite();
        Object atlas = new Object();
        MeshQuad source = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Y, 0, false);
        MeshPlan plan = MeshPlan.bake(MeshDefinition.of(List.of(source),
                List.of(new MeshMaterial(SPRITE, -1, -1, true, LightFloor.full()))), atlas, Map.of(SPRITE, sprite), () -> { });
        BakedQuad quad = plan.borrowModel(atlas).getQuads(null, null, 0).getFirst();
        BufferBuilder item = new BufferBuilder(64);
        item.begin(7, DefaultVertexFormats.ITEM);
        net.minecraftforge.client.model.pipeline.LightUtil.renderQuadColor(item, quad, -1);
        assertEquals(4, item.getVertexCount());
        int[] words = words(item, 28);
        for (int vertex = 0; vertex < 4; vertex++) {
            for (int word = 0; word < 3; word++) assertEquals(quad.getVertexData()[vertex * 7 + word], words[vertex * 7 + word]);
            assertEquals(quad.getVertexData()[vertex * 7 + 4], words[vertex * 7 + 4]);
            assertEquals(quad.getVertexData()[vertex * 7 + 5], words[vertex * 7 + 5]);
            assertEquals(0, words[vertex * 7 + 6] & 0xFFFFFF, "no normal reaches the item buffer");
        }
    }

    private static int[] words(BufferBuilder buffer, int count) {
        IntBuffer ints = buffer.getByteBuffer().asIntBuffer();
        int[] out = new int[count];
        ints.get(out);
        return out;
    }

    static class Sprite extends TextureAtlasSprite {
        Sprite() {
            super(SPRITE);
            setIconWidth(16); setIconHeight(16); initSprite(128, 128, 16, 32, false);
        }
    }
}
