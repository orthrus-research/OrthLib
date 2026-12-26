package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RegistryIsolationTest {

    private static VisualModule module(String namespace) {
        return new VisualModule(namespace + ":appearance", "Independent consumer", "Consumer-owned screen",
            List.of(new VisualSlot(namespace + ":panel", "screen.panel", namespace + ":original", 16, 16, List.of())),
            List.of(new StyleToken(namespace + ":ink", StyleToken.Kind.COLOR)));
    }

    @Test
    void snapshotsStayImmutableAcrossIndependentConsumerChanges() throws Exception {
        var registry = new VisualRegistry();
        var values = new HashMap<>(Map.of("menu:panel", "menu:textures/panel.png", "menu:ink", "#123456"));
        var defaults = new HashMap<String, Map<String, String>>();
        defaults.put("theme", values);
        var menuLease = registry.register(module("menu"), defaults);
        var menuSnapshot = registry.snapshot();
        values.clear();
        defaults.clear();
        var guideLease = registry.register(module("guide"), Map.of());
        assertEquals(Set.of("menu:appearance"), menuSnapshot.modules().keySet());
        assertEquals("menu:textures/panel.png", menuSnapshot.defaults().get("theme").get("menu:panel"));
        assertEquals("#123456", menuSnapshot.styleDefaults().get("theme").get("menu:ink"));
        assertThrows(UnsupportedOperationException.class, () -> menuSnapshot.modules().clear());
        assertThrows(UnsupportedOperationException.class, () -> menuSnapshot.styleDefaults().get("theme").clear());
        menuLease.close();
        assertEquals(Set.of("guide:appearance"), registry.snapshot().modules().keySet());
        assertEquals(Set.of("menu:appearance"), menuSnapshot.modules().keySet());
        guideLease.close();
        assertTrue(registry.snapshot().modules().isEmpty());
    }

    @Test
    void defaultsCannotBindAnotherConsumersSlotsEvenWhenTheyExist() {
        var registry = new VisualRegistry();
        registry.register(module("menu"), Map.of());
        var before = registry.snapshot();
        var generation = registry.generation();
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(module("guide"), Map.of("theme", Map.of("menu:ink", "#000000"))));
        assertSame(before, registry.snapshot());
        assertEquals(generation, registry.generation());
    }

    @Test
    void moduleAndSlotCopyCallerOwnedLists() {
        var regions = new ArrayList<>(List.of(new VisualSlot.Region("whole", 0, 0, 16, 16)));
        var slot = new VisualSlot("guide:panel", "screen.panel", null, 16, 16, regions);
        var slots = new ArrayList<>(List.of(slot));
        var styles = new ArrayList<>(List.of(new StyleToken("guide:ink", StyleToken.Kind.COLOR)));
        var module = new VisualModule("guide:appearance", "Guide", "Consumer-owned screen", slots, styles);
        regions.clear();
        slots.clear();
        styles.clear();
        assertEquals(1, module.slots().size());
        assertEquals(1, module.styles().size());
        assertEquals(1, slot.regions().size());
        assertThrows(UnsupportedOperationException.class, () -> module.slots().clear());
        assertThrows(UnsupportedOperationException.class, () -> slot.regions().clear());
    }
}
