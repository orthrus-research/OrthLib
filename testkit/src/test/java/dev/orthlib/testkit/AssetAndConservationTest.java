package dev.orthlib.testkit;

import dev.orthlib.api.quantity.Quantity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class AssetAndConservationTest {
    @TempDir Path folder;
    @Test void conservationUsesExactPerKeyTotalsWithoutLongOverflow() {
        var before = List.of(new Quantity<>("a", Long.MAX_VALUE), new Quantity<>("a", Long.MAX_VALUE));
        var after = List.of(new Quantity<>("a", Long.MAX_VALUE - 1), new Quantity<>("a", Long.MAX_VALUE), new Quantity<>("a", 1), new Quantity<>("b", 0));
        Conservation.requireEqual(before, after);
        assertThrows(AssertionError.class, () -> Conservation.requireEqual(before, List.of(new Quantity<>("a", Long.MAX_VALUE))));
        assertThrows(AssertionError.class, () -> Conservation.requireEqual(List.of(new Quantity<>("a", 1)), List.of(new Quantity<>("b", 1))));
    }
    @Test void visibilityChecksOnlySelectedRegionAndConsumerPolicy() {
        var pixels = new RegionVisibility.Pixels() {
            public int width() { return 4; }
            public int height() { return 2; }
            public int argb(int x, int y) { return x == 0 ? 0xff000000 : 0x00ffffff; }
        };
        var transparent = new RegionVisibility.Region(1, 0, 3, 2);
        assertTrue(RegionVisibility.inspect(pixels, transparent, 1, 0).accepted());
        assertFalse(RegionVisibility.inspect(pixels, transparent, 1, 1).accepted());
        assertEquals(2, RegionVisibility.inspect(pixels, new RegionVisibility.Region(0, 0, 4, 2), 255, 2).visible());
        assertThrows(IllegalArgumentException.class, () -> RegionVisibility.inspect(pixels, new RegionVisibility.Region(Integer.MAX_VALUE, 0, 2, 2), 1, 0));
    }
    @Test void evidenceDigestDetectsChangedBytes() throws Exception {
        Path file = folder.resolve("artifact"); Files.writeString(file, "original"); String original = EvidenceHash.file(file);
        EvidenceHash.requireFile(file, original); Files.writeString(file, "changed");
        assertThrows(java.io.IOException.class, () -> EvidenceHash.requireFile(file, original));
    }
}
