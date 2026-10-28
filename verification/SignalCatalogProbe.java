import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.orthlib.api.presentation.StyleToken;
import dev.orthlib.api.presentation.VisualJson;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualRegistry;
import dev.orthlib.api.presentation.VisualSlot;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Independent Java 25 consumer of the built OrthLib core JAR and Gson only.
 * Argument: Signal's src/main/resources directory. Reads five JSON files only.
 * Establishes current data compatibility, not a Signal migration or runtime qualification.
 */
public final class SignalCatalogProbe {
    private static final Set<String> FACES = Set.of("signal:regular", "signal:bold", "native");
    private static final List<String> THEMES = List.of("signal-moonshot", "signal-susy-original");
    private static int checks;

    public static void main(String[] args) {
        var result = new LinkedHashMap<String, Object>();
        result.put("scope", "Signal JSON data compatibility; no migration, artwork, font, GL or runtime checks");
        try {
            check(args.length == 1, "Expected Signal src/main/resources path");
            inspect(Path.of(args[0]).toAbsolutePath().normalize(), result);
            result.put("success", true);
        } catch (Exception error) {
            result.put("success", false);
            result.put("error", error.getClass().getSimpleName() + ": " + error.getMessage());
        }
        result.put("checks", checks);
        System.out.println(new Gson().toJson(result));
        if (!Boolean.TRUE.equals(result.get("success"))) {
            System.exit(1);
        }
    }

    private static void inspect(Path resources, Map<String, Object> result) throws Exception {
        Path root = resources.resolve("assets/susymenus/presentation");
        var hashes = new LinkedHashMap<String, String>();
        String manifest = read(root, "modules.json", hashes);
        JsonArray rawModules = JsonParser.parseString(manifest).getAsJsonObject().getAsJsonArray("modules");
        List<VisualModule> modules = VisualJson.modules(new StringReader(manifest), FACES);
        var knownSlots = new LinkedHashSet<String>();
        var tokens = new LinkedHashMap<String, StyleToken>();
        for (var module : modules) {
            for (var slot : module.slots()) {
                check(knownSlots.add(slot.id()), "Duplicate slot " + slot.id());
            }
            for (var token : module.styles()) {
                check(tokens.putIfAbsent(token.id(), token) == null, "Duplicate style " + token.id());
            }
        }
        check(modules.size() == 23 && knownSlots.size() == 291 && tokens.size() == 14,
            "Signal 0.6.40 catalog counts changed; expected 23 modules, 291 slots, 14 styles");

        var images = new LinkedHashMap<String, Map<String, String>>();
        var styles = new LinkedHashMap<String, Map<String, String>>();
        for (String theme : THEMES) {
            String imageJson = read(root, "themes/" + theme + ".json", hashes);
            JsonObject rawImages = JsonParser.parseString(imageJson).getAsJsonObject().getAsJsonObject("images");
            var bindings = VisualJson.bindings(new StringReader(imageJson), theme, knownSlots);
            equal(strings(rawImages), bindings.images(), theme + " image IDs/values");
            equal(nullKeys(rawImages), bindings.nativeSlots(), theme + " native overrides");
            images.put(theme, bindings.apply(Map.of()));
            equal(strings(rawImages), images.get(theme), theme + " image defaults from empty base");

            String styleJson = read(root, "styles/" + theme + ".json", hashes);
            JsonObject rawStyles = JsonParser.parseString(styleJson).getAsJsonObject().getAsJsonObject("values");
            var bindingsStyle = VisualJson.styles(new StringReader(styleJson), theme, tokens);
            equal(strings(rawStyles), bindingsStyle.values(), theme + " style IDs/values");
            equal(nullKeys(rawStyles), bindingsStyle.reset(), theme + " style resets");
            styles.put(theme, bindingsStyle.apply(Map.of(), Map.of()));
            equal(strings(rawStyles), styles.get(theme), theme + " style defaults from empty base");
            check(images.get(theme).size() == 88 && styles.get(theme).size() == 14,
                theme + " current default counts changed; expected 88 images and 14 styles");
        }

        var registry = new VisualRegistry();
        var leases = new ArrayList<AutoCloseable>();
        for (var module : modules) {
            var owned = new LinkedHashSet<String>();
            module.slots().forEach(slot -> owned.add(slot.id()));
            module.styles().forEach(token -> owned.add(token.id()));
            var defaults = new LinkedHashMap<String, Map<String, String>>();
            for (String theme : THEMES) {
                var selected = new LinkedHashMap<String, String>();
                images.get(theme).forEach((id, value) -> { if (owned.contains(id)) selected.put(id, value); });
                styles.get(theme).forEach((id, value) -> { if (owned.contains(id)) selected.put(id, value); });
                defaults.put(theme, selected);
            }
            leases.add(registry.register(module, defaults));
        }
        var catalog = registry.snapshot();
        equal(images, catalog.defaults(), "Registry image default partition");
        equal(styles, catalog.styleDefaults(), "Registry style default partition");
        checkRawCatalog(rawModules, catalog);
        for (String theme : THEMES) {
            checkDefaultHandling(theme, images.get(theme), styles.get(theme), knownSlots, tokens);
        }
        // Consumer releases its own registrations; no native objects or hooks exist here.
        for (var lease : leases) lease.close();
        check(registry.snapshot().modules().isEmpty(), "Registrations must be releasable");
        check(catalog.modules().size() == 23, "Retained snapshot changed after lease release");

        var summaries = new LinkedHashMap<String, Object>();
        for (String theme : THEMES) {
            summaries.put(theme, Map.of("image_defaults", images.get(theme).size(),
                "slots_without_image_default", knownSlots.size() - images.get(theme).size(),
                "style_defaults", styles.get(theme).size()));
        }
        // Record the fixture relative to its repository, never a machine path.
        Path repository = resources;
        while (repository != null && !Files.exists(repository.resolve(".git"))) repository = repository.getParent();
        result.put("signal_resources", repository == null ? resources.getFileName().toString()
                : repository.relativize(resources).toString().replace('\\', '/'));
        result.put("modules", catalog.modules().size());
        result.put("slots", catalog.slots().size());
        result.put("styles", catalog.styles().size());
        result.put("native_routes", catalog.routes().size());
        result.put("themes", summaries);
        result.put("file_sha256", hashes);
    }

    private static void checkRawCatalog(JsonArray rows, VisualRegistry.Snapshot catalog) {
        var moduleIds = new LinkedHashSet<String>();
        var slotIds = new LinkedHashSet<String>();
        var styleIds = new LinkedHashSet<String>();
        var nativeRoutes = new LinkedHashSet<String>();
        var routes = new LinkedHashMap<String, List<String>>();
        for (JsonElement element : rows) {
            JsonObject raw = element.getAsJsonObject();
            String id = raw.get("id").getAsString();
            check(moduleIds.add(id), "Raw duplicate module " + id);
            VisualModule module = catalog.modules().get(id);
            check(module != null, "Missing module " + id);
            equal(raw.get("description").getAsString(), module.description(), id + " description");
            equal(raw.get("native_contract").getAsString(), module.nativeContract(), id + " contract");
            equal(raw.getAsJsonArray("slots").size(), module.slots().size(), id + " slot count");
            equal(ids(raw.getAsJsonArray("slots")), module.slots().stream().map(VisualSlot::id).toList(), id + " owned slot IDs");
            for (JsonElement entry : raw.getAsJsonArray("slots")) {
                JsonObject row = entry.getAsJsonObject();
                String slotId = row.get("id").getAsString();
                check(slotIds.add(slotId), "Raw duplicate slot " + slotId);
                VisualSlot slot = catalog.slots().get(slotId);
                check(slot != null, "Missing slot " + slotId);
                equal(row.get("route").getAsString(), slot.route(), slotId + " route");
                equal(row.getAsJsonArray("size").get(0).getAsInt(), slot.width(), slotId + " width");
                equal(row.getAsJsonArray("size").get(1).getAsInt(), slot.height(), slotId + " height");
                String nativeResource = row.has("native") ? row.get("native").getAsString() : null;
                equal(nativeResource, slot.nativeResource(), slotId + " native resource");
                routes.computeIfAbsent(slot.route(), key -> new ArrayList<>()).add(slotId);
                if (nativeResource != null) {
                    nativeRoutes.add(slot.route() + "|" + nativeResource);
                    equal(slot, catalog.nativeSlot(slot.route(), nativeResource), slotId + " native lookup");
                }
                JsonArray regions = row.getAsJsonArray("regions");
                equal(regions.size(), slot.regions().size(), slotId + " region count");
                for (int i = 0; i < regions.size(); i++) {
                    JsonObject region = regions.get(i).getAsJsonObject();
                    JsonArray box = region.getAsJsonArray("box");
                    var actual = slot.regions().get(i);
                    equal(region.get("id").getAsString(), actual.name(), slotId + " region name");
                    equal(List.of(box.get(0).getAsInt(), box.get(1).getAsInt(), box.get(2).getAsInt(), box.get(3).getAsInt()),
                        List.of(actual.x(), actual.y(), actual.width(), actual.height()), slotId + " region box");
                }
            }
            JsonArray rawStyles = raw.has("styles") ? raw.getAsJsonArray("styles") : new JsonArray();
            equal(rawStyles.size(), module.styles().size(), id + " style count");
            equal(ids(rawStyles), module.styles().stream().map(StyleToken::id).toList(), id + " owned style IDs");
            for (JsonElement entry : rawStyles) {
                JsonObject row = entry.getAsJsonObject();
                String styleId = row.get("id").getAsString();
                check(styleIds.add(styleId), "Raw duplicate style " + styleId);
                StyleToken token = catalog.styles().get(styleId);
                check(token != null, "Missing style " + styleId);
                equal(row.get("kind").getAsString().toUpperCase(Locale.ROOT), token.kind().name(), styleId + " kind");
                equal(token.kind() == StyleToken.Kind.FACE ? FACES : Set.of(), token.allowedFaces(), styleId + " face policy");
            }
        }
        equal(moduleIds, catalog.modules().keySet(), "Module IDs");
        equal(slotIds, catalog.slots().keySet(), "Slot IDs");
        equal(styleIds, catalog.styles().keySet(), "Style IDs");
        equal(nativeRoutes, catalog.routes().keySet(), "Native route keys");
        routes.forEach((route, ids) -> equal(ids, catalog.route(route).stream().map(VisualSlot::id).toList(), route + " members"));
    }

    private static void checkDefaultHandling(String theme, Map<String, String> images, Map<String, String> styles,
        Set<String> slots, Map<String, StyleToken> tokens) throws Exception {
        String imageId = images.keySet().iterator().next();
        JsonObject overlay = overlay(theme, "images", imageId);
        var expectedImages = new LinkedHashMap<>(images);
        expectedImages.remove(imageId);
        equal(expectedImages, VisualJson.bindings(new StringReader(overlay.toString()), theme, slots).apply(images),
            theme + " null image selects native while omitted defaults survive");
        String faceId = "signal:text/body";
        var lower = new LinkedHashMap<>(styles);
        lower.put(faceId, "native");
        equal(styles, VisualJson.styles(new StringReader(overlay(theme, "values", faceId).toString()), theme, tokens)
            .apply(lower, styles), theme + " null style restores shipped face while omitted defaults survive");
    }

    private static JsonObject overlay(String theme, String field, String id) {
        var result = new JsonObject();
        result.addProperty("format", 1);
        result.addProperty("theme", theme);
        var values = new JsonObject();
        values.add(id, JsonNull.INSTANCE);
        result.add(field, values);
        return result;
    }

    private static Map<String, String> strings(JsonObject raw) {
        var result = new LinkedHashMap<String, String>();
        raw.entrySet().forEach(entry -> { if (!entry.getValue().isJsonNull()) result.put(entry.getKey(), entry.getValue().getAsString()); });
        return result;
    }

    private static List<String> ids(JsonArray rows) {
        var result = new ArrayList<String>();
        rows.forEach(row -> result.add(row.getAsJsonObject().get("id").getAsString()));
        return result;
    }

    private static Set<String> nullKeys(JsonObject raw) {
        var result = new LinkedHashSet<String>();
        raw.entrySet().forEach(entry -> { if (entry.getValue().isJsonNull()) result.add(entry.getKey()); });
        return result;
    }

    private static String read(Path root, String relative, Map<String, String> hashes) throws Exception {
        byte[] bytes = Files.readAllBytes(root.resolve(relative));
        hashes.put(relative, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void equal(Object expected, Object actual, String label) {
        check(Objects.equals(expected, actual), label);
    }

    private static void check(boolean valid, String label) {
        checks++;
        if (!valid) throw new IllegalStateException(label);
    }
}
