package dev.orthlib.api.presentation;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Atomic leased registration. Reads use immutable snapshots; no native class loading or drawing. */
public final class VisualRegistry {

    private final Map<String, Entry> entries = new LinkedHashMap<>();

    private volatile Snapshot snapshot = new Snapshot(Map.of(), Map.of(), Map.of(), Map.of());
    private long generation;

    private static Snapshot build(Map<String, Entry> entries) {
        Map<String, VisualModule> modules = new LinkedHashMap<>();
        Map<String, VisualSlot> slots = new LinkedHashMap<>();
        Map<String, VisualSlot> routes = new LinkedHashMap<>();
        Map<String, Map<String, String>> defaults = new LinkedHashMap<>();
        Map<String, StyleToken> styles = new LinkedHashMap<>();
        Map<String, Map<String, String>> styleDefaults = new LinkedHashMap<>();
        for (var entry : entries.values()) {
            var module = entry.module();
            modules.put(module.id(), module);
            Set<String> owned = new HashSet<>();
            for (var slot : module.slots()) {
                if (styles.containsKey(slot.id()) || slots.putIfAbsent(slot.id(), slot) != null) {
                    throw new IllegalArgumentException("Duplicate visual slot: " + slot.id());
                }
                owned.add(slot.id());
                if (slot.nativeResource() != null &&
                    routes.putIfAbsent(slot.route() + "|" + slot.nativeResource(), slot) != null) {
                    throw new IllegalArgumentException("Duplicate native visual route: " + slot.nativeResource());
                }
            }
            for (var token : module.styles()) {
                if (slots.containsKey(token.id()) || styles.putIfAbsent(token.id(), token) != null) {
                    throw new IllegalArgumentException("Duplicate style token: " + token.id());
                }
                owned.add(token.id());
            }
            for (var theme : entry.defaults().entrySet()) {
                for (var image : theme.getValue().entrySet()) {
                    if (!owned.contains(image.getKey())) {
                        throw new IllegalArgumentException("Binding outside module: " + image.getKey());
                    }
                    if (styles.containsKey(image.getKey())) {
                        styles.get(image.getKey()).validate(image.getValue());
                        styleDefaults.computeIfAbsent(theme.getKey(), k -> new LinkedHashMap<>())
                            .put(image.getKey(), image.getValue());
                    } else {
                        VisualSlot.requireImage(image.getValue());
                        defaults.computeIfAbsent(theme.getKey(), k -> new LinkedHashMap<>())
                            .put(image.getKey(), image.getValue());
                    }
                }
            }
        }
        Map<String, Map<String, String>> immutable = new LinkedHashMap<>();
        defaults.forEach((key, value) -> immutable.put(key, Map.copyOf(value)));
        return new Snapshot(Collections.unmodifiableMap(modules), Collections.unmodifiableMap(slots),
            Collections.unmodifiableMap(routes), Map.copyOf(immutable), styles, styleDefaults
        );
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    public synchronized long generation() {
        return generation;
    }

    public synchronized AutoCloseable register(VisualModule module, Map<String, Map<String, String>> defaults) {
        Objects.requireNonNull(module);
        Objects.requireNonNull(defaults);
        if (entries.containsKey(module.id())) {
            throw new IllegalStateException("Visual module already registered: " + module.id());
        }
        var staged = new LinkedHashMap<>(entries);
        Map<String, Map<String, String>> copy = new LinkedHashMap<>();
        defaults.forEach((theme, images) -> {
            if (theme == null || !theme.matches("[a-z0-9_.-]+")) {
                throw new IllegalArgumentException("Invalid theme ID");
            }
            copy.put(theme, Map.copyOf(images));
        });
        Entry entry = new Entry(module, Map.copyOf(copy));
        staged.put(module.id(), entry);
        Snapshot next = build(staged);
        entries.put(module.id(), entry);
        snapshot = next;
        generation++;
        return dev.orthlib.internal.RegistrationHandle.once(this, () -> {
            if (entries.get(module.id()) == entry) {
                entries.remove(module.id());
                snapshot = build(entries);
                generation++;
            }
        });
    }

    public record Snapshot(Map<String, VisualModule> modules,
        Map<String, VisualSlot> slots,
        Map<String, VisualSlot> routes,
        Map<String, Map<String, String>> defaults,
        Map<String, StyleToken> styles,
        Map<String, Map<String, String>> styleDefaults
    ) {

        public Snapshot(Map<String, VisualModule> modules, Map<String, VisualSlot> slots,
            Map<String, VisualSlot> routes, Map<String, Map<String, String>> defaults
        ) {
            this(modules, slots, routes, defaults, Map.of(), Map.of());
        }

        public Snapshot {
            modules = Collections.unmodifiableMap(new LinkedHashMap<>(modules));
            slots = Collections.unmodifiableMap(new LinkedHashMap<>(slots));
            routes = Collections.unmodifiableMap(new LinkedHashMap<>(routes));
            Map<String, Map<String, String>> copy = new LinkedHashMap<>();
            defaults.forEach((theme, images) -> copy.put(theme, Map.copyOf(images)));
            defaults = Map.copyOf(copy);
            styles = Map.copyOf(styles);
            Map<String, Map<String, String>> values = new LinkedHashMap<>();
            styleDefaults.forEach((theme, tokens) -> values.put(theme, Map.copyOf(tokens)));
            styleDefaults = Map.copyOf(values);
        }

        public @Nullable
        VisualSlot nativeSlot(String route, String resource) {
            return routes.get(route + "|" + resource);
        }

        public List<VisualSlot> route(String route) {
            return slots.values().stream().filter(s -> s.route().equals(route)).toList();
        }

    }

    private record Entry(VisualModule module, Map<String, Map<String, String>> defaults) { }

}
