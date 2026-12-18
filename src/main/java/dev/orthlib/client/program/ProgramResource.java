package dev.orthlib.client.program;

import org.jspecify.annotations.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Context-thread program generations. Immutable definitions can be prepared and shared elsewhere. */
public final class ProgramResource implements AutoCloseable {
    public enum Stage { ADMISSION, VERTEX, FRAGMENT, LINK, UNIFORMS, CLEANUP }
    public enum GenerationState { CURRENT, RETIRING, DELETED, ABANDONED }
    public sealed interface Replacement permits Applied, Failed { }
    public record Applied(long revision, long generation) implements Replacement { }
    public record Failed(long revision, Stage stage, String message) implements Replacement { }
    public record Snapshot(boolean closed, long requestedRevision, long appliedRevision,
                           long appliedGeneration, boolean available, @Nullable Failed lastFailure) { }

    private final ProgramContext context;
    private @Nullable Generation current;
    private boolean closed;
    private long requestedRevision, appliedRevision, appliedGeneration;
    private @Nullable Failed lastFailure;

    ProgramResource(ProgramContext context) { this.context = context; }

    /**
     * Synchronously stages and publishes on the context thread. A strictly increasing
     * revision identifies each accepted request. Expected native failures return Failed
     * and retain the previous generation. Caller misuse throws before changing the request.
     */
    public Replacement replace(long revision, ProgramDefinition definition) {
        context.begin();
        try {
            if (closed || context.closed()) throw new IllegalStateException("Program resource is closed");
            Objects.requireNonNull(definition).validate(context.limits);
            if (revision <= requestedRevision) throw new IllegalArgumentException("Revision must increase and be positive");
            requestedRevision = revision;
            ProgramContext.NativeObject vertex = null, fragment = null, program = null;
            Stage stage = Stage.ADMISSION;
            try {
                context.reserveStaging();
                stage = Stage.VERTEX;
                vertex = compile(ProgramBackend.Stage.VERTEX, definition.vertexSource());
                stage = Stage.FRAGMENT;
                fragment = compile(ProgramBackend.Stage.FRAGMENT, definition.fragmentSource());
                stage = Stage.LINK;
                program = context.program();
                context.backend.attach(program.id, vertex.id);
                context.backend.attach(program.id, fragment.id);
                context.backend.link(program.id);
                if (!context.backend.linked(program.id)) {
                    throw new IllegalStateException(context.backend.programLog(program.id, context.limits.maxLogCharacters()));
                }
                stage = Stage.UNIFORMS;
                var active = layout(program.id, definition.uniforms());
                stage = Stage.CLEANUP;
                context.backend.detach(program.id, vertex.id);
                context.backend.detach(program.id, fragment.id);
                context.retire(vertex);
                context.retire(fragment);
                context.drain();
                if (vertex.state != ProgramContext.ObjectState.DELETED || fragment.state != ProgramContext.ObjectState.DELETED) {
                    throw new IllegalStateException("Compilation intermediate cleanup remains pending");
                }
                var replacement = new Generation(program, context.generation(), definition.uniforms(), active);
                Generation previous = current;
                current = replacement;
                appliedRevision = revision;
                appliedGeneration = replacement.number;
                lastFailure = null;
                if (previous != null) previous.retireIfUnpinned();
                return new Applied(revision, replacement.number);
            } catch (RuntimeException failure) {
                cleanup(program, vertex, fragment, failure);
                String text = definition.label() + ": " + failure;
                text = text.substring(0, Math.min(text.length(), context.limits.maxLogCharacters()));
                lastFailure = new Failed(revision, stage, text);
                context.diagnostic("replace-" + stage.name().toLowerCase(java.util.Locale.ROOT), text);
                return lastFailure;
            } catch (Error fatal) {
                cleanup(program, vertex, fragment, fatal);
                throw fatal;
            }
        } finally { context.end(); }
    }

    private ProgramContext.NativeObject compile(ProgramBackend.Stage stage, String source) {
        var shader = context.shader(stage);
        try {
            context.backend.source(shader.id, source);
            context.backend.compile(shader.id);
            if (!context.backend.compiled(shader.id)) {
                throw new IllegalStateException(context.backend.shaderLog(shader.id, context.limits.maxLogCharacters()));
            }
            return shader;
        } catch (RuntimeException | Error failure) {
            context.retire(shader);
            throw failure;
        }
    }

    private Map<String, Integer> layout(int program, List<UniformSpec> declarations) {
        var byName = new LinkedHashMap<String, UniformSpec>();
        for (var declaration : declarations) byName.put(declaration.name(), declaration);
        var result = new LinkedHashMap<String, Integer>();
        for (var active : context.backend.activeUniforms(program, context.limits.maxUniforms())) {
            var declaration = byName.get(active.name());
            if (declaration == null || declaration.type() != active.type() || active.size() != 1) {
                throw new IllegalStateException("Undeclared, unsupported or mismatched active uniform: " + active.name());
            }
            int location = context.backend.uniformLocation(program, active.name());
            if (location < 0 || result.putIfAbsent(active.name(), location) != null) {
                throw new IllegalStateException("Invalid active uniform location: " + active.name());
            }
        }
        for (var declaration : declarations) {
            if (!declaration.optional() && !result.containsKey(declaration.name())) {
                throw new IllegalStateException("Required uniform is inactive: " + declaration.name());
            }
        }
        return Map.copyOf(result);
    }

    private void cleanup(ProgramContext.@Nullable NativeObject program, ProgramContext.@Nullable NativeObject vertex,
                         ProgramContext.@Nullable NativeObject fragment, Throwable primary) {
        // Program first: attached shaders can then be physically deleted, not just marked.
        if (program != null) context.retire(program);
        if (vertex != null) context.retire(vertex);
        if (fragment != null) context.retire(fragment);
        try { context.drain(); }
        catch (Error fatal) {
            if (primary instanceof Error original) {
                if (fatal != original) original.addSuppressed(fatal);
                throw original;
            }
            if (fatal != primary) fatal.addSuppressed(primary);
            throw fatal;
        }
    }

    /** An empty result means no applied generation or a closed service; it never compiles lazily. */
    public Optional<Borrow> borrow() {
        context.begin();
        try {
            return closed || current == null || context.closed() ? Optional.empty() : Optional.of(new Borrow(current));
        } finally { context.end(); }
    }

    public Snapshot snapshot() {
        context.requireOwner();
        return new Snapshot(closed, requestedRevision, appliedRevision, appliedGeneration,
            !closed && current != null && !context.closed(), lastFailure);
    }

    @Override public void close() {
        context.requireOwner();
        if (closed) return;
        context.begin();
        try { closeInternal(); } finally { context.end(); }
    }
    void closeInternal() {
        if (closed) return;
        closed = true;
        Generation previous = current;
        current = null;
        if (previous != null) previous.retireIfUnpinned();
        context.remove(this);
    }

    final class Generation {
        final ProgramContext.NativeObject program;
        final long number;
        final Map<String, UniformSpec> declarations;
        final Map<String, Integer> active;
        int pins;
        Generation(ProgramContext.NativeObject program, long number, List<UniformSpec> declarations,
                   Map<String, Integer> active) {
            this.program = program;
            this.number = number;
            var copied = new LinkedHashMap<String, UniformSpec>();
            for (var declaration : declarations) copied.put(declaration.name(), declaration);
            this.declarations = Map.copyOf(copied);
            this.active = active;
        }
        void requireCurrent() {
            if (closed || context.closed() || current != this || program.state != ProgramContext.ObjectState.LIVE) {
                throw new IllegalStateException("Stale program borrower: generation " + number);
            }
        }
        void retireIfUnpinned() {
            if (current != this && pins == 0) context.retire(program);
        }
        GenerationState state() {
            return switch (program.state) {
                case LIVE -> current == this ? GenerationState.CURRENT : GenerationState.RETIRING;
                case RETIRING -> GenerationState.RETIRING;
                case DELETED -> GenerationState.DELETED;
                case ABANDONED -> GenerationState.ABANDONED;
            };
        }
        Map<Integer, UniformValue> values(Map<String, UniformValue> supplied) {
            if (supplied.size() > declarations.size()) throw new IllegalArgumentException("Too many uniform inputs");
            var copy = Map.copyOf(supplied);
            for (var entry : copy.entrySet()) {
                var declaration = declarations.get(entry.getKey());
                if (declaration == null || declaration.type() != entry.getValue().type()) {
                    throw new IllegalArgumentException("Unknown uniform or wrong value type: " + entry.getKey());
                }
            }
            var result = new LinkedHashMap<Integer, UniformValue>();
            for (var entry : active.entrySet()) {
                var value = copy.get(entry.getKey());
                if (value == null) value = declarations.get(entry.getKey()).defaultValue();
                if (value == null) throw new IllegalArgumentException("Missing active uniform input: " + entry.getKey());
                result.put(entry.getValue(), value);
            }
            return Map.copyOf(result);
        }
    }

    /** Unpinned generation identity. Publication or close makes future binds stale immediately. */
    public final class Borrow {
        private final Generation generation;
        private Borrow(Generation generation) { this.generation = generation; }
        public long generation() { return generation.number; }
        public GenerationState state() { context.requireOwner(); return generation.state(); }
        public ProgramContext.Binding bind(Map<String, UniformValue> values) {
            return context.bind(generation, Objects.requireNonNull(values));
        }
    }
}
