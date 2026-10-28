package dev.orthlib.client.presentation;

import dev.orthlib.api.presentation.StyleToken;
import dev.orthlib.api.presentation.VisualJson;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualRegistry;
import dev.orthlib.internal.ReleaseBatch;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.resource.IResourceType;
import net.minecraftforge.client.resource.ISelectiveResourceReloadListener;
import net.minecraftforge.client.resource.VanillaResourceType;

import java.io.InputStreamReader;
import java.io.FileNotFoundException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * An instance-owned, client-thread-confined resolver for layered presentation resources.
 * The consumer wires reload notifications and supplies an exclusively owned image backend.
 * This class installs no listeners, screen hooks, fonts or texture implementation.
 */
public final class VisualResourceService {

    private final VisualRegistry registry = new VisualRegistry();
    private final ResourceLocation resourceRoot;
    private final Set<String> themes;
    private final Runnable requireThread;
    private final Images images;
    private final ResourceFailures failures;
    private final Map<String, Map<String, String>> bindings = new HashMap<>();
    private final Map<String, Map<String, String>> styles = new HashMap<>();
    private final Map<String, Integer> layers = new HashMap<>();
    private final Map<String, Map<String, Integer>> colors = new HashMap<>();

    private @Nullable IResourceManager manager;
    private long epoch;
    private long manifestFailures;

    /**
     * @param resourceRoot root such as {@code example:presentation}; manifests are read from
     *                     {@code <root>/themes/<theme>.json} and {@code <root>/styles/<theme>.json}
     * @param requireThread assertion that throws before any client-confined state is accessed
     * @param images backend owned by this service; invalidation must not release foreign allocations
     */
    public VisualResourceService(ResourceLocation resourceRoot, Set<String> themes, Runnable requireThread,
                                 Images images, ResourceFailures failures) {
        this.resourceRoot = Objects.requireNonNull(resourceRoot);
        this.themes = Set.copyOf(themes);
        this.requireThread = Objects.requireNonNull(requireThread);
        this.images = Objects.requireNonNull(images);
        this.failures = Objects.requireNonNull(failures);
        String root = resourceRoot.toString().split(":", 2)[1];
        if (!root.matches("[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*") ||
            java.util.Arrays.stream(root.split("/")).anyMatch(part -> part.equals(".") || part.equals(".."))) {
            throw new IllegalArgumentException("Invalid presentation resource root: " + resourceRoot);
        }
        for (String theme : this.themes) {
            if (!theme.matches("[a-z0-9_.-]+") || theme.equals(".") || theme.equals("..")) {
                throw new IllegalArgumentException("Invalid theme ID: " + theme);
            }
        }
    }

    /** An immutable snapshot. Mutable registry ownership never escapes this service. */
    public VisualRegistry.Snapshot catalog() {
        requireThread.run();
        return registry.snapshot();
    }

    public long epoch() {
        requireThread.run();
        return epoch;
    }

    /** Retain the returned lease for the provider lifetime; close it on the same client thread. */
    // The returned lease closes the registry's AutoCloseable lease, whose close() may throw anything.
    @SuppressWarnings("try")
    public AutoCloseable register(VisualModule module, Map<String, Map<String, String>> defaults) {
        requireThread.run();
        images.prepareInvalidation();
        AutoCloseable lease = registry.register(module, defaults);
        invalidatePrepared();
        return new AutoCloseable() {
            private boolean closed;

            @Override
            public void close() throws Exception {
                requireThread.run();
                if (closed) {
                    return;
                }
                images.prepareInvalidation();
                long previous = registry.generation();
                lease.close();
                closed = true;
                if (previous != registry.generation()) {
                    invalidatePrepared();
                }
            }
        };
    }

    /**
     * Clears resolved data and asks the backend to release its owned image state.
     * A rejected preflight leaves registry, caches and epoch untouched and can be retried.
     */
    public void invalidate() {
        requireThread.run();
        images.prepareInvalidation();
        invalidatePrepared();
    }

    private void invalidatePrepared() {
        bindings.clear();
        styles.clear();
        layers.clear();
        colors.clear();
        epoch++;
        failures.nextEpoch();
        try {
            images.invalidate();
        } catch (RuntimeException error) {
            failures.report(ResourceFailures.Kind.CLEANUP, "owned-images", "", "", error);
        }
    }

    /** Invoke for every relevant resource reload, even when the manager object is unchanged. */
    public void reloading(IResourceManager resources) {
        requireThread.run();
        Objects.requireNonNull(resources);
        images.prepareInvalidation();
        invalidatePrepared();
        manager = resources;
    }

    /**
     * Creates an opt-in listener. The consumer registers it once for the resource-manager lifetime;
     * registration may invoke it immediately. The resource manager has no listener-removal contract.
     * Texture or manifest reloads both invalidate bindings, styles and owned images as one epoch.
     */
    public ISelectiveResourceReloadListener reloadListener() {
        requireThread.run();
        return (resources, predicate) -> {
            requireThread.run();
            if (predicate.test(VanillaResourceType.TEXTURES) || predicate.test(ResourceType.MANIFESTS)) {
                reloading(resources);
            }
        };
    }

    /** A targeted reload of presentation JSON, including styles and image bindings. */
    public enum ResourceType implements IResourceType {
        MANIFESTS
    }

    /** Returns a binding; validate/decode it through the backend before replacing native drawing. */
    public @Nullable ResourceLocation image(String id, String theme, IResourceManager resources) {
        requireThread.run();
        Objects.requireNonNull(resources);
        if (!themes.contains(theme) || !registry.snapshot().slots().containsKey(id)) {
            return null;
        }
        if (manager != resources) {
            reloading(resources);
        }
        String path = bindings.computeIfAbsent(theme, key -> load(resources, key, false)).get(id);
        return path == null ? null : new ResourceLocation(path);
    }

    public @Nullable String style(String id, String theme) {
        requireThread.run();
        if (!themes.contains(theme) || !registry.snapshot().styles().containsKey(id)) {
            return null;
        }
        IResourceManager resources = manager;
        if (resources == null) {
            return shippedStyle(id, theme);
        }
        return styles.computeIfAbsent(theme, key -> load(resources, key, true)).get(id);
    }

    public @Nullable String shippedStyle(String id, String theme) {
        requireThread.run();
        if (!themes.contains(theme)) {
            return null;
        }
        return registry.snapshot().styleDefaults().getOrDefault(theme, Map.of()).get(id);
    }

    public int color(String id, String theme, int fallback) {
        requireThread.run();
        var token = registry.snapshot().styles().get(id);
        if (token == null || token.kind() != StyleToken.Kind.COLOR || !themes.contains(theme)) {
            return fallback;
        }
        if (manager == null) {
            String value = shippedStyle(id, theme);
            return value == null ? fallback : StyleToken.color(value);
        }
        var selected = colors.computeIfAbsent(theme, key -> new HashMap<>());
        Integer cached = selected.get(id);
        if (cached != null) {
            return cached;
        }
        String value = style(id, theme);
        if (value == null) {
            return fallback;
        }
        int parsed = StyleToken.color(value);
        selected.put(id, parsed);
        return parsed;
    }

    public boolean valid(ResourceLocation image, int width, int height, String theme, String slot) {
        requireThread.run();
        return images.valid(image, width, height, theme, slot);
    }

    private Map<String, String> load(IResourceManager resources, String theme, boolean style) {
        var catalog = registry.snapshot();
        Map<String, String> defaults = (style ? catalog.styleDefaults() : catalog.defaults())
            .getOrDefault(theme, Map.of());
        var location = new ResourceLocation(resourceRoot + "/" + (style ? "styles/" : "themes/") + theme + ".json");
        try {
            java.util.List<net.minecraft.client.resources.IResource> loaded;
            try {
                loaded = resources.getAllResources(location);
            } catch (FileNotFoundException absentOverlay) {
                // Native managers throw for no layers. Registered defaults need no placeholder manifest.
                layers.put((style ? "styles/" : "") + theme, 0);
                return defaults;
            }
            layers.put((style ? "styles/" : "") + theme, loaded.size());
            try (AutoCloseable _ = () -> {
                var release = new ReleaseBatch();
                for (var resource : loaded) {
                    release.attempt(resource::close);
                }
                release.rethrow();
            }) {
                Map<String, String> selected = defaults;
                for (var resource : loaded) {
                    try (var input = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
                        selected = style
                            ? VisualJson.styles(input, theme, catalog.styles()).apply(selected, defaults)
                            : VisualJson.bindings(input, theme, catalog.slots().keySet()).apply(selected);
                    }
                }
                return selected;
            }
        } catch (Exception error) {
            manifestFailures++;
            failures.report(ResourceFailures.classify(error), location.toString(), theme, "", error);
            return style ? defaults : Map.of();
        }
    }

    public Map<String, Object> diagnostics() {
        requireThread.run();
        var catalog = registry.snapshot();
        return Map.of("modules", catalog.modules().keySet(), "slots", catalog.slots().size(), "style_tokens",
            catalog.styles().size(), "generation", registry.generation(), "resource_epoch", epoch, "cached_themes",
            bindings.keySet().stream().sorted().toList(), "binding_layers", Map.copyOf(layers), "manifest_failures",
            manifestFailures, "resource_failures", failures.diagnostics(), "diagnostic_sink_failures", failures.sinkFailures());
    }

    public interface Images {
        boolean valid(ResourceLocation location, int width, int height, String theme, String slot);

        /** Must leave ownership untouched on failure and permit the following invalidation on success. */
        void prepareInvalidation();

        /** Attempt all owned releases and detach stale entries, including when a release fails. */
        void invalidate();
    }
}
