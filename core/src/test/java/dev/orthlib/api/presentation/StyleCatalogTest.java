package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class StyleCatalogTest {

    private static Map<String, StyleToken> known() {
        return Map.of("addon:ink", new StyleToken("addon:ink", StyleToken.Kind.COLOR), "addon:heading",
            new StyleToken("addon:heading", StyleToken.Kind.FACE, Set.of("fixture:bold", "native"))
        );
    }

    private static VisualJson.StyleBindings parse(String values) throws IOException {
        return VisualJson.styles(new StringReader("{\"format\":1,\"theme\":\"fixture-theme\",\"values\":" + values +
                    "}"
            ),
            "fixture-theme", known()
        );
    }

    @Test
    void independentStyleLayersComposeResetToShippedAndNativeFaceIsExplicit() throws Exception {
        var shipped = Map.of("addon:ink", "#123456", "addon:heading", "fixture:bold");
        var lower = parse("{\"addon:ink\":\"#80123456\"}").apply(shipped, shipped);
        var upper = parse("{\"addon:heading\":\"native\"}").apply(lower, shipped);
        assertEquals(Map.of("addon:ink", "#80123456", "addon:heading", "native"), upper);
        var reset = parse("{\"addon:ink\":null}").apply(upper, shipped);
        assertEquals(Map.of("addon:ink", "#123456", "addon:heading", "native"), reset);
        assertEquals(0x80123456, StyleToken.color(upper.get("addon:ink")));
        assertEquals(0xFF123456, StyleToken.color(reset.get("addon:ink")));
    }

    @Test
    void wrongKindsUnsafeFacesUnknownDuplicateAndMalformedValuesAreRejected() {
        for (String values : List.of("{\"addon:ink\":\"red\"}", "{\"addon:ink\":15}", "{\"addon:ink\":\"#12345\"}",
            "{\"addon:ink\":\"#gg1234\"}", "{\"addon:heading\":\"some:textures/font.ttf\"}",
            "{\"addon:heading\":\"#ffffff\"}", "{\"addon:unknown\":null}", "{\"addon:ink\":null,\"addon:ink\":null}"
        )) {
            assertThrows(Exception.class, () -> parse(values), values);
        }
    }

    @Test
    void styleOnlyAndMixedModuleLeasesRemainAtomicAndImmutable() throws Exception {
        var registry = new VisualRegistry();
        var token = known().get("addon:ink");
        var module = new VisualModule("addon:module", "Style test", "Explicit owner API", List.of(), List.of(token));
        var values = new HashMap<>(Map.of("addon:ink", "#123456"));
        var lease = registry.register(module, Map.of("fixture-theme", values));
        values.clear();
        assertEquals("#123456", registry.snapshot().styleDefaults().get("fixture-theme").get(token.id()));
        long before = registry.generation();
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(new VisualModule("addon:other", "Collision", "Owner API", List.of(), List.of(token)
                ),
                Map.of()
            )
        );
        assertEquals(before, registry.generation());
        var image = new VisualSlot(token.id(), "test.image", "addon:native", 16, 16, List.of());
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(new VisualModule("addon:image", "Collision", "Owner API", List.of(image)), Map.of())
        );
        assertEquals(before, registry.generation());
        assertThrows(UnsupportedOperationException.class, () -> registry.snapshot().styles().clear());
        assertThrows(UnsupportedOperationException.class,
            () -> registry.snapshot().styleDefaults().get("fixture-theme").clear()
        );
        lease.close();
        assertTrue(registry.snapshot().styles().isEmpty());
        lease.close();
        assertEquals(before + 1, registry.generation());
    }

    @Test
    void invalidAddonStyleDefaultDoesNotInstallAnything() {
        var registry = new VisualRegistry();
        var module = new VisualModule("addon:module", "Style test", "Owner API", List.of(),
            List.of(known().get("addon:heading"))
        );
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(module, Map.of("fixture-theme", Map.of("addon:heading", "invalid")))
        );
        assertTrue(registry.snapshot().modules().isEmpty());
        assertEquals(0, registry.generation());
    }

}
