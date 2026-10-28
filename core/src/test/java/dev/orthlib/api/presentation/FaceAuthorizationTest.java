package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class FaceAuthorizationTest {

    private static final String MODULE = """
        {"format":1,"modules":[{
          "id":"guide:appearance", "description":"Guide presentation",
          "native_contract":"Consumer-owned guide", "slots":[],
          "styles":[{"id":"guide:heading","kind":"face"},
                    {"id":"guide:ink","kind":"color"}]
        }]}
        """;

    @Test
    void faceTokensRequireExplicitImmutableAuthorizationIncludingNative() {
        assertThrows(IllegalArgumentException.class,
            () -> new StyleToken("guide:heading", StyleToken.Kind.FACE));
        var approved = new HashSet<>(Set.of("guide:bold"));
        var heading = new StyleToken("guide:heading", StyleToken.Kind.FACE, approved);
        approved.add("other:regular");
        assertEquals("guide:bold", heading.validate("guide:bold"));
        for (String value : List.of("other:regular", "native", "signal:bold", "some:textures/font.ttf")) {
            assertThrows(IllegalArgumentException.class, () -> heading.validate(value));
        }
        assertThrows(UnsupportedOperationException.class, () -> heading.allowedFaces().add("native"));
        var fallback = new StyleToken("guide:fallback", StyleToken.Kind.FACE, Set.of("native"));
        assertEquals("native", fallback.validate("native"));
    }

    @Test
    void faceNamesAreLogicalIdsAndColorTokensCannotGrantFaceAuthority() {
        for (String face : List.of("regular", "../font", "file:///font.ttf", "guide:../font")) {
            assertThrows(IllegalArgumentException.class,
                () -> new StyleToken("guide:heading", StyleToken.Kind.FACE, Set.of(face)));
        }
        assertThrows(IllegalArgumentException.class,
            () -> new StyleToken("guide:ink", StyleToken.Kind.COLOR, Set.of("guide:bold")));
        assertEquals("#12AB34", new StyleToken("guide:ink", StyleToken.Kind.COLOR).validate("#12AB34"));
    }

    @Test
    void manifestCannotAuthorizeItsOwnFaces() throws Exception {
        var error = assertThrows(ManifestException.class,
            () -> VisualJson.modules(new StringReader(MODULE)));
        assertTrue(error.getMessage().contains("$.modules[0].styles[0]"));
        // Extra document data cannot replace the bootstrap's allowlist.
        var selfApproved = MODULE.replace("\"kind\":\"face\"",
            "\"kind\":\"face\",\"allowedFaces\":[\"other:regular\"]");
        var module = VisualJson.modules(new StringReader(selfApproved), Set.of("guide:bold")).getFirst();
        assertEquals(Set.of("guide:bold"), module.styles().getFirst().allowedFaces());
        assertThrows(IllegalArgumentException.class,
            () -> module.styles().getFirst().validate("other:regular"));
        assertTrue(module.styles().get(1).allowedFaces().isEmpty());
    }

    @Test
    void unauthorizedDefaultCannotPartiallyRegisterModule() throws Exception {
        var registry = new VisualRegistry();
        var module = VisualJson.modules(new StringReader(MODULE), Set.of("guide:bold")).getFirst();
        var before = registry.snapshot();
        assertThrows(IllegalArgumentException.class,
            () -> registry.register(module,
                Map.of("guide-theme", Map.of("guide:heading", "other:regular", "guide:ink", "#123456"))));
        assertEquals(before, registry.snapshot());
        assertEquals(0, registry.generation());
        try (var _ = registry.register(module,
            Map.of("guide-theme", Map.of("guide:heading", "guide:bold")))) {
            assertEquals("guide:bold", registry.snapshot().styleDefaults().get("guide-theme").get("guide:heading"));
        }
        assertTrue(registry.snapshot().modules().isEmpty());
    }

    @Test
    void resourceStyleBindingsUseTheDeclaredTokenAuthority() {
        var known = Map.of("guide:heading",
            new StyleToken("guide:heading", StyleToken.Kind.FACE, Set.of("guide:bold")));
        var json = """
            {"format":1,"theme":"guide-theme","values":{"guide:heading":"other:regular"}}
            """;
        var error = assertThrows(ManifestException.class,
            () -> VisualJson.styles(new StringReader(json), "guide-theme", known));
        assertTrue(error.getMessage().contains("$.values.guide:heading"));
    }

    @Test
    void imageAndColorCatalogNeedsNoFacePolicy() throws Exception {
        var json = """
            {"format":1,"modules":[{
              "id":"guide:appearance","description":"Guide","native_contract":"Owned guide",
              "slots":[{"id":"guide:panel","route":"guide.panel","size":[16,32],
                        "regions":[{"id":"whole","box":[0,0,16,32]}]}],
              "styles":[{"id":"guide:ink","kind":"color"}]
            }]}
            """;
        var module = VisualJson.modules(new StringReader(json)).getFirst();
        assertEquals(16, module.slots().getFirst().width());
        assertEquals(32, module.slots().getFirst().height());
        assertTrue(module.slots().getFirst().acceptsUv(0, 0, 1, 1));
        assertTrue(module.styles().getFirst().allowedFaces().isEmpty());
        assertThrows(ManifestException.class,
            () -> VisualJson.modules(new StringReader(json.replace("[16,32]", "[16.5,32]"))));
    }
}
