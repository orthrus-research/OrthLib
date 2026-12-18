package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.minecraft.geometry.Facings;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockPart;
import net.minecraft.client.renderer.block.model.BlockPartFace;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.vector.Vector3f;

/**
 * {@link MeshQuad#cuboidFace} against the game's own face for the same box: a {@link BlockPart} whose faces give no
 * UVs, so it fills in its default UVs, baked by {@link FaceBakery}. OrthLib's UVs, in block units, are taken to the
 * atlas through the same sprite as the game's baker takes its own.
 */
class GameFaceUvTest {

    private static final FaceBakery BAKERY = new FaceBakery();
    private static final Sprite SPRITE = new Sprite();

    /** The game's default face for the box, baked: at each vertex its position and its atlas UV. */
    private static double[][] baked(Vector3f from, Vector3f to, EnumFacing facing) {
        Map<EnumFacing, BlockPartFace> faces = new EnumMap<>(EnumFacing.class);
        faces.put(facing, new BlockPartFace(null, -1, "orthlib:test", new BlockFaceUV(null, 0)));
        BlockPart part = new BlockPart(from, to, faces, null, true);
        BlockPartFace face = part.mapFaces.get(facing);
        BakedQuad quad = BAKERY.makeBakedQuad(part.positionFrom, part.positionTo, face, SPRITE, facing,
                ModelRotation.X0_Y0, part.partRotation, false, part.shade);
        int[] data = quad.getVertexData();
        int stride = data.length / 4;
        double[][] vertices = new double[4][];
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = vertex * stride;
            double u = Float.intBitsToFloat(data[base + 4]), v = Float.intBitsToFloat(data[base + 5]);
            vertices[vertex] = new double[] {Float.intBitsToFloat(data[base]), Float.intBitsToFloat(data[base + 1]),
                    Float.intBitsToFloat(data[base + 2]), u, v};
        }
        return vertices;
    }

    private static int at(MeshQuad quad, Point3 position) {
        for (int index = 0; index < 4; index++) {
            if (quad.vertices().get(index).position().equals(position)) return index;
        }
        throw new AssertionError("No vertex at " + position);
    }

    /**
     * Where the game's baker puts a UV of OrthLib's in the atlas: it takes each corner's UV 0.001 of the way towards
     * the opposite corner's before interpolating through the sprite.
     */
    private static double[] atlas(MeshQuad quad, int index) {
        MeshVertex vertex = quad.vertices().get(index), opposite = quad.vertices().get((index + 2) % 4);
        return new double[] {
                SPRITE.getInterpolatedU(16 * vertex.u() * 0.999 + 16 * opposite.u() * 0.001),
                SPRITE.getInterpolatedV(16 * vertex.v() * 0.999 + 16 * opposite.v() * 0.001)};
    }

    /**
     * On a full block and on partial boxes, every face of {@code cuboidFace} has, at each corner, the U the game's
     * default face has there, and V too on every side and on the top. The bottom's V is OrthLib's own documented
     * choice, the caller's {@code mirrorDownV}: with the mirror it is the game's V on a full block, and on a partial
     * box it mirrors within the box rather than within the block, so only its U is compared there.
     */
    @Test void cuboidFaceUvsAreTheGamesDefaultUvs() {
        List<float[]> boxes = List.of(new float[] {0, 0, 0, 16, 16, 16}, new float[] {2, 4, 6, 10, 12, 14},
                new float[] {1, 0, 3, 16, 9, 12}, new float[] {0, 5, 0, 7, 16, 16});
        List<String> differences = new ArrayList<>();
        for (float[] box : boxes) {
            Vector3f from = new Vector3f(box[0], box[1], box[2]), to = new Vector3f(box[3], box[4], box[5]);
            boolean full = box[0] == 0 && box[1] == 0 && box[2] == 0 && box[3] == 16 && box[4] == 16 && box[5] == 16;
            Bounds3 bounds = new Bounds3(new Point3(box[0] / 16, box[1] / 16, box[2] / 16),
                    new Point3(box[3] / 16, box[4] / 16, box[5] / 16));
            for (EnumFacing facing : EnumFacing.values()) {
                BoxFace face = Facings.face(facing);
                MeshQuad ours = MeshQuad.cuboidFace(bounds, face, 0, true);
                for (double[] game : baked(from, to, facing)) {
                    Point3 position = new Point3(game[0], game[1], game[2]);
                    double[] expected = atlas(ours, at(ours, position));
                    String where = face + " of " + bounds + " at " + position;
                    if (Math.abs(game[3] - expected[0]) > 1e-6) differences.add("U of " + where);
                    if ((face != BoxFace.MIN_Y || full) && Math.abs(game[4] - expected[1]) > 1e-6) {
                        differences.add("V of " + where);
                    }
                }
            }
        }
        assertEquals(List.of(), differences);
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite() {
            super("orthlib:test");
            setIconWidth(16); setIconHeight(16); initSprite(128, 128, 16, 32, false);
        }
    }
}
