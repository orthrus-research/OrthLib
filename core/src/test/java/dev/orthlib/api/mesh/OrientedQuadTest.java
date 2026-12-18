package dev.orthlib.api.mesh;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** {@link MeshQuad#oriented} and {@link MeshQuad#turnedUvs} with {@link UvTurn}. */
class OrientedQuadTest {
    private static final Bounds3 PART = Bounds3.of(0.125, 0.25, 0.375, 0.75, 0.875, 1);
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);

    private static double[] unit(BoxFace face) {
        double[] v = new double[3];
        v[face.axis()] = face.sign();
        return v;
    }

    private static double coordinate(Point3 p, int axis) {
        return axis == 0 ? p.x() : axis == 1 ? p.y() : p.z();
    }

    /** Turns a point about the block centre with the matrix whose columns are the images of the three upper faces. */
    private static Point3 expectedTurn(Orientation orientation, Point3 p) {
        double[] result = {0.5, 0.5, 0.5};
        for (int axis = 0; axis < 3; axis++) {
            double[] column = unit(orientation.apply(axis == 0 ? BoxFace.MAX_X : axis == 1 ? BoxFace.MAX_Y : BoxFace.MAX_Z));
            for (int r = 0; r < 3; r++) result[r] += column[r] * (coordinate(p, axis) - 0.5);
        }
        return new Point3(result[0], result[1], result[2]);
    }

    @Test void orientedQuadsTurnPositionsAboutTheBlockCentreAndKeepUvs() {
        for (Orientation orientation : Orientation.all()) {
            for (BoxFace face : BoxFace.values()) {
                MeshQuad quad = MeshQuad.of(MeshQuad.cuboidFace(PART, face, 3, false).vertices(), 3, Optional.of(face));
                MeshQuad turned = quad.oriented(orientation);
                assertEquals(3, turned.material());
                assertEquals(orientation.apply(face), turned.lightFace());
                assertEquals(Optional.of(orientation.apply(face)), turned.cullFace());
                double[] normal = unit(orientation.apply(face));
                assertEquals(normal[0], turned.normal().x());
                assertEquals(normal[1], turned.normal().y());
                assertEquals(normal[2], turned.normal().z());
                for (int index = 0; index < 4; index++) {
                    MeshVertex before = quad.vertices().get(index), after = turned.vertices().get(index);
                    assertEquals(expectedTurn(orientation, before.position()), after.position());
                    assertEquals(before.u(), after.u());
                    assertEquals(before.v(), after.v());
                }
            }
        }
    }

    @Test void orientingComposesAndKeepsAnEmptyCullFaceEmpty() {
        MeshQuad quad = MeshQuad.cuboidFace(PART, BoxFace.MIN_Z, 0, false);
        assertSame(quad, quad.oriented(Orientation.identity()));
        assertEquals(Optional.empty(), quad.oriented(Orientation.quarterTurn(BoxFace.MAX_Y, 1)).cullFace());
        for (Orientation a : Orientation.all()) for (Orientation b : Orientation.all()) {
            assertEquals(quad.oriented(a.then(b)).vertices(), quad.oriented(a).oriented(b).vertices());
        }
        for (Orientation a : Orientation.all()) {
            assertEquals(quad.vertices(), quad.oriented(a).oriented(a.inverse()).vertices());
        }
        assertThrows(NullPointerException.class, () -> quad.oriented(null));
    }

    @Test void uvTurnsFormAGroupOfEight() {
        List<UvTurn> all = UvTurn.all();
        assertEquals(8, all.size());
        assertEquals(8, new HashSet<>(all).size());
        assertEquals(UvTurn.none(), all.getFirst());
        for (UvTurn a : all) {
            assertEquals(UvTurn.none(), a.then(a.inverse()));
            assertEquals(UvTurn.none(), a.inverse().then(a));
            assertEquals(a, UvTurn.none().then(a));
            for (UvTurn b : all) {
                assertTrue(all.contains(a.then(b)));
                for (UvTurn c : all) assertEquals(a.then(b).then(c), a.then(b.then(c)));
            }
        }
        assertEquals(new UvTurn(1, true), UvTurn.of(-7, true));
        assertThrows(IllegalArgumentException.class, () -> new UvTurn(4, false));
        assertThrows(IllegalArgumentException.class, () -> new UvTurn(-1, false));
    }

    @Test void aQuarterTurnTurnsThePictureClockwiseAsSeenFromOutside() {
        // MAX_Z seen from outside: right is +X, up is +Y. Sprite V runs downward, so UV (0, 0) is the picture's
        // top-left texel, shown at the top-left corner (0, 1). Turned clockwise, it shows at the top-right (1, 1),
        // then the bottom-right (1, 0), then the bottom-left (0, 0).
        MeshQuad quad = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        assertArrayEquals(new double[] {0, 0}, uvAt(quad, 0, 1));
        assertArrayEquals(new double[] {0, 0}, uvAt(quad.turnedUvs(UvTurn.of(1, false)), 1, 1));
        assertArrayEquals(new double[] {0, 0}, uvAt(quad.turnedUvs(UvTurn.of(2, false)), 1, 0));
        assertArrayEquals(new double[] {0, 0}, uvAt(quad.turnedUvs(UvTurn.of(3, false)), 0, 0));
        // Mirrored, the top-left texel shows at the top-right corner and the top-right texel (1, 0) at the top-left.
        MeshQuad mirrored = quad.turnedUvs(UvTurn.of(0, true));
        assertArrayEquals(new double[] {0, 0}, uvAt(mirrored, 1, 1));
        assertArrayEquals(new double[] {1, 0}, uvAt(mirrored, 0, 1));
    }

    private static double[] uvAt(MeshQuad quad, double x, double y) {
        for (MeshVertex vertex : quad.vertices()) {
            if (vertex.position().x() == x && vertex.position().y() == y) return new double[] {vertex.u(), vertex.v()};
        }
        throw new AssertionError("No vertex at " + x + ", " + y);
    }

    @Test void uvTurnsMoveTheExistingUvsAndKeepEverythingElse() {
        for (BoxFace face : BoxFace.values()) {
            MeshQuad quad = MeshQuad.of(MeshQuad.cuboidFace(PART, face, 5, false).vertices(), 5, Optional.of(face));
            assertSame(quad, quad.turnedUvs(UvTurn.none()));
            var original = new HashSet<List<Double>>();
            for (MeshVertex vertex : quad.vertices()) original.add(List.of(vertex.u(), vertex.v()));
            for (UvTurn turn : UvTurn.all()) {
                MeshQuad turned = quad.turnedUvs(turn);
                assertEquals(5, turned.material());
                assertEquals(quad.cullFace(), turned.cullFace());
                assertEquals(quad.normal(), turned.normal());
                var uvs = new HashSet<List<Double>>();
                for (int index = 0; index < 4; index++) {
                    assertEquals(quad.vertices().get(index).position(), turned.vertices().get(index).position());
                    uvs.add(List.of(turned.vertices().get(index).u(), turned.vertices().get(index).v()));
                }
                assertEquals(original, uvs, face + " " + turn);
                for (UvTurn after : UvTurn.all()) {
                    assertEquals(quad.turnedUvs(turn.then(after)).vertices(), turned.turnedUvs(after).vertices());
                }
                assertEquals(quad.vertices(), turned.turnedUvs(turn.inverse()).vertices());
            }
        }
    }

    @Test void theMirrorReflectsUWithinTheQuadsOwnRange() {
        var vertices = new ArrayList<MeshVertex>();
        vertices.add(new MeshVertex(new Point3(0, 0, 0), 0.1, 0.7));
        vertices.add(new MeshVertex(new Point3(1, 0, 0), 0.3, 0.7));
        vertices.add(new MeshVertex(new Point3(1, 1, 0), 0.3, 0.2));
        vertices.add(new MeshVertex(new Point3(0, 1, 0), 0.15, 0.2));
        MeshQuad quad = MeshQuad.of(vertices, 0, Optional.empty());
        MeshQuad mirrored = quad.turnedUvs(UvTurn.of(0, true));
        assertEquals(0.3, mirrored.vertices().get(0).u());
        assertEquals(0.1, mirrored.vertices().get(1).u());
        assertEquals(0.1, mirrored.vertices().get(2).u());
        assertEquals(0.25, mirrored.vertices().get(3).u(), 1e-15);
        assertEquals(0.7, mirrored.vertices().get(0).v());
        assertThrows(NullPointerException.class, () -> quad.turnedUvs(null));
    }
}
