package dev.orthlib.api.mesh;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import org.junit.jupiter.api.Test;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MeshContractsTest {
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);
    private static final MeshMaterial MATERIAL = new MeshMaterial("orthlib:test/body", 0x80402010, -1, true);

    @Test void verticesAdmitBoundariesAndRejectNonfiniteOrUnboundedValues() {
        assertEquals(new Point3(-4096, 4096, 0), vertex(-4096, 4096, 0, -4096, 4096).position());
        for (double invalid : new double[] {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -4097, 4097}) {
            assertThrows(IllegalArgumentException.class, () -> vertex(0, 0, 0, invalid, 0));
            assertThrows(IllegalArgumentException.class, () -> vertex(0, 0, 0, 0, invalid));
            assertThrows(IllegalArgumentException.class, () -> vertex(invalid, 0, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> vertex(0, invalid, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> vertex(0, 0, invalid, 0, 0));
        }
        assertThrows(NullPointerException.class, () -> new MeshVertex(null, 0, 0));
    }

    @Test void materialsHaveExplicitBoundedNamesAndNativeTintRange() {
        MeshMaterial material = new MeshMaterial("a-z_0.9:path/to.asset-0", 0x12345678, 65535, false);
        assertEquals("a-z_0.9:path/to.asset-0", material.spriteId());
        assertEquals(0x12345678, material.argb());
        assertEquals(65535, material.tintIndex());
        assertFalse(material.diffuse());
        assertDoesNotThrow(() -> new MeshMaterial("n:" + "p".repeat(254), -1, 0, true));
        for (String invalid : List.of("", "stone", ":stone", "minecraft:", "Minecraft:stone", "minecraft:Stone",
                "minecraft:my stone", "minecraft:stone:extra", "n:" + "p".repeat(255))) {
            assertThrows(IllegalArgumentException.class, () -> new MeshMaterial(invalid, -1, 0, true), invalid);
        }
        assertThrows(IllegalArgumentException.class, () -> new MeshMaterial("n:p", -1, -2, true));
        assertThrows(IllegalArgumentException.class, () -> new MeshMaterial("n:p", -1, 65536, true));
        assertThrows(NullPointerException.class, () -> new MeshMaterial(null, -1, -1, false));
    }

    @Test void cuboidFacesOccupyTheNamedPlanesAndAllFourBoundsCorners() {
        double[] low = {-0.375, 0.125, 0.25};
        double[] high = {0.875, 0.75, 0.625};
        Bounds3 bounds = Bounds3.of(low[0], low[1], low[2], high[0], high[1], high[2]);
        for (BoxFace side : BoxFace.values()) {
            MeshQuad quad = MeshQuad.cuboidFace(bounds, side, 7, false);
            assertEquals(7, quad.material());
            assertEquals(side, quad.lightFace());
            assertNormal(axisNormal(side), quad.normal());
            int axis = side.axis(), first = (axis + 1) % 3, second = (axis + 2) % 3;
            int seen = 0;
            for (MeshVertex vertex : quad.vertices()) {
                double[] p = coordinates(vertex.position());
                assertEquals(side.sign() < 0 ? low[axis] : high[axis], p[axis]);
                assertTrue(p[first] == low[first] || p[first] == high[first]);
                assertTrue(p[second] == low[second] || p[second] == high[second]);
                int corner = (p[first] == high[first] ? 1 : 0) | (p[second] == high[second] ? 2 : 0);
                assertEquals(0, seen & (1 << corner));
                seen |= 1 << corner;
                double u = axis == 0 ? p[2] : p[0];
                boolean reversed = side == BoxFace.MIN_Z || side == BoxFace.MAX_X;
                assertEquals(reversed ? 1 - u : u, vertex.u());
                assertEquals(axis == 1 ? p[2] : 1 - p[1], vertex.v());
            }
            assertEquals(15, seen);
            assertWinding(quad);
        }
    }

    @Test void downMirrorUsesNonunitZBoundsAndKeepsGeometryAttached() {
        Bounds3 bounds = Bounds3.of(.125, .25, .375, .875, .75, .625);
        for (BoxFace side : BoxFace.values()) {
            MeshQuad plain = MeshQuad.cuboidFace(bounds, side, 0, false);
            MeshQuad mirrored = MeshQuad.cuboidFace(bounds, side, 0, true);
            for (int i = 0; i < 4; i++) {
                MeshVertex before = plain.vertices().get(i), after = mirrored.vertices().get(i);
                assertEquals(before.position(), after.position());
                assertEquals(before.u(), after.u());
                assertEquals(side == BoxFace.MIN_Y ? 1 - before.v() : before.v(), after.v());
            }
            assertNormal(plain.normal(), mirrored.normal());
        }
    }

    @Test void convexPlanarNonParallelogramRetainsItsCoordinatesAndUv() {
        List<MeshVertex> vertices = List.of(vertex(0, 0, 0, 0, 0), vertex(2, 0, 0, 1, 0),
                vertex(1.5, 1, 0, .75, 1), vertex(.25, 1, 0, .125, 1));
        MeshQuad quad = MeshQuad.of(vertices, 3, Optional.empty());
        assertEquals(vertices, quad.vertices());
        assertNormal(new Point3(0, 0, 1), quad.normal());
        assertEquals(BoxFace.MAX_Z, quad.lightFace());
        assertWinding(quad);
    }

    @Test void rejectsRepeatedCollinearConcaveCrossedAndNonplanarGeometry() {
        MeshVertex a = vertex(0, 0, 0, 0, 0), b = vertex(1, 0, 0, 1, 0);
        MeshVertex c = vertex(1, 1, 0, 1, 1), d = vertex(0, 1, 0, 0, 1);
        assertBadQuad(List.of(a, b, c, a));
        assertBadQuad(List.of(a, b, vertex(2, 0, 0, 0, 0), vertex(3, 0, 0, 0, 0)));
        assertBadQuad(List.of(a, b, vertex(.25, .25, 0, 0, 0), d));
        assertBadQuad(List.of(a, c, b, d));
        assertBadQuad(List.of(a, b, c, vertex(0, 1, .01, 0, 1)));
        assertBadQuad(List.of(a, vertex(.5, 0, 0, .5, 0), b, d));
        assertBadQuad(List.of(vertex(0, 0, 0, 0, 0), vertex(.1, .2, .3, 1, 0),
                vertex(.2, .4, .6, 1, 1), vertex(.3, .6, .9, 0, 1)));
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(List.of(a, b, c), 0, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(List.of(a, b, c, d), -1, Optional.empty()));
    }

    @Test void coreRetainsRepresentedDoubleGeometryUntilNativeFloatAdmission() {
        double upper = 1 + Math.scalb(1.0, -40);
        assertEquals((float) 1, (float) upper);
        MeshQuad quad = MeshQuad.of(List.of(vertex(1, 0, 0, 0, 0), vertex(upper, 0, 0, 1, 0),
                vertex(upper, 1, 0, 1, 1), vertex(1, 1, 0, 0, 1)), 0, Optional.empty());
        assertEquals(upper, quad.vertices().get(1).position().x());
        assertNormal(new Point3(0, 0, 1), quad.normal());
    }

    @Test void tinyNonzeroEdgesDoNotUnderflowNormalAdmission() {
        double side = 1e-200;
        assertEquals(0, side * side);
        MeshQuad quad = MeshQuad.of(List.of(vertex(0, 0, 0, 0, 0), vertex(side, 0, 0, 1, 0),
                vertex(side, side, 0, 1, 1), vertex(0, side, 0, 0, 1)), 0, Optional.empty());
        assertNormal(new Point3(0, 0, 1), quad.normal());
        assertEquals(BoxFace.MAX_Z, quad.lightFace());
    }

    @Test void cullFaceIsExplicitConsumerPolicyAndTransformsClearIt() {
        MeshQuad generated = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        assertEquals(Optional.empty(), generated.cullFace());
        MeshQuad admitted = MeshQuad.of(generated.vertices(), 0, Optional.of(BoxFace.MAX_Z));
        assertEquals(Optional.of(BoxFace.MAX_Z), admitted.cullFace());
        for (Affine3 transform : List.of(Affine3.identity(), Affine3.translation(.25, 0, 0), Affine3.scale(-1, 1, 1))) {
            assertEquals(Optional.empty(), admitted.transformed(transform).cullFace());
        }
    }

    @Test void nonuniformShearUsesOutwardInverseTransposeNormal() {
        Affine3 transform = Affine3.of(2, 1, 0, 4, 0, 3, 0, -2, 0, 0, 4, 8);
        for (BoxFace side : BoxFace.values()) {
            MeshQuad before = MeshQuad.cuboidFace(UNIT, side, 2, true);
            MeshQuad after = before.transformed(transform);
            assertNormal(transform.normal(side), after.normal());
            assertEquals(2, after.material());
            assertTransformedVertices(before, after, transform);
            assertWinding(after);
        }
        assertNormal(new Point3(-3 / Math.sqrt(10), 1 / Math.sqrt(10), 0),
                MeshQuad.cuboidFace(UNIT, BoxFace.MIN_X, 0, false).transformed(transform).normal());
    }

    @Test void reflectionsReverseWindingWithoutDetachingUvFromVertices() {
        for (Affine3 transform : List.of(Affine3.scale(-2, 3, 4), Affine3.scale(2, -3, 4),
                Affine3.scale(2, 3, -4), Affine3.scale(-2, -3, -4),
                Affine3.of(2, 1, 0, 4, 0, 3, 0, -2, 0, 0, -4, 8))) {
            for (BoxFace side : BoxFace.values()) {
                MeshQuad before = MeshQuad.cuboidFace(UNIT, side, 0, true);
                MeshQuad after = before.transformed(transform);
                assertNormal(transform.normal(side), after.normal());
                assertTransformedVertices(before, after, transform);
                assertWinding(after);
            }
        }
    }

    @Test void lightFaceUsesDominantNormalAndXThenYTies() {
        MeshQuad xyTie = MeshQuad.of(List.of(vertex(0, 0, 0, 0, 0), vertex(0, 0, 1, 1, 0),
                vertex(1, -1, 1, 1, 1), vertex(1, -1, 0, 0, 1)), 0, Optional.empty());
        assertEquals(BoxFace.MAX_X, xyTie.lightFace());
        assertNormal(new Point3(1 / Math.sqrt(2), 1 / Math.sqrt(2), 0), xyTie.normal());
        MeshQuad yzTie = MeshQuad.of(List.of(vertex(0, 0, 0, 0, 0), vertex(1, 0, 0, 1, 0),
                vertex(1, 1, -1, 1, 1), vertex(0, 1, -1, 0, 1)), 0, Optional.empty());
        assertEquals(BoxFace.MAX_Y, yzTie.lightFace());
        MeshQuad reversed = MeshQuad.of(List.of(xyTie.vertices().get(0), xyTie.vertices().get(3),
                xyTie.vertices().get(2), xyTie.vertices().get(1)), 0, Optional.empty());
        assertEquals(BoxFace.MIN_X, reversed.lightFace());
    }

    @Test void transformedAdmissionRejectsOutOfBoundsAndRoundedCollapse() {
        MeshQuad unit = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        assertThrows(IllegalArgumentException.class, () -> unit.transformed(Affine3.translation(4096, 0, 0)));
        MeshQuad thin = MeshQuad.of(List.of(vertex(0, 0, 0, 0, 0), vertex(Math.scalb(1, -45), 0, 0, 1, 0),
                vertex(Math.scalb(1, -45), 1, 0, 1, 1), vertex(0, 1, 0, 0, 1)), 0, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> thin.transformed(Affine3.translation(4096, 0, 0)));
    }

    @Test void admittedDescriptionsDefensivelyCopyCallerCollections() {
        List<MeshVertex> vertices = new ArrayList<>(MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false).vertices());
        MeshQuad quad = MeshQuad.of(vertices, 0, Optional.empty());
        List<MeshVertex> original = List.copyOf(vertices);
        vertices.clear();
        assertEquals(original, quad.vertices());
        assertThrows(UnsupportedOperationException.class, () -> quad.vertices().clear());
        List<MeshQuad> quads = new ArrayList<>(List.of(quad));
        List<MeshMaterial> materials = new ArrayList<>(List.of(MATERIAL));
        MeshDefinition definition = MeshDefinition.of(quads, materials);
        quads.clear(); materials.clear();
        assertEquals(List.of(quad), definition.quads());
        assertEquals(List.of(MATERIAL), definition.materials());
        assertEquals(1, definition.quadCount());
        assertEquals(4, definition.vertexCount());
        assertEquals(1, definition.materialCount());
        assertThrows(UnsupportedOperationException.class, () -> definition.quads().clear());
        assertThrows(UnsupportedOperationException.class, () -> definition.materials().clear());
    }

    @Test void definitionsRejectUnknownMaterialAndBoundBothCollectionsBeforeTraversal() {
        MeshQuad quad = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        MeshQuad unknown = MeshQuad.of(quad.vertices(), 1, Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(List.of(unknown), List.of(MATERIAL)));
        for (int count : new int[] {-1, 0, 16_385, Integer.MAX_VALUE}) {
            GuardedList<MeshQuad> badQuads = new GuardedList<>(quad, count, Integer.MAX_VALUE, 0, false, true);
            assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(badQuads, List.of(MATERIAL)));
            assertEquals(0, badQuads.reads);
            GuardedList<MeshQuad> unreadQuads = new GuardedList<>(quad, 1, 1, 0, false, false);
            GuardedList<MeshMaterial> badMaterials = new GuardedList<>(MATERIAL, count, Integer.MAX_VALUE, 0, false, true);
            assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(unreadQuads, badMaterials));
            assertEquals(0, unreadQuads.reads, "Both counts are checked before copying either input");
            assertEquals(0, badMaterials.reads);
        }
    }

    @Test void definitionsAdmitExactMaximumCountsAndRejectEmptyInputs() {
        MeshQuad quad = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        MeshDefinition manyQuads = MeshDefinition.of(Collections.nCopies(16_384, quad), List.of(MATERIAL));
        assertEquals(16_384, manyQuads.quadCount());
        assertEquals(65_536, manyQuads.vertexCount());
        MeshDefinition manyMaterials = MeshDefinition.of(List.of(quad), Collections.nCopies(16_384, MATERIAL));
        assertEquals(16_384, manyMaterials.materialCount());
        assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(List.of(), List.of(MATERIAL)));
        assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(List.of(quad), List.of()));
    }

    @Test void boundedCopiesIgnoreCallerToArrayAndRejectChangedCounts() {
        MeshQuad quad = MeshQuad.cuboidFace(UNIT, BoxFace.MAX_Z, 0, false);
        GuardedList<MeshQuad> stableQuads = new GuardedList<>(quad, 1, 1, 1, false, false);
        GuardedList<MeshMaterial> stableMaterials = new GuardedList<>(MATERIAL, 1, 1, 1, false, false);
        MeshDefinition definition = MeshDefinition.of(stableQuads, stableMaterials);
        assertEquals(1, definition.quadCount());
        assertEquals(1, stableQuads.reads);
        assertEquals(1, stableMaterials.reads);
        GuardedList<MeshQuad> growingQuads = new GuardedList<>(quad, 1, 1, 1, true, false);
        assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(growingQuads, List.of(MATERIAL)));
        assertEquals(1, growingQuads.reads);
        GuardedList<MeshMaterial> growingMaterials = new GuardedList<>(MATERIAL, 1, 1, 1, true, false);
        assertThrows(IllegalArgumentException.class, () -> MeshDefinition.of(List.of(quad), growingMaterials));
        assertEquals(1, growingMaterials.reads);
    }

    @Test void quadCopyBoundsShortAndEndlessIterators() {
        MeshVertex vertex = vertex(0, 0, 0, 0, 0);
        GuardedList<MeshVertex> excessive = new GuardedList<>(vertex, 5, Integer.MAX_VALUE, 0, false, true);
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(excessive, 0, Optional.empty()));
        assertEquals(0, excessive.reads);
        GuardedList<MeshVertex> endless = new GuardedList<>(vertex, 4, Integer.MAX_VALUE, 4, false, true);
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(endless, 0, Optional.empty()));
        assertEquals(4, endless.reads);
        GuardedList<MeshVertex> shortList = new GuardedList<>(vertex, 4, 3, 4, false, false);
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(shortList, 0, Optional.empty()));
        assertEquals(3, shortList.reads);
    }

    private static void assertBadQuad(List<MeshVertex> vertices) {
        assertThrows(IllegalArgumentException.class, () -> MeshQuad.of(vertices, 0, Optional.empty()));
    }

    private static MeshVertex vertex(double x, double y, double z, double u, double v) {
        return new MeshVertex(new Point3(x, y, z), u, v);
    }

    private static Point3 axisNormal(BoxFace side) {
        return new Point3(side.axis() == 0 ? side.sign() : 0, side.axis() == 1 ? side.sign() : 0,
                side.axis() == 2 ? side.sign() : 0);
    }

    private static void assertNormal(Point3 expected, Point3 actual) {
        assertEquals(expected.x(), actual.x(), 1e-12);
        assertEquals(expected.y(), actual.y(), 1e-12);
        assertEquals(expected.z(), actual.z(), 1e-12);
        assertEquals(1, Math.hypot(Math.hypot(actual.x(), actual.y()), actual.z()), 1e-12);
    }

    private static void assertTransformedVertices(MeshQuad before, MeshQuad after, Affine3 transform) {
        assertEquals(4, after.vertices().size());
        for (MeshVertex original : before.vertices()) {
            Point3 expected = transform.toQuery(original.position());
            assertEquals(1, after.vertices().stream().filter(vertex -> vertex.position().equals(expected)
                    && vertex.u() == original.u() && vertex.v() == original.v()).count());
        }
    }

    private static void assertWinding(MeshQuad quad) {
        List<MeshVertex> vertices = quad.vertices();
        for (int[] triangle : new int[][] {{0, 1, 2}, {0, 2, 3}}) {
            Point3 a = vertices.get(triangle[0]).position();
            Point3 b = vertices.get(triangle[1]).position();
            Point3 c = vertices.get(triangle[2]).position();
            double[] ab = {b.x() - a.x(), b.y() - a.y(), b.z() - a.z()};
            double[] ac = {c.x() - a.x(), c.y() - a.y(), c.z() - a.z()};
            Point3 n = quad.normal();
            double dot = (ab[1] * ac[2] - ab[2] * ac[1]) * n.x()
                    + (ab[2] * ac[0] - ab[0] * ac[2]) * n.y()
                    + (ab[0] * ac[1] - ab[1] * ac[0]) * n.z();
            assertTrue(dot > 0, "Both output triangles retain coherent outward winding");
        }
    }

    private static double[] coordinates(Point3 point) { return new double[] {point.x(), point.y(), point.z()}; }

    private static final class GuardedList<E> extends AbstractList<E> {
        private final E element;
        private final int count;
        private final int available;
        private final int budget;
        private final boolean grows;
        private final boolean endless;
        private int reads;

        GuardedList(E element, int count, int available, int budget, boolean grows, boolean endless) {
            this.element = element;
            this.count = count;
            this.available = available;
            this.budget = budget;
            this.grows = grows;
            this.endless = endless;
        }

        @Override public int size() { return count + (grows && reads > 0 ? 1 : 0); }
        @Override public E get(int index) {
            if (index < 0 || index >= available) throw new IndexOutOfBoundsException(index);
            if (++reads > budget) throw new AssertionError("Caller traversal exceeded the admitted count");
            return element;
        }
        @Override public Iterator<E> iterator() {
            return new Iterator<>() {
                private int index;
                @Override public boolean hasNext() { return endless || index < available; }
                @Override public E next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    return get(index++);
                }
            };
        }
        @Override public Object[] toArray() { throw new AssertionError("Caller-controlled bulk allocation is forbidden"); }
        @Override public <T> T[] toArray(T[] array) { throw new AssertionError("Caller-controlled bulk traversal is forbidden"); }
    }
}
