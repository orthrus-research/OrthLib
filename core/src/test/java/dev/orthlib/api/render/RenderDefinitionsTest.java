package dev.orthlib.api.render;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RenderDefinitionsTest {

    private static final RenderKey KEY = new RenderKey("test:glow");
    private static final InterfaceVersion ONE = new InterfaceVersion(1, 0);

    @Test
    void keysAreNamespacedLowercaseAndBounded() {
        for (String valid : List.of("gregtech:bloom", "a:b", "my_mod.x-y:path/to.x-y_z", "0:0")) {
            assertEquals(valid, new RenderKey(valid).key());
        }
        for (String invalid : List.of("", "bloom", ":bloom", "gregtech:", "GregTech:bloom", "gregtech:Bloom",
                "gregtech:a b", "gregtech:a:b", "greg/tech:bloom", "gregtech:blüm", " gregtech:bloom")) {
            assertThrows(IllegalArgumentException.class, () -> new RenderKey(invalid), invalid);
        }
        assertThrows(NullPointerException.class, () -> new RenderKey(null));
    }

    @Test
    void aKeyIsAtMost128Characters() {
        String longest = "a:" + "b".repeat(126);
        assertEquals(128, new RenderKey(longest).key().length());
        assertThrows(IllegalArgumentException.class, () -> new RenderKey(longest + "b"));
    }

    @Test
    void keysOrderByTheirText() {
        var keys = new ArrayList<>(List.of(new RenderKey("b:a"), new RenderKey("a:z"), new RenderKey("a:b")));
        keys.sort(null);
        assertEquals(List.of(new RenderKey("a:b"), new RenderKey("a:z"), new RenderKey("b:a")), keys);
        assertEquals(0, new RenderKey("a:b").compareTo(new RenderKey("a:b")));
    }

    @Test
    void bloomKindParametersAcceptTheirWholeRanges() {
        assertDoesNotThrow(() -> new BloomKindDefinition(KEY, 0, 0, 0, 0, Float.MIN_VALUE));
        assertDoesNotThrow(() -> new BloomKindDefinition(KEY, 1.5f, 0.1f, 0.1f, 0.9f, 1));
        assertDoesNotThrow(() -> new BloomKindDefinition(KEY, 1000, 1000, 1, 1, 4));
        assertDoesNotThrow(() -> new BloomKindDefinition(KEY, 1, 1, 0.5f, 0.5f, 2));
    }

    @Test
    void bloomKindParametersOutsideTheirRangesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, -0.01f, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, -0.01f, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, -0.01f, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0.6f, 0.5f, 1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, 1.01f, 1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, 1, Math.nextUp(4f)));
        assertThrows(NullPointerException.class, () -> new BloomKindDefinition(null, 1, 0, 0, 1, 1));
    }

    @Test
    void bloomKindParametersAreFinite() {
        for (float bad : new float[] {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, bad, 0, 0, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, bad, 0, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, bad, 1, 1));
            assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, bad, 1));
            assertThrows(IllegalArgumentException.class, () -> new BloomKindDefinition(KEY, 1, 0, 0, 1, bad));
        }
    }

    @Test
    void anEmissiveLayerAndOnlyAnEmissiveLayerNamesABloomKind() {
        var emissive = new LayerDefinition(new RenderKey("test:emissive"), LayerRole.EMISSIVE, GameLayer.CUTOUT, KEY);
        assertEquals(KEY, emissive.bloomKind());
        assertNull(new LayerDefinition(new RenderKey("test:plain"), LayerRole.PLAIN, GameLayer.SOLID, null).bloomKind());
        assertThrows(IllegalArgumentException.class,
            () -> new LayerDefinition(new RenderKey("test:emissive"), LayerRole.EMISSIVE, GameLayer.CUTOUT, null));
        assertThrows(IllegalArgumentException.class,
            () -> new LayerDefinition(new RenderKey("test:plain"), LayerRole.PLAIN, GameLayer.SOLID, KEY));
        assertThrows(NullPointerException.class, () -> new LayerDefinition(null, LayerRole.PLAIN, GameLayer.SOLID, null));
        assertThrows(NullPointerException.class, () -> new LayerDefinition(KEY, null, GameLayer.SOLID, null));
        assertThrows(NullPointerException.class, () -> new LayerDefinition(KEY, LayerRole.PLAIN, null, null));
    }

    @Test
    void aShapeHasEveryPart() {
        var shape = new ContributionShape(VertexLayout.POSITION_COLOR, Primitive.QUADS, Blend.ALPHA);
        assertEquals(Blend.ALPHA, shape.blend());
        assertThrows(NullPointerException.class, () -> new ContributionShape(null, Primitive.QUADS, Blend.OPAQUE));
        assertThrows(NullPointerException.class, () -> new ContributionShape(VertexLayout.POSITION_COLOR, null, Blend.OPAQUE));
        assertThrows(NullPointerException.class, () -> new ContributionShape(VertexLayout.POSITION_COLOR, Primitive.QUADS, null));
    }

    @Test
    void aProviderIsNamedWithinBounds() {
        assertEquals("Test renderer", info("Test renderer").name());
        assertEquals(64, info("q".repeat(64)).name().length());
        assertThrows(IllegalArgumentException.class, () -> info("q".repeat(65)));
        assertThrows(IllegalArgumentException.class, () -> info(""));
        assertThrows(IllegalArgumentException.class, () -> info(" \t"));
        assertThrows(NullPointerException.class, () -> info(null));
        assertThrows(NullPointerException.class, () -> new ProviderInfo("p", null, Set.of()));
        assertThrows(NullPointerException.class, () -> new ProviderInfo("p", ONE, null));
    }

    @Test
    void aProvidersCapabilitiesAreAnUnmodifiableCopy() {
        Set<RenderCapability> stated = new HashSet<>(Set.of(RenderCapability.BLOOM, RenderCapability.DECLARED_LAYERS));
        var info = new ProviderInfo("p", ONE, stated);
        stated.add(RenderCapability.EMISSIVE_CONTRIBUTIONS);
        assertEquals(Set.of(RenderCapability.DECLARED_LAYERS, RenderCapability.BLOOM), info.capabilities());
        assertThrows(UnsupportedOperationException.class, () -> info.capabilities().add(RenderCapability.EMISSIVE_CONTRIBUTIONS));
        assertTrue(new ProviderInfo("p", ONE, new HashSet<>()).capabilities().isEmpty());
        var withNull = new HashSet<RenderCapability>();
        withNull.add(null);
        assertThrows(NullPointerException.class, () -> new ProviderInfo("p", ONE, withNull));
    }

    @Test
    void capabilitiesAreNamedConstantsComparedByIdentity() {
        var all = List.of(RenderCapability.DECLARED_LAYERS, RenderCapability.EMISSIVE_CONTRIBUTIONS, RenderCapability.BLOOM);
        assertEquals(List.of("DECLARED_LAYERS", "EMISSIVE_CONTRIBUTIONS", "BLOOM"), all.stream().map(RenderCapability::name).toList());
        assertEquals("BLOOM", RenderCapability.BLOOM.toString());
        assertEquals(3, Set.copyOf(all).size());
        assertNotEquals(RenderCapability.BLOOM, RenderCapability.DECLARED_LAYERS);
    }

    @Test
    void aVersionReadsAsMajorDotMinor() {
        assertEquals("1.0", ONE.toString());
        assertEquals(new InterfaceVersion(1, 0), ONE);
        assertNotEquals(new InterfaceVersion(1, 1), ONE);
    }

    @Test
    void versionComponentsAreNonNegative() {
        assertDoesNotThrow(() -> new InterfaceVersion(0, 0));
        assertThrows(IllegalArgumentException.class, () -> new InterfaceVersion(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new InterfaceVersion(1, -1));
    }

    private static ProviderInfo info(String name) {
        return new ProviderInfo(name, ONE, Set.of());
    }
}
