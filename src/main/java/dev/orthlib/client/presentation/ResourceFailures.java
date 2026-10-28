package dev.orthlib.client.presentation;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** Bounded, client-confined diagnostics. An epoch permits one report per kind/resource/theme/slot. */
public final class ResourceFailures {

    private final Map<Key, Failure> recent = new LinkedHashMap<>();
    private final Consumer<Failure> sink;

    private long total;
    private long sinkFailures;

    public ResourceFailures(Consumer<Failure> sink) {
        this.sink = Objects.requireNonNull(sink);
    }

    public static Kind classify(Exception error) {
        if (error instanceof InvalidResource resource) {
            return resource.kind();
        }
        if (error instanceof FileNotFoundException) {
            return Kind.ABSENT;
        }
        if (error instanceof dev.orthlib.api.presentation.ManifestException ||
            error instanceof com.google.gson.JsonParseException ||
            error instanceof IllegalArgumentException) {
            return Kind.INVALID_FORMAT;
        }
        if (error instanceof java.io.EOFException || error instanceof javax.imageio.IIOException) {
            return Kind.INVALID_FORMAT;
        }
        if (error instanceof IOException) {
            return Kind.IO;
        }
        return Kind.INTERNAL;
    }

    public void report(Kind kind, String resource, String theme, String slot, Exception cause) {
        total++;
        var key = new Key(kind, resource, theme, slot);
        if (recent.containsKey(key) || recent.size() >= 64) {
            return;
        }
        var failure = new Failure(kind, resource, theme, slot, cause);
        recent.put(key, failure);
        try {
            sink.accept(failure);
        } catch (RuntimeException ignored) {
            // A reporting observer must not strand a committed registration or interrupt cleanup.
            sinkFailures++;
        }
    }

    public void nextEpoch() {
        recent.clear();
    }

    public long total() {
        return total;
    }

    /** Lifetime count of rejected diagnostic sink invocations; the original resource cause is retained. */
    public long sinkFailures() {
        return sinkFailures;
    }

    public List<Failure> recent() {
        return List.copyOf(recent.values());
    }

    public List<Map<String, String>> diagnostics() {
        return recent.values()
            .stream()
            .map(f -> Map.of("kind", f.kind().name(), "resource", f.resource(), "theme", f.theme(), "slot", f.slot(),
                "cause", f.cause().toString()
            ))
            .toList();
    }

    public enum Kind {

        ABSENT,
        INVALID_FORMAT,
        DIMENSIONS,
        IO,
        INTERNAL,
        CLEANUP

    }

    public record Failure(Kind kind, String resource, String theme, String slot, Exception cause) { }

    public static final class InvalidResource extends IOException {

        private final Kind kind;

        public InvalidResource(Kind kind, String message) {
            super(message);
            this.kind = kind;
        }

        public Kind kind() {
            return kind;
        }

    }

    private record Key(Kind kind, String resource, String theme, String slot) { }

}
