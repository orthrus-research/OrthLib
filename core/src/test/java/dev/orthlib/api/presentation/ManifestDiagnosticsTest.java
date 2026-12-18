package dev.orthlib.api.presentation;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ManifestDiagnosticsTest {

    @Test
    void missingFieldsReportDocumentPaths() {
        assertTrue(assertThrows(ManifestException.class,
                () -> VisualJson.bindings(new StringReader("{\"format\":1}"), "theme", Set.of())
            )
                .getMessage()
                .contains("$.theme")
        );
        assertTrue(assertThrows(ManifestException.class,
                () -> VisualJson.modules(new StringReader("{\"format\":1,\"modules\":[{}]}"))
            )
                .getMessage()
                .contains("$.modules[0].slots")
        );
    }

    @Test
    void invalidTypesAndColorReportTheirPaths() {
        assertTrue(assertThrows(ManifestException.class,
                () -> VisualJson.styles(new StringReader("{\"format\":1,\"theme\":\"test\",\"values\":{\"test:color\":\"bad\"}}"
                    ),
                    "test", Map.of("test:color", new StyleToken("test:color", StyleToken.Kind.COLOR))
                )
            )
                .getMessage()
                .contains("$.values.test:color")
        );
        assertTrue(assertThrows(ManifestException.class,
                () -> VisualJson.bindings(new StringReader("{\"format\":1.5}"), "test", Set.of())
            )
                .getMessage()
                .contains("$.format")
        );
    }

}
