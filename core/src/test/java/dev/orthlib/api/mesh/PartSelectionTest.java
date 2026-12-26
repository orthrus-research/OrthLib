package dev.orthlib.api.mesh;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.RenderKey;
import org.junit.jupiter.api.Test;

class PartSelectionTest {
    @Test void selectionsAreValuesInOrder() {
        PartSelection a = PartSelection.of(3, 1, 3);
        assertEquals(PartSelection.of(3, 1, 3), a);
        assertEquals(PartSelection.of(3, 1, 3).hashCode(), a.hashCode());
        assertNotEquals(PartSelection.of(1, 3, 3), a, "order is kept");
        assertEquals(3, a.size());
        assertEquals(3, a.part(0));
        assertEquals(1, a.part(1));
        assertSame(PartSelection.none(), PartSelection.of());
        assertEquals(0, PartSelection.none().size());
    }

    @Test void theInputIsCopied() {
        int[] parts = {0, 1};
        PartSelection selection = PartSelection.of(parts);
        parts[0] = 9;
        assertEquals(0, selection.part(0));
    }

    @Test void refusals() {
        assertThrows(IllegalArgumentException.class, () -> PartSelection.of(0, -1));
        assertThrows(IllegalArgumentException.class, () -> PartSelection.of(new int[PartSelection.MAX_PARTS + 1]));
        assertThrows(NullPointerException.class, () -> PartSelection.of((int[]) null));
        assertThrows(IndexOutOfBoundsException.class, () -> PartSelection.of(1).part(1));
    }

    @Test void partsAndLayers() {
        assertEquals(new PartLayer.Game(GameLayer.CUTOUT), PartLayer.game(GameLayer.CUTOUT));
        RenderKey key = new RenderKey("test:bloom");
        assertEquals(new PartLayer.Declared(key), PartLayer.declared(key));
        assertThrows(NullPointerException.class, () -> PartLayer.game(null));
        assertThrows(NullPointerException.class, () -> PartLayer.declared(null));
        assertThrows(NullPointerException.class, () -> new MeshPart(null, PartLayer.game(GameLayer.SOLID)));
    }
}
