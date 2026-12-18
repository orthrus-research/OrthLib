package dev.orthlib.api.presentation;

import dev.orthlib.api.validation.DecodeBudget;
import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodeLimits;
import dev.orthlib.api.validation.DecodePath;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Versioned data-only manifests. Duplicate JSON keys and incompatible schema versions are rejected. */
public final class VisualJson {

    /** Inclusive source/token bounds in UTF-16 units. Escapes count as their complete source spelling. */
    public static final DecodeLimits LIMITS = new DecodeLimits(64, 65536, 1_048_576, 16384, 128);

    private VisualJson() { }

    private static JsonElement unique(JsonReader reader, DecodeBudget budget, int depth, DecodePath path)
        throws IOException {
        budget.node(depth, path);
        return switch (reader.peek()) {
            case BEGIN_OBJECT -> {
                reader.beginObject();
                JsonObject object = new JsonObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (object.has(key)) {
                        throw new ManifestException(path.field(key).toString(), "Duplicate JSON key");
                    }
                    object.add(key, unique(reader, budget, depth + 1, path.field(key)));
                }
                reader.endObject();
                yield object;
            }
            case BEGIN_ARRAY -> {
                reader.beginArray();
                JsonArray array = new JsonArray();
                while (reader.hasNext()) {
                    array.add(unique(reader, budget, depth + 1, path.index(array.size())));
                }
                reader.endArray();
                yield array;
            }
            case STRING -> new JsonPrimitive(reader.nextString());
            case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(reader.nextString()));
            case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
            case NULL -> {
                reader.nextNull();
                yield JsonNull.INSTANCE;
            }
            default -> throw new IOException("Unexpected JSON token");
        };
    }

    private static ManifestNode document(Reader source) throws IOException {
        DecodeBudget budget = new DecodeBudget(LIMITS);
        JsonReader reader = new JsonReader(new JsonBudgetReader(source, budget));
        // Preserve Signal's setLenient(false) behavior using the explicit modern Gson API.
        reader.setStrictness(Strictness.LEGACY_STRICT);
        try {
            var data = new ManifestNode(unique(reader, budget, 0, DecodePath.ROOT), "$");
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                throw data.invalid("Trailing document content");
            }
            if (data.field("format").integer() != 1) {
                throw data.field("format").invalid("Unsupported visual manifest format");
            }
            return data;
        } catch (ManifestException error) {
            throw error;
        } catch (DecodeException error) {
            throw new ManifestException(reader.getPath(), error.problem().message());
        } catch (IOException | RuntimeException error) {
            // Gson and arbitrary Readers may include raw input in their exception messages.
            throw new ManifestException(reader.getPath(), "Invalid JSON document", error);
        }
    }

    /** Parses image/color catalogs. FACE tokens are rejected without a trusted caller's approval set. */
    public static List<VisualModule> modules(Reader source) throws IOException {
        return modules(source, Set.of());
    }

    /**
     * Parses format-one contracts using logical faces approved by trusted consumer code.
     * The document cannot expand this set. This method neither opens fonts nor closes the supplied reader.
     */
    public static List<VisualModule> modules(Reader source, Set<String> approvedFaces) throws IOException {
        approvedFaces = Set.copyOf(approvedFaces);
        var data = document(source);
        List<VisualModule> result = new ArrayList<>();
        for (var module : data.field("modules").elements()) {
            List<VisualSlot> slots = new ArrayList<>();
            for (var row : module.field("slots").elements()) {
                var size = row.field("size").elements();
                if (size.size() != 2) {
                    throw row.field("size").invalid("Two image dimensions required");
                }
                List<VisualSlot.Region> regions = new ArrayList<>();
                for (var region : row.field("regions").elements()) {
                    var box = region.field("box").elements();
                    if (box.size() != 4) {
                        throw region.field("box").invalid("Four region coordinates required");
                    }
                    try {
                        regions.add(new VisualSlot.Region(region.field("id").string(), box.get(0).integer(),
                            box.get(1).integer(), box.get(2).integer(), box.get(3).integer()
                        ));
                    } catch (IllegalArgumentException error) {
                        throw new ManifestException(region.path(), error.toString(), error);
                    }
                }
                try {
                    slots.add(new VisualSlot(row.field("id").string(), row.field("route").string(),
                        row.has("native") ? row.field("native").string() : null, size.get(0).integer(),
                        size.get(1).integer(), regions
                    ));
                } catch (IllegalArgumentException error) {
                    throw new ManifestException(row.path(), error.toString(), error);
                }
            }
            List<StyleToken> styles = new ArrayList<>();
            if (module.has("styles")) {
                for (var token : module.field("styles").elements()) {
                    try {
                        var kind = StyleToken.Kind.valueOf(token.field("kind").string().toUpperCase(Locale.ROOT));
                        styles.add(new StyleToken(token.field("id").string(), kind,
                            kind == StyleToken.Kind.FACE ? approvedFaces : Set.of()));
                    } catch (IllegalArgumentException error) {
                        throw new ManifestException(token.path(), error.toString(), error);
                    }
                }
            }
            try {
                result.add(new VisualModule(module.field("id").string(), module.field("description").string(),
                    module.field("native_contract").string(), slots, styles
                ));
            } catch (IllegalArgumentException error) {
                throw new ManifestException(module.path(), error.toString(), error);
            }
        }
        return List.copyOf(result);
    }

    public static Bindings bindings(Reader source, String theme, Set<String> knownSlots) throws IOException {
        var data = document(source);
        if (!theme.equals(data.field("theme").string())) {
            throw data.field("theme").invalid("Theme ID differs from manifest path");
        }
        Map<String, String> images = new LinkedHashMap<>();
        Set<String> nativeSlots = new HashSet<>();
        var entries = data.field("images");
        for (var entry : entries.object().entrySet()) {
            var item = entries.field(entry.getKey());
            if (!knownSlots.contains(entry.getKey())) {
                throw item.invalid("Unknown visual slot");
            }
            if (item.value().isJsonNull()) {
                nativeSlots.add(entry.getKey());
            } else {
                try {
                    images.put(entry.getKey(), VisualSlot.requireImage(item.string()));
                } catch (IllegalArgumentException error) {
                    throw new ManifestException(item.path(), error.toString(), error);
                }
            }
        }
        return new Bindings(images, nativeSlots);
    }

    public static StyleBindings styles(Reader source, String theme, Map<String, StyleToken> known) throws IOException {
        var data = document(source);
        if (!theme.equals(data.field("theme").string())) {
            throw data.field("theme").invalid("Theme ID differs from style path");
        }
        Map<String, String> values = new LinkedHashMap<>();
        Set<String> reset = new HashSet<>();
        var entries = data.field("values");
        for (var entry : entries.object().entrySet()) {
            var item = entries.field(entry.getKey());
            var token = known.get(entry.getKey());
            if (token == null) {
                throw item.invalid("Unknown style token");
            }
            if (item.value().isJsonNull()) {
                reset.add(entry.getKey());
            } else {
                try {
                    values.put(entry.getKey(), token.validate(item.string()));
                } catch (IllegalArgumentException error) {
                    throw new ManifestException(item.path(), error.toString(), error);
                }
            }
        }
        return new StyleBindings(values, reset);
    }

    public record Bindings(Map<String, String> images, Set<String> nativeSlots) {

        public Bindings {
            images = Map.copyOf(images);
            nativeSlots = Set.copyOf(nativeSlots);
            images.forEach((id, image) -> {
                VisualSlot.requireId(id);
                VisualSlot.requireImage(image);
            });
            nativeSlots.forEach(VisualSlot::requireId);
            if (!Collections.disjoint(images.keySet(), nativeSlots)) {
                throw new IllegalArgumentException("A slot cannot use both an image and native fallback");
            }
        }

        public Map<String, String> apply(Map<String, String> defaults) {
            var result = new LinkedHashMap<>(defaults);
            nativeSlots.forEach(result::remove);
            result.putAll(images);
            return Map.copyOf(result);
        }

    }

    public record StyleBindings(Map<String, String> values, Set<String> reset) {

        public StyleBindings {
            values = Map.copyOf(values);
            reset = Set.copyOf(reset);
            values.keySet().forEach(VisualSlot::requireId);
            reset.forEach(VisualSlot::requireId);
            if (!Collections.disjoint(values.keySet(), reset)) {
                throw new IllegalArgumentException("Conflicting style binding");
            }
        }

        public Map<String, String> apply(Map<String, String> lower, Map<String, String> shipped) {
            var result = new LinkedHashMap<>(lower);
            reset.forEach(id -> {
                if (shipped.containsKey(id)) {
                    result.put(id, shipped.get(id));
                } else {
                    result.remove(id);
                }
            });
            result.putAll(values);
            return Map.copyOf(result);
        }

    }

}
