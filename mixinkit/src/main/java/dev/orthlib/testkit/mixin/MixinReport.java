package dev.orthlib.testkit.mixin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What one offline application did: per target class, the handlers Mixins merged into it and every call a
 * target method makes to one of them, in order, with the source line of the call.
 *
 * @param targets transformed targets by class name
 * @param failures targets whose transformation threw, with the cause chain
 * @param missing targets with no class on the class path
 * @param notes what Mixin warned about; a non-required configuration reports a dropped Mixin only here
 */
public record MixinReport(Map<String, Target> targets, List<Failure> failures, List<String> missing, List<String> notes) {

    /**
     * A call from {@code method} to a merged handler.
     *
     * @param method name and descriptor of the calling target method, or {@code handler@mixin} when the
     *     caller is itself merged
     * @param line source line of the call in the target's own code, or -1 when unknown or inside a merged body
     */
    public record Hook(String method, String handler, String mixin, int line) {
        /** The hook without the calling method's name, which differs between development and production names. */
        public String position() { return handler + "@" + mixin + "#L" + line; }
    }

    /**
     * @param merged {@code handler@mixin} of every method a Mixin merged into the class
     * @param injectors the merged methods that are injector handlers
     */
    public record Target(String name, Set<String> merged, Set<String> injectors, List<Hook> hooks) {}

    public record Failure(String target, String mixins, String message) {}

    /** How {@link #differences} lines hooks up. */
    public enum Scope {
        /** Per calling method: for two applications over the same names. */
        METHOD,
        /**
         * Per target class in order, injector handlers only: for a development-named application against a
         * production-named one, where calling methods and merged members go by different names.
         */
        TARGET
    }

    public MixinReport {
        targets = Collections.unmodifiableMap(new TreeMap<>(targets));
        failures = List.copyOf(failures);
        missing = List.copyOf(missing);
        notes = List.copyOf(notes);
    }

    /** True when every target was found and transformed. Notes do not count; read them. */
    public boolean applied() { return failures.isEmpty() && missing.isEmpty(); }

    /**
     * Injector handlers that were merged into a target but that nothing there calls, as
     * {@code target: handler@mixin}. Such an injector found no place to inject; Mixin only objects when the
     * injector or its configuration requires a match.
     */
    public List<String> idle() {
        List<String> idle = new ArrayList<>();
        for (Target target : targets.values()) {
            Set<String> called = new TreeSet<>();
            for (Hook hook : target.hooks()) called.add(hook.handler() + "@" + hook.mixin());
            for (String injector : target.injectors()) {
                if (!called.contains(injector)) idle.add(target.name() + ": " + injector);
            }
        }
        return idle;
    }

    public int hookCount() {
        int count = 0;
        for (Target target : targets.values()) count += target.hooks().size();
        return count;
    }

    private static final String SEPARATOR = "\t";

    static MixinReport parse(List<String> lines) {
        Map<String, Set<String>> merged = new LinkedHashMap<>();
        Map<String, Set<String>> injectors = new LinkedHashMap<>();
        Map<String, List<Hook>> hooks = new LinkedHashMap<>();
        List<Failure> failures = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        String current = null;
        for (String line : lines) {
            String[] fields = line.split(SEPARATOR, -1);
            switch (fields[0]) {
                case "TARGET" -> {
                    current = fields[1];
                    merged.put(current, new TreeSet<>());
                    injectors.put(current, new TreeSet<>());
                    hooks.put(current, new ArrayList<>());
                }
                case "MERGED" -> {
                    merged.get(current).add(fields[1] + "@" + fields[2]);
                    if (fields[3].equals("injector")) injectors.get(current).add(fields[1] + "@" + fields[2]);
                }
                case "HOOK" -> hooks.get(current).add(new Hook(fields[1], fields[2], fields[3], Integer.parseInt(fields[4])));
                case "FAIL" -> failures.add(new Failure(fields[1], fields[2], fields[3]));
                case "MISSING" -> missing.add(fields[1]);
                case "NOTE" -> notes.add(fields[1]);
                default -> throw new IllegalArgumentException("Not a Mixin report line: " + line);
            }
        }
        Map<String, Target> targets = new TreeMap<>();
        for (Map.Entry<String, Set<String>> entry : merged.entrySet()) {
            targets.put(entry.getKey(), new Target(entry.getKey(), Collections.unmodifiableSet(entry.getValue()),
                Collections.unmodifiableSet(injectors.get(entry.getKey())), List.copyOf(hooks.get(entry.getKey()))));
        }
        return new MixinReport(targets, failures, missing, notes);
    }

    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (Target target : targets.values()) {
            lines.add("TARGET" + SEPARATOR + target.name());
            for (String handler : target.merged()) {
                int at = handler.lastIndexOf('@');
                lines.add(String.join(SEPARATOR, "MERGED", handler.substring(0, at), handler.substring(at + 1),
                    target.injectors().contains(handler) ? "injector" : "member"));
            }
            for (Hook hook : target.hooks()) {
                lines.add(String.join(SEPARATOR, "HOOK", hook.method(), hook.handler(), hook.mixin(), Integer.toString(hook.line())));
            }
        }
        for (Failure failure : failures) lines.add(String.join(SEPARATOR, "FAIL", failure.target(), failure.mixins(), failure.message()));
        for (String target : missing) lines.add(String.join(SEPARATOR, "MISSING", target, ""));
        for (String note : notes) lines.add("NOTE" + SEPARATOR + note);
        return lines;
    }

    public void write(Path file) throws IOException {
        Files.write(file, lines(), StandardCharsets.UTF_8);
    }

    public static MixinReport read(Path file) throws IOException {
        return parse(Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    /**
     * How {@code after} differs from this report. A hook counts as the same when the same handler of the same
     * Mixin is called from the same place on the same source line. Handlers of Mixins that {@code after} no
     * longer has, and handlers {@code removed} accepts ({@code handler@mixin}), are left out of this report's
     * side; MixinExtras' own bridge methods are left out of both.
     *
     * @return one line per difference; empty when the two applications hook the same places
     */
    public List<String> differences(MixinReport after, Scope scope, Predicate<String> removed) {
        Set<String> alive = new TreeSet<>();
        for (Target target : after.targets.values()) {
            for (String handler : target.merged()) alive.add(handler.substring(handler.lastIndexOf('@') + 1));
        }
        Predicate<String> kept = handler ->
            alive.contains(handler.substring(handler.lastIndexOf('@') + 1)) && !removed.test(handler) && !bridge(handler);
        List<String> differences = new ArrayList<>();
        for (Failure failure : after.failures) differences.add("failed: " + failure.target() + " <- " + failure.mixins() + ": " + failure.message());
        for (String target : after.missing) differences.add("missing: " + target);
        for (Target target : after.targets.values()) {
            Target before = targets.get(target.name());
            if (before == null) {
                differences.add("new target: " + target.name());
                continue;
            }
            // Across namings only injector handlers compare: Mixin names those itself, while an overwrite or
            // an added member carries the name of the method it replaces or implements.
            boolean named = scope == Scope.TARGET;
            Set<String> gone = new TreeSet<>();
            for (String handler : named ? before.injectors() : before.merged()) if (kept.test(handler)) gone.add(handler);
            Set<String> added = new TreeSet<>();
            for (String handler : named ? target.injectors() : target.merged()) if (!bridge(handler)) added.add(handler);
            Set<String> both = new TreeSet<>(gone);
            both.retainAll(added);
            gone.removeAll(both);
            added.removeAll(both);
            if (!gone.isEmpty() || !added.isEmpty()) differences.add("merged: " + target.name() + " lost " + gone + " gained " + added);
            Map<String, List<String>> was = group(before, scope, kept);
            Map<String, List<String>> now = group(target, scope, handler -> !bridge(handler));
            Set<String> places = new TreeSet<>(was.keySet());
            places.addAll(now.keySet());
            for (String place : places) {
                List<String> old = was.getOrDefault(place, List.of());
                List<String> current = now.getOrDefault(place, List.of());
                if (old.equals(current)) continue;
                List<String> lost = new ArrayList<>(old);
                List<String> gained = new ArrayList<>(current);
                for (String hook : current) lost.remove(hook);
                for (String hook : old) gained.remove(hook);
                differences.add(lost.isEmpty() && gained.isEmpty()
                    ? "hooks: " + place + " reordered, was " + old + " now " + current
                    : "hooks: " + place + " lost " + lost + " gained " + gained);
            }
        }
        for (Target before : targets.values()) {
            if (after.targets.containsKey(before.name())) continue;
            boolean left = false;
            for (String handler : before.merged()) left |= kept.test(handler);
            if (left) differences.add("lost target: " + before.name());
        }
        return differences;
    }

    private static boolean bridge(String handler) { return handler.contains("mixinextras$"); }

    private static Map<String, List<String>> group(Target target, Scope scope, Predicate<String> kept) {
        Map<String, List<String>> groups = new TreeMap<>();
        for (Hook hook : target.hooks()) {
            String handler = hook.handler() + "@" + hook.mixin();
            if (!kept.test(handler) || bridge(hook.method())) continue;
            // A merged caller is named handler@mixin; skip it when its own Mixin is gone or it was removed.
            if (hook.method().contains("@") && !kept.test(hook.method())) continue;
            if (scope == Scope.TARGET && !target.injectors().contains(handler)) continue;
            String place = scope == Scope.METHOD ? target.name() + " " + hook.method() : target.name();
            groups.computeIfAbsent(place, key -> new ArrayList<>()).add(hook.position());
        }
        return groups;
    }
}
