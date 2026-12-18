package dev.orthlib.client.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import dev.orthlib.api.mesh.UvTurn;
import dev.orthlib.minecraft.geometry.Facings;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockPartFace;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.vector.Vector3f;

/**
 * OrthLib's orientations and UV turns against the game's own model rotations and face baking: the game's
 * {@link ModelRotation} for orientations, and {@link FaceBakery} with a {@link BlockFaceUV} rotation for UV turns.
 */
class GameOrientationTest {

    private static Orientation of(ModelRotation rotation) {
        Orientation found = null;
        for (Orientation orientation : Orientation.all()) {
            boolean all = true;
            for (EnumFacing facing : EnumFacing.values()) {
                all &= rotation.rotateFace(facing) == Facings.facing(orientation.apply(Facings.face(facing)));
            }
            if (all) {
                assertNull(found, "two orientations match " + rotation);
                found = orientation;
            }
        }
        assertNotNull(found, "no orientation matches " + rotation);
        return found;
    }

    /**
     * Each of the game's 16 model rotations is one of the 24, all distinct, and each is its X turn followed by its Y
     * turn, where the game's model X and Y turns of 90 degrees are OrthLib's quarter turns by -1 about MAX_X and MAX_Y.
     */
    @Test void theGamesModelRotationsAreOrientations() {
        Set<Orientation> seen = new HashSet<>();
        for (ModelRotation rotation : ModelRotation.values()) seen.add(of(rotation));
        assertEquals(ModelRotation.values().length, seen.size());
        assertEquals(16, seen.size());
        for (int x = 0; x < 4; x++) for (int y = 0; y < 4; y++) {
            Orientation expected = Orientation.quarterTurn(BoxFace.MAX_X, -x).then(Orientation.quarterTurn(BoxFace.MAX_Y, -y));
            assertSame(expected, of(ModelRotation.getModelRotation(x * 90, y * 90)), "x " + x * 90 + " y " + y * 90);
        }
    }

    private static final FaceBakery BAKERY = new FaceBakery();

    /** The game's quad for one face of a box, read back as an OrthLib quad: positions and the atlas UVs. */
    private static MeshQuad baked(Vector3f from, Vector3f to, EnumFacing facing, float[] uvs, int rotation) {
        BlockPartFace face = new BlockPartFace(null, -1, "orthlib:test", new BlockFaceUV(uvs.clone(), rotation));
        BakedQuad quad = BAKERY.makeBakedQuad(from, to, face, new Sprite(), facing, ModelRotation.X0_Y0, null, false, true);
        int[] data = quad.getVertexData();
        int stride = data.length / 4;
        List<MeshVertex> vertices = new ArrayList<>(4);
        for (int vertex = 0; vertex < 4; vertex++) {
            int base = vertex * stride;
            Point3 position = new Point3(Float.intBitsToFloat(data[base]), Float.intBitsToFloat(data[base + 1]),
                    Float.intBitsToFloat(data[base + 2]));
            vertices.add(new MeshVertex(position, Float.intBitsToFloat(data[base + 4]), Float.intBitsToFloat(data[base + 5])));
        }
        return MeshQuad.of(vertices, 0, Optional.empty());
    }

    private static double[] uvAt(MeshQuad quad, Point3 position) {
        for (MeshVertex vertex : quad.vertices()) {
            if (vertex.position().equals(position)) return new double[] {vertex.u(), vertex.v()};
        }
        throw new AssertionError("No vertex at " + position);
    }

    /**
     * For every face of a full and of a partial box, the game's face baked with a UV rotation of 90, 180 and 270
     * degrees shows, at every corner, the UV that OrthLib's turn by one, two and three quarter turns gives the face
     * baked with no rotation. The game's vertices also wind counterclockwise as seen from outside, so these turns
     * are clockwise as seen from outside.
     */
    @Test void theGamesFaceRotationIsTheUvTurn() {
        List<Vector3f[]> boxes = List.of(new Vector3f[] {new Vector3f(0, 0, 0), new Vector3f(16, 16, 16)},
                new Vector3f[] {new Vector3f(2, 4, 6), new Vector3f(10, 12, 14)});
        List<float[]> regions = List.of(new float[] {0, 0, 16, 16}, new float[] {2, 4, 10, 12});
        for (int box = 0; box < 2; box++) {
            Vector3f from = boxes.get(box)[0], to = boxes.get(box)[1];
            for (EnumFacing facing : EnumFacing.values()) {
                MeshQuad plain = baked(from, to, facing, regions.get(box), 0);
                BoxFace face = Facings.face(facing);
                double[] outward = new double[3];
                outward[face.axis()] = face.sign();
                assertEquals(new Point3(outward[0], outward[1], outward[2]), plain.normal(), facing.toString());
                for (int turns = 1; turns < 4; turns++) {
                    MeshQuad game = baked(from, to, facing, regions.get(box), turns * 90);
                    MeshQuad ours = plain.turnedUvs(UvTurn.of(turns, false));
                    for (MeshVertex vertex : game.vertices()) {
                        assertArrayEquals(new double[] {vertex.u(), vertex.v()}, uvAt(ours, vertex.position()),
                                facing + " turned " + turns * 90);
                    }
                }
            }
        }
    }

    /** The game mirrors a face by giving its UV region with U reversed; OrthLib's mirrored turn gives the same UVs. */
    @Test void aReversedUvRegionIsTheMirroredTurn() {
        Vector3f from = new Vector3f(0, 0, 0), to = new Vector3f(16, 16, 16);
        for (EnumFacing facing : EnumFacing.values()) {
            for (int turns = 0; turns < 4; turns++) {
                MeshQuad plain = baked(from, to, facing, new float[] {0, 0, 16, 16}, turns * 90);
                MeshQuad game = baked(from, to, facing, new float[] {16, 0, 0, 16}, turns * 90);
                MeshQuad ours = plain.turnedUvs(UvTurn.of(0, true));
                for (MeshVertex vertex : game.vertices()) {
                    assertArrayEquals(new double[] {vertex.u(), vertex.v()}, uvAt(ours, vertex.position()),
                            facing + " turned " + turns * 90);
                }
            }
        }
    }

    private static final class Sprite extends TextureAtlasSprite {
        Sprite() {
            super("orthlib:test");
            setIconWidth(16); setIconHeight(16); initSprite(128, 128, 16, 32, false);
        }
    }
}
