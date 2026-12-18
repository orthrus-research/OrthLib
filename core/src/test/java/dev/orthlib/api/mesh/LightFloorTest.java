package dev.orthlib.api.mesh;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LightFloorTest {
    @Test void levelsAreTheGamesZeroToFifteenOnEachChannel() {
        for (int block = 0; block <= 15; block++) {
            for (int sky = 0; sky <= 15; sky++) {
                LightFloor floor = LightFloor.of(block, sky);
                assertEquals(block, floor.block());
                assertEquals(sky, floor.sky());
                assertEquals(new LightFloor(block, sky), floor);
                assertEquals(block == 0 && sky == 0, floor.isNone());
            }
        }
        for (int invalid : new int[] {-1, 16, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> LightFloor.of(invalid, 0));
            assertThrows(IllegalArgumentException.class, () -> LightFloor.of(0, invalid));
        }
    }

    @Test void noneIsZeroAndFullIsFifteenOnBothChannels() {
        assertEquals(new LightFloor(0, 0), LightFloor.none());
        assertEquals(new LightFloor(15, 15), LightFloor.full());
        assertSame(LightFloor.none(), LightFloor.of(0, 0));
        assertSame(LightFloor.full(), LightFloor.of(15, 15));
        assertTrue(LightFloor.none().isNone());
        assertFalse(LightFloor.full().isNone());
    }

    @Test void theFourComponentMaterialHasNoFloor() {
        MeshMaterial plain = new MeshMaterial("orthlib:test/body", 0xff808080, -1, true);
        assertSame(LightFloor.none(), plain.lightFloor());
        assertEquals(new MeshMaterial("orthlib:test/body", 0xff808080, -1, true, LightFloor.none()), plain);
        MeshMaterial floored = new MeshMaterial("orthlib:test/body", 0xff808080, -1, true, LightFloor.full());
        assertNotEquals(plain, floored);
        assertThrows(NullPointerException.class, () -> new MeshMaterial("orthlib:test/body", 0, -1, true, null));
    }
}
