package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class VisualCatalogTest {

    private static VisualSlot slot(String id, String nativeResource) {
        return new VisualSlot(id, "test.image", nativeResource, 18, 18,
            List.of(new VisualSlot.Region("full", 0, 0, 18, 18))
        );
    }

    private static VisualModule module(String id, VisualSlot... slots) {
        return new VisualModule(id, "Independent test addon", "Native API owned by addon", List.of(slots));
    }

    @Test
    void addonRegistrationIsAtomicLeasedAndCanBeRegisteredAgain() throws Exception {
        var registry = new VisualRegistry();
        var first = module("addon:one", slot("addon:power", "addon:native_power"));
        var lease = registry.register(first,
            Map.of("fixture-theme", Map.of("addon:power", "addon:textures/power.png"))
        );
        long generation = registry.generation();
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(module("addon:two", slot("addon:new", "addon:new"),
                    slot("addon:duplicate", "addon:native_power")
                ),
                Map.of()
            )
        );
        assertEquals(generation, registry.generation());
        assertEquals(Set.of("addon:power"), registry.snapshot().slots().keySet());
        assertThrows(IllegalStateException.class, () -> registry.register(first, Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> registry.snapshot().slots().clear());
        assertThrows(UnsupportedOperationException.class,
            () -> registry.snapshot().defaults().get("fixture-theme").clear()
        );
        lease.close();
        assertTrue(registry.snapshot().slots().isEmpty());
        var replacement = registry.register(first, Map.of());
        lease.close();
        assertEquals(1, registry.snapshot().slots().size());
        replacement.close();
        assertTrue(registry.snapshot().slots().isEmpty());
    }


    @Test
    void partialResourcePackOverrideInheritsOthersAndNullSelectsNative() throws Exception {
        var overlay = VisualJson.bindings(new StringReader("{\"format\":1,\"theme\":\"fixture-theme\",\"images\":{\"addon:a\":\"skin:textures/custom/a.png\",\"addon:b\":null}}"
            ),
            "fixture-theme", Set.of("addon:a", "addon:b", "addon:c")
        );
        var result = overlay.apply(Map.of("addon:a", "old:textures/a.png", "addon:b", "old:textures/b.png", "addon:c",
            "old:textures/c.png"
        ));
        assertEquals(Map.of("addon:a", "skin:textures/custom/a.png", "addon:c", "old:textures/c.png"), result);
        var upper = VisualJson.bindings(new StringReader("{\"format\":1,\"theme\":\"fixture-theme\",\"images\":{\"addon:b\":\"top:textures/b.png\"}}"
            ),
            "fixture-theme", Set.of("addon:a", "addon:b", "addon:c")
        );
        assertEquals(Map.of("addon:a", "skin:textures/custom/a.png", "addon:b", "top:textures/b.png", "addon:c",
                "old:textures/c.png"
            ),
            upper.apply(result)
        );
    }

    @Test
    void duplicateUnknownWrongThemeAndUnsafeBindingsFailBeforeApplication() {
        for (String json : List.of("{\"format\":2,\"theme\":\"fixture-theme\",\"images\":{}}",
            "{\"format\":1,\"theme\":\"other\",\"images\":{}}",
            "{\"format\":1,\"theme\":\"fixture-theme\",\"images\":{\"addon:unknown\":null}}",
            "{\"format\":1,\"theme\":\"fixture-theme\",\"images\":{\"addon:a\":null,\"addon:a\":null}}",
            "{\"format\":1,\"theme\":\"fixture-theme\",\"images\":{\"addon:a\":\"skin:textures/../a.png\"}}"
        )) {
            assertThrows(Exception.class,
                () -> VisualJson.bindings(new StringReader(json), "fixture-theme", Set.of("addon:a"))
            );
        }
    }

    @Test
    void nativeUvChecksRejectUnknownCropsAndInvalidCoordinates() {
        var slot = slot("addon:a", "addon:native");
        assertTrue(slot.acceptsUv(0, 0, 1, 1));
        assertFalse(slot.acceptsUv(0, 0, .5f, 1));
        assertFalse(slot.acceptsUv(Float.NaN, 0, 1, 1));
        assertFalse(slot.acceptsUv(0, 0, Float.POSITIVE_INFINITY, 1));
        assertFalse(slot.acceptsRegion(0, 0, 18, 18, 36, 18));
        assertThrows(IllegalArgumentException.class,
            () -> new VisualSlot("addon:a", "test.image", null, 18, 18,
                List.of(new VisualSlot.Region("outside", 17, 0, 2, 18))
            )
        );
        assertThrows(IllegalArgumentException.class,
            () -> new VisualSlot("addon:a", "test.image", null, 0, 18, List.of())
        );
        assertThrows(IllegalArgumentException.class, () -> VisualSlot.requireImage("skin:icons/a.png"));
    }

    @Test
    void deeplyNestedAndOversizedDocumentsFailAsDataErrorsAndBindingsAreImmutable() throws Exception {
        assertThrows(IOException.class,
            () -> VisualJson.bindings(new StringReader("{\"format\":1,\"theme\":\"fixture-theme\",\"images\":" +
                        "[".repeat(100) + "0" + "]".repeat(100) + "}"
                ),
                "fixture-theme", Set.of()
            )
        );
        assertThrows(IOException.class,
            () -> VisualJson.bindings(new StringReader("{\"format\":1,\"theme\":\"fixture-theme\",\"images\":[" +
                        "0,".repeat(65536) + "0]}"
                ),
                "fixture-theme", Set.of()
            )
        );
        var images = new HashMap<>(Map.of("addon:a", "addon:textures/a.png"));
        var bindings = new VisualJson.Bindings(images, Set.of());
        images.clear();
        assertEquals(1, bindings.images().size());
        assertThrows(UnsupportedOperationException.class, () -> bindings.images().clear());
    }

}
