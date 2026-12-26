package dev.orthlib.api.world;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import org.junit.jupiter.api.Test;

class WorldBoundsTest {

    private final WorldBounds bounds = new WorldBounds(new VerticalBounds(-1664, 384), -32, -48, 32, 48);

    @Test
    void verticalRangeHasAnExclusiveMaximumAndLongSpan() {
        VerticalBounds range = bounds.vertical();
        assertEquals(2048L, range.height());
        assertTrue(range.contains(-1664));
        assertTrue(range.contains(383));
        assertFalse(range.contains(-1665));
        assertFalse(range.contains(384));
        assertTrue(range.contains(Math.nextDown(384.0)));
        assertFalse(range.contains(Double.NaN));
        assertFalse(range.contains(Double.NEGATIVE_INFINITY));
        assertFalse(range.contains(Double.POSITIVE_INFINITY));
        assertEquals(4_294_967_295L,
                new VerticalBounds(Integer.MIN_VALUE, Integer.MAX_VALUE).height());
        assertThrows(IllegalArgumentException.class, () -> new VerticalBounds(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new VerticalBounds(1, 0));
    }

    @Test
    void legalPointDoesNotEstablishThatHeadOrSupportFits() {
        assertTrue(bounds.containsPoint(0, 383, 0));
        assertFalse(bounds.containsBox(-0.3, 383, -0.3, 0.3, 384.8, 0.3));
        assertTrue(bounds.containsBox(-0.3, 382.2, -0.3, 0.3, 384, 0.3));
        assertFalse(bounds.containsBox(-0.3, -1664.1, -0.3, 0.3, -1662.2, 0.3));
        assertTrue(bounds.containsBox(-0.3, -1664, -0.3, 0.3, -1662.2, 0.3));
    }

    @Test
    void fullFootprintMustFitAndMayTouchBoundaryFaces() {
        assertTrue(bounds.containsPoint(31.9, 0, 47.9));
        assertFalse(bounds.containsBox(31.6, 0, 47.6, 32.2, 1.8, 48.2));
        assertTrue(bounds.containsBox(-32, -1664, -48, 32, 384, 48));
        assertFalse(bounds.containsPoint(32, 0, 0));
        assertFalse(bounds.containsPoint(0, 0, 48));
        assertFalse(bounds.containsPoint(0, 384, 0));
        assertTrue(bounds.containsPoint(-32, -1664, -48));
        assertTrue(bounds.containsCell(new BlockPosition(31, 383, 47)));
        assertFalse(bounds.containsCell(new BlockPosition(32, 383, 47)));
    }

    @Test
    void fractionalBorderCanAdmitPointButRejectItsBlockCell() {
        WorldBounds fractional = new WorldBounds(new VerticalBounds(-10, 10), -0.5, -0.5, 0.5, 0.5);
        assertTrue(fractional.containsPoint(0, 0, 0));
        assertFalse(fractional.containsCell(new BlockPosition(0, 0, 0)));
    }

    @Test
    void extremeIntegerCellsDoNotWrapTheirUpperFaces() {
        WorldBounds extreme = new WorldBounds(new VerticalBounds(Integer.MIN_VALUE, Integer.MAX_VALUE),
                Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE + 1.0, Integer.MAX_VALUE + 1.0);
        assertTrue(extreme.containsCell(new BlockPosition(Integer.MAX_VALUE, Integer.MAX_VALUE - 1,
                Integer.MAX_VALUE)));
        assertTrue(extreme.containsCell(new BlockPosition(Integer.MIN_VALUE, Integer.MIN_VALUE,
                Integer.MIN_VALUE)));
        assertFalse(extreme.containsCell(new BlockPosition(0, Integer.MAX_VALUE, 0)));
    }

    @Test
    void invalidAndDegenerateQueriesNeverBecomeClearance() {
        double[][] boxes = {
                {0, 0, 0, 0, 1, 1}, {0, 0, 0, 1, 0, 1}, {0, 0, 0, 1, 1, 0},
                {1, 0, 0, 0, 1, 1}, {0, 1, 0, 1, 0, 1}, {0, 0, 1, 1, 1, 0}
        };
        for (double[] box : boxes) {
            assertFalse(bounds.containsBox(box[0], box[1], box[2], box[3], box[4], box[5]));
        }
        for (double invalid : new double[] {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
            assertFalse(bounds.containsPoint(invalid, 0, 0));
            assertFalse(bounds.containsPoint(0, invalid, 0));
            assertFalse(bounds.containsPoint(0, 0, invalid));
            for (int axis = 0; axis < 6; axis++) {
                double[] box = {0, 0, 0, 1, 1, 1};
                box[axis] = invalid;
                assertFalse(bounds.containsBox(box[0], box[1], box[2], box[3], box[4], box[5]));
            }
        }
    }

    @Test
    void constructorsRejectInvalidDomainsWithoutNormalizing() {
        assertThrows(NullPointerException.class, () -> new WorldBounds(null, 0, 0, 1, 1));
        for (double[] horizontal : new double[][] {
                {0, 0, 0, 1}, {0, 0, 1, 0}, {1, 0, 0, 1}, {0, 1, 1, 0},
                {Double.NaN, 0, 1, 1}, {0, Double.NEGATIVE_INFINITY, 1, 1},
                {0, 0, Double.POSITIVE_INFINITY, 1}, {0, 0, 1, Double.NaN}}) {
            assertThrows(IllegalArgumentException.class, () -> new WorldBounds(bounds.vertical(),
                    horizontal[0], horizontal[1], horizontal[2], horizontal[3]));
        }
    }

    @Test
    void positionKeysRetainAllYBitsAndNeverImplyWorldIdentity() {
        var states = new HashMap<BlockPosition, String>();
        states.put(new BlockPosition(7, 0, 11), "ground");
        states.put(new BlockPosition(7, 4096, 11), "high");
        states.put(new BlockPosition(7, -2049, 11), "deep");
        states.put(new BlockPosition(7, 2047, 11), "upper");
        assertEquals(4, states.size());
        assertEquals("high", states.get(new BlockPosition(7, 4096, 11)));
        assertEquals("deep", states.get(new BlockPosition(7, -2049, 11)));
        assertNotEquals(new BlockPosition(0, 0, 0), new BlockPosition(1, 0, 0));
        assertNotEquals(new BlockPosition(0, 0, 0), new BlockPosition(0, 0, 1));
    }
}
