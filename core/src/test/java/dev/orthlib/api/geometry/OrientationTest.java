package dev.orthlib.api.geometry;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Expected values come from an integer oracle written here: every 3x3 matrix with entries -1, 0 and 1, kept when it
 * is a signed permutation with determinant +1. Nothing below reads an expected value from the code under test.
 */
class OrientationTest {
    private static final List<int[]> ORACLE = oracle();

    private static List<int[]> oracle() {
        var found = new ArrayList<int[]>();
        int[] m = new int[9];
        for (int code = 0; code < 19683; code++) {
            int rest = code;
            for (int i = 0; i < 9; i++) { m[i] = rest % 3 - 1; rest /= 3; }
            boolean signedPermutation = true;
            for (int r = 0; r < 3; r++) {
                int row = 0, column = 0;
                for (int c = 0; c < 3; c++) { row += Math.abs(m[r * 3 + c]); column += Math.abs(m[c * 3 + r]); }
                if (row != 1 || column != 1) signedPermutation = false;
            }
            int det = m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6])
                    + m[2] * (m[3] * m[7] - m[4] * m[6]);
            if (signedPermutation && det == 1) found.add(m.clone());
        }
        return found;
    }

    /** The orientation's linear part as integers, row-major, read from its published affine map. */
    private static int[] matrix(Orientation orientation) {
        double[] c = orientation.affine().coefficients();
        int[] m = new int[9];
        for (int r = 0; r < 3; r++) {
            for (int col = 0; col < 3; col++) {
                double value = c[r * 4 + col];
                assertTrue(value == 0 || value == 1 || value == -1, "coefficient " + value);
                assertNotEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(value), "negative zero");
                m[r * 3 + col] = (int) value;
            }
            assertEquals(0.0, c[r * 4 + 3]);
        }
        return m;
    }

    private static int[] multiply(int[] a, int[] b) {
        int[] result = new int[9];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) for (int k = 0; k < 3; k++) result[r * 3 + c] += a[r * 3 + k] * b[k * 3 + c];
        return result;
    }

    private static int[] transpose(int[] m) {
        return new int[] {m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]};
    }

    private static int[] unit(BoxFace face) {
        int[] v = new int[3];
        v[face.axis()] = face.sign();
        return v;
    }

    private static BoxFace faceOf(int[] v) {
        for (BoxFace face : BoxFace.values()) if (Arrays.equals(unit(face), v)) return face;
        throw new AssertionError(Arrays.toString(v));
    }

    private static int[] times(int[] m, int[] v) {
        int[] result = new int[3];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) result[r] += m[r * 3 + c] * v[c];
        return result;
    }

    @Test void theOracleHasTwentyFourRotations() {
        assertEquals(24, ORACLE.size());
    }

    @Test void allIsExactlyTheTwentyFourRotationsOnce() {
        List<Orientation> all = Orientation.all();
        assertEquals(24, all.size());
        assertSame(Orientation.identity(), all.getFirst());
        Set<List<Integer>> seen = new HashSet<>();
        for (Orientation orientation : all) seen.add(boxed(matrix(orientation)));
        Set<List<Integer>> expected = new HashSet<>();
        for (int[] m : ORACLE) expected.add(boxed(m));
        assertEquals(expected, seen);
        assertEquals(24, new HashSet<>(all).size());
        assertThrows(UnsupportedOperationException.class, () -> all.add(Orientation.identity()));
    }

    private static List<Integer> boxed(int[] m) {
        return Arrays.stream(m).boxed().toList();
    }

    @Test void facesMoveAsTheMatrixMovesTheirNormals() {
        for (Orientation orientation : Orientation.all()) {
            int[] m = matrix(orientation);
            for (BoxFace face : BoxFace.values()) {
                assertEquals(faceOf(times(m, unit(face))), orientation.apply(face), orientation + " " + face);
            }
            Point3 vector = new Point3(0.25, -3, 7.5);
            Point3 turned = orientation.apply(vector);
            double[] v = {0.25, -3, 7.5};
            for (int r = 0; r < 3; r++) {
                double expected = 0;
                for (int c = 0; c < 3; c++) expected += m[r * 3 + c] * v[c];
                assertEquals(expected, turned.coordinate(r));
            }
        }
    }

    @Test void compositionIsClosedAndIsTheMatrixProduct() {
        for (Orientation first : Orientation.all()) {
            for (Orientation second : Orientation.all()) {
                Orientation both = first.then(second);
                assertTrue(Orientation.all().contains(both));
                assertArrayEquals(multiply(matrix(second), matrix(first)), matrix(both));
                assertSame(both, first.then(second));
                assertEquals(first.affine().then(second.affine()), both.affine());
                assertEquals(first.aboutBlockCentre().then(second.aboutBlockCentre()), both.aboutBlockCentre());
            }
        }
    }

    @Test void compositionIsAssociativeWithAnIdentity() {
        for (Orientation a : Orientation.all()) {
            assertSame(a, Orientation.identity().then(a));
            assertSame(a, a.then(Orientation.identity()));
            for (Orientation b : Orientation.all()) for (Orientation c : Orientation.all()) {
                assertSame(a.then(b).then(c), a.then(b.then(c)));
            }
        }
    }

    @Test void everyOrientationHasItsTransposeAsInverse() {
        for (Orientation orientation : Orientation.all()) {
            Orientation inverse = orientation.inverse();
            assertSame(Orientation.identity(), orientation.then(inverse));
            assertSame(Orientation.identity(), inverse.then(orientation));
            assertArrayEquals(transpose(matrix(orientation)), matrix(inverse));
            assertEquals(orientation.affine().inverse(), inverse.affine());
            assertEquals(orientation.aboutBlockCentre().inverse(), inverse.aboutBlockCentre());
        }
    }

    @Test void quarterTurnsFollowTheRightHandRule() {
        // About +Y by a quarter turn, counterclockwise from above: +X goes to -Z, -Z to -X.
        double angle = Math.PI / 2;
        for (BoxFace axis : BoxFace.values()) {
            Orientation turn = Orientation.quarterTurn(axis, 1);
            double[] k = new double[3];
            k[axis.axis()] = axis.sign();
            for (BoxFace face : BoxFace.values()) {
                double[] v = new double[3];
                v[face.axis()] = face.sign();
                // Rodrigues' formula for a unit axis k: v cos + (k x v) sin + k (k.v)(1 - cos).
                double dot = k[0] * v[0] + k[1] * v[1] + k[2] * v[2];
                double[] cross = {k[1] * v[2] - k[2] * v[1], k[2] * v[0] - k[0] * v[2], k[0] * v[1] - k[1] * v[0]};
                int[] expected = new int[3];
                for (int i = 0; i < 3; i++) {
                    expected[i] = (int) Math.round(v[i] * Math.cos(angle) + cross[i] * Math.sin(angle) + k[i] * dot * (1 - Math.cos(angle)));
                }
                assertEquals(faceOf(expected), turn.apply(face), axis + " " + face);
            }
        }
        assertEquals(BoxFace.MIN_Z, Orientation.quarterTurn(BoxFace.MAX_Y, 1).apply(BoxFace.MAX_X));
    }

    @Test void quarterTurnsCountModuloFourAndAgreeOnOppositeFaces() {
        for (BoxFace axis : BoxFace.values()) {
            Orientation one = Orientation.quarterTurn(axis, 1);
            assertSame(Orientation.identity(), Orientation.quarterTurn(axis, 0));
            assertSame(Orientation.identity(), one.then(one).then(one).then(one));
            assertNotSame(Orientation.identity(), one.then(one));
            for (int turns = -9; turns <= 9; turns++) {
                Orientation expected = Orientation.identity();
                for (int i = 0; i < Math.floorMod(turns, 4); i++) expected = expected.then(one);
                assertSame(expected, Orientation.quarterTurn(axis, turns));
                BoxFace opposite = axis.sign() < 0 ? BoxFace.upper(axis.axis()) : BoxFace.lower(axis.axis());
                assertSame(expected, Orientation.quarterTurn(opposite, -turns));
            }
            assertSame(axis, one.apply(axis));
        }
    }

    @Test void theThreeAxisTurnsGenerateAllTwentyFour() {
        Set<Orientation> reached = new HashSet<>(List.of(Orientation.identity()));
        List<Orientation> frontier = new ArrayList<>(reached);
        while (!frontier.isEmpty()) {
            List<Orientation> next = new ArrayList<>();
            for (Orientation orientation : frontier) {
                for (BoxFace axis : List.of(BoxFace.MAX_X, BoxFace.MAX_Y, BoxFace.MAX_Z)) {
                    Orientation turned = orientation.then(Orientation.quarterTurn(axis, 1));
                    if (reached.add(turned)) next.add(turned);
                }
            }
            frontier = next;
        }
        assertEquals(Set.copyOf(Orientation.all()), reached);
    }

    @Test void twoPerpendicularFacePairsNameOneOrientation() {
        for (Orientation orientation : Orientation.all()) {
            for (BoxFace a : BoxFace.values()) for (BoxFace b : BoxFace.values()) {
                if (a.axis() == b.axis()) continue;
                assertSame(orientation, Orientation.of(a, orientation.apply(a), b, orientation.apply(b)));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> Orientation.of(BoxFace.MIN_X, BoxFace.MIN_Y, BoxFace.MAX_X, BoxFace.MAX_Z));
        assertThrows(IllegalArgumentException.class, () -> Orientation.of(BoxFace.MIN_X, BoxFace.MIN_Y, BoxFace.MAX_Z, BoxFace.MAX_Y));
        assertThrows(NullPointerException.class, () -> Orientation.of(null, BoxFace.MIN_Y, BoxFace.MAX_Z, BoxFace.MAX_X));
    }

    @Test void blockCentreTurnsMapTheUnitBlockOntoItselfExactly() {
        for (Orientation orientation : Orientation.all()) {
            Affine3 map = orientation.aboutBlockCentre();
            assertSame(map, orientation.about(new Point3(0.5, 0.5, 0.5)));
            assertEquals(new Point3(0.5, 0.5, 0.5), map.toQuery(new Point3(0.5, 0.5, 0.5)));
            int[] m = matrix(orientation);
            for (int corner = 0; corner < 8; corner++) {
                double[] p = {corner & 1, (corner >> 1) & 1, (corner >> 2) & 1};
                Point3 image = map.toQuery(new Point3(p[0], p[1], p[2]));
                for (int r = 0; r < 3; r++) {
                    double expected = 0.5;
                    for (int c = 0; c < 3; c++) expected += m[r * 3 + c] * (p[c] - 0.5);
                    assertEquals(expected, image.coordinate(r));
                }
            }
            Point3 pivot = new Point3(3.25, -1.5, 8);
            Affine3 about = orientation.about(pivot);
            assertEquals(pivot, about.toQuery(pivot));
            assertEquals(Affine3.translation(-3.25, 1.5, -8).then(orientation.affine()).then(Affine3.translation(3.25, -1.5, 8)), about);
        }
    }

    @Test void composingAndInvertingAllocateNothing() {
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        List<Orientation> all = Orientation.all();
        Orientation sink = Orientation.identity();
        for (int warm = 0; warm < 20_000; warm++) sink = sink.then(all.get(warm % 24)).inverse();
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 200_000; i++) {
            sink = sink.then(all.get(i % 24)).inverse();
            sink.aboutBlockCentre();
            sink.apply(BoxFace.MAX_Z);
        }
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertNotNull(sink);
        // One allocation per call would add megabytes; the bound leaves room only for the measurement itself.
        assertTrue(allocated < 64 * 1024, "allocated " + allocated);
    }

    @Test void quarterTurnRejectsNull() {
        assertThrows(NullPointerException.class, () -> Orientation.quarterTurn(null, 1));
        assertThrows(NullPointerException.class, () -> Orientation.identity().apply((BoxFace) null));
        assertThrows(NullPointerException.class, () -> Orientation.identity().then(null));
    }
}
