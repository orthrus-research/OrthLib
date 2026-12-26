package dev.orthlib.client.program;

import org.jspecify.annotations.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * One host-owned context lifetime. All mutable operations require its owner thread.
 * The supplied identity must change when the native context is replaced. The host
 * drains retirements before destroying the context, or explicitly reports its loss.
 */
public final class ProgramContext implements AutoCloseable {
    public record Limits(int maxResources, int maxNativeObjects, int maxBindings, int maxUniforms,
                         int maxSourceBytes, int maxDiagnostics, int maxLogCharacters) {
        public static final Limits DEFAULTS = new Limits(64, 128, 128, 64, 1_048_576, 32, 4096);
        public Limits {
            if (maxResources < 1 || maxNativeObjects < 3 || maxBindings < 1 || maxUniforms < 1
                    || maxSourceBytes < 2 || maxDiagnostics < 1 || maxLogCharacters < 1) {
                throw new IllegalArgumentException("Program limits must be positive; three native staging objects are required");
            }
        }
    }
    public sealed interface Opening permits Opened, Unavailable { }
    public record Opened(ProgramContext context) implements Opening { }
    public record Unavailable(String reason) implements Opening { }
    public record Diagnostic(String operation, String message) { }
    public record Snapshot(boolean closed, boolean contextLost, int resources, int nativeObjects,
                           int pendingRetirements, int activeBindings, long createdPrograms,
                           long deletedPrograms, long createdShaders, long deletedShaders,
                           long abandonedObjects, long deletionAttempts, long deletionFailures,
                           List<Diagnostic> diagnostics) { }
    public record DrainResult(int attempted, int deleted, int pending) { }

    enum ObjectKind { PROGRAM, SHADER }
    enum ObjectState { LIVE, RETIRING, DELETED, ABANDONED }
    static final class NativeObject {
        final int id;
        final ObjectKind kind;
        ObjectState state = ObjectState.LIVE;
        NativeObject(int id, ObjectKind kind) { this.id = id; this.kind = kind; }
    }

    final ProgramBackend backend;
    final Limits limits;
    private final Runnable requireOwner;
    private final Supplier<?> currentToken;
    private final Object token;
    private final Map<ProgramResource, Boolean> resources = new IdentityHashMap<>();
    private final Map<NativeObject, Boolean> objects = new IdentityHashMap<>();
    private final ArrayDeque<NativeObject> retirements = new ArrayDeque<>();
    private final ArrayDeque<Binding> bindings = new ArrayDeque<>();
    private final ArrayDeque<Diagnostic> diagnostics = new ArrayDeque<>();
    private boolean closed;
    private boolean lost;
    private boolean busy;
    private long nextGeneration;
    private long createdPrograms, deletedPrograms, createdShaders, deletedShaders;
    private long abandonedObjects, deletionAttempts, deletionFailures;

    public static Opening open(Runnable requireOwner, Supplier<?> currentToken) {
        return open(requireOwner, currentToken, Limits.DEFAULTS);
    }

    /** Returns unavailable without native allocation when there is no usable GL 2.0 context. */
    public static Opening open(Runnable requireOwner, Supplier<?> currentToken, Limits limits) {
        Objects.requireNonNull(requireOwner).run();
        Objects.requireNonNull(currentToken);
        Objects.requireNonNull(limits);
        Object identity = currentToken.get();
        if (identity == null) return new Unavailable("No current host context identity");
        var backend = new LwjglProgramBackend();
        try {
            if (!backend.supported()) return new Unavailable("OpenGL 2.0 program operations are unavailable");
        } catch (IllegalStateException unavailable) {
            return new Unavailable("No current native GL capabilities");
        }
        return new Opened(new ProgramContext(requireOwner, currentToken, identity, backend, limits));
    }

    ProgramContext(Runnable requireOwner, Supplier<?> currentToken, Object token,
                   ProgramBackend backend, Limits limits) {
        this.requireOwner = Objects.requireNonNull(requireOwner);
        this.currentToken = Objects.requireNonNull(currentToken);
        this.token = Objects.requireNonNull(token);
        this.backend = Objects.requireNonNull(backend);
        this.limits = Objects.requireNonNull(limits);
        requireOwner.run();
    }

    public ProgramResource createResource() {
        begin();
        try {
            if (closed) throw new IllegalStateException("Program context is closed");
            if (resources.size() == limits.maxResources()) throw new IllegalStateException("Program resource budget exhausted");
            var resource = new ProgramResource(this);
            resources.put(resource, Boolean.TRUE);
            return resource;
        } finally { end(); }
    }

    /** Passive owner-thread snapshot. It never queries GL, drains cleanup or invokes resource work. */
    public Snapshot snapshot() {
        requireOwner.run();
        return new Snapshot(closed, lost, resources.size(), objects.size(), retirements.size(), bindings.size(),
            createdPrograms, deletedPrograms, createdShaders, deletedShaders, abandonedObjects,
            deletionAttempts, deletionFailures, List.copyOf(diagnostics));
    }

    /** Attempts every queued deletion once; ordinary failures remain queued for a later explicit retry. */
    public DrainResult drainRetirements() {
        begin();
        try { return drain(); } finally { end(); }
    }

    /** Retries restoration after a failed bind/close. No new binding is admitted while it is unresolved. */
    public void recoverBindings() {
        begin();
        try {
            while (!bindings.isEmpty() && bindings.peek().orphaned) closeBinding(bindings.peek());
        } finally { end(); }
    }

    /**
     * Invalidates all acquisitions; active scopes may finish normally. This queues
     * deletion and does not assert the queue has drained. Repeated close is safe.
     */
    @Override public void close() {
        requireOwner.run();
        if (closed) return;
        begin();
        try {
            if (closed) return;
            closed = true;
            for (var resource : List.copyOf(resources.keySet())) resource.closeInternal();
        } finally { end(); }
    }

    /**
     * Reports irrevocable native context loss. No GL is called, even if another
     * context is current. Outstanding scopes become inert; this lifetime cannot reopen.
     */
    public void contextLost() {
        requireOwner.run();
        if (busy) throw new IllegalStateException("Reentrant program context mutation");
        if (lost) return;
        lost = true;
        closed = true;
        for (var binding : bindings) { binding.closed = true; binding.generation.pins--; }
        bindings.clear();
        for (var object : objects.keySet()) object.state = ObjectState.ABANDONED;
        abandonedObjects += objects.size();
        objects.clear();
        retirements.clear();
        for (var resource : List.copyOf(resources.keySet())) resource.closeInternal();
        diagnostic("context-loss", "Owned native handles abandoned without issuing GL calls");
    }

    void requireOwner() { requireOwner.run(); }
    void begin() {
        requireOwner.run();
        if (busy) throw new IllegalStateException("Reentrant program context mutation");
        if (lost || currentToken.get() != token) throw new IllegalStateException("Wrong or lost native context lifetime");
        busy = true;
    }
    void end() { busy = false; }
    boolean closed() { return closed; }
    void remove(ProgramResource resource) { resources.remove(resource); }
    long generation() { return nextGeneration = Math.incrementExact(nextGeneration); }
    void reserveStaging() {
        if (limits.maxNativeObjects() - objects.size() < 3) throw new IllegalStateException("Native program staging budget exhausted");
        if (nextGeneration == Long.MAX_VALUE) throw new IllegalStateException("Generation space exhausted");
    }

    NativeObject shader(ProgramBackend.Stage stage) {
        int id = backend.createShader(stage);
        if (id == 0) throw new IllegalStateException("Native shader allocation returned zero");
        var object = new NativeObject(id, ObjectKind.SHADER);
        objects.put(object, Boolean.TRUE);
        createdShaders++;
        return object;
    }
    NativeObject program() {
        int id = backend.createProgram();
        if (id == 0) throw new IllegalStateException("Native program allocation returned zero");
        var object = new NativeObject(id, ObjectKind.PROGRAM);
        objects.put(object, Boolean.TRUE);
        createdPrograms++;
        return object;
    }
    void retire(NativeObject object) {
        if (object.state != ObjectState.LIVE) return;
        object.state = ObjectState.RETIRING;
        retirements.add(object);
    }
    DrainResult drain() {
        int count = retirements.size(), deleted = 0;
        Error fatal = null;
        for (int i = 0; i < count; i++) {
            var object = retirements.remove();
            deletionAttempts++;
            try {
                if (object.kind == ObjectKind.PROGRAM) backend.deleteProgram(object.id);
                else backend.deleteShader(object.id);
                object.state = ObjectState.DELETED;
                objects.remove(object);
                if (object.kind == ObjectKind.PROGRAM) deletedPrograms++; else deletedShaders++;
                deleted++;
            } catch (RuntimeException failure) {
                deletionFailures++;
                retirements.add(object);
                diagnostic("delete", failure.toString());
            } catch (Error failure) {
                deletionFailures++;
                retirements.add(object);
                if (fatal == null) fatal = failure; else if (fatal != failure) fatal.addSuppressed(failure);
            }
        }
        if (fatal != null) throw fatal;
        return new DrainResult(count, deleted, retirements.size());
    }
    void diagnostic(String operation, String message) {
        if (diagnostics.size() == limits.maxDiagnostics()) diagnostics.remove();
        diagnostics.add(new Diagnostic(operation, message.substring(0, Math.min(message.length(), limits.maxLogCharacters()))));
    }

    Binding bind(ProgramResource.Generation generation, Map<String, UniformValue> supplied) {
        begin();
        try {
            generation.requireCurrent();
            if (!bindings.isEmpty() && bindings.peek().orphaned) throw new IllegalStateException("Recover failed binding restoration first");
            if (bindings.size() == limits.maxBindings()) throw new IllegalStateException("Program binding budget exhausted");
            var values = generation.values(supplied);
            for (var value : values.values()) backend.validateUniform(value);
            int previous = backend.currentProgram();
            Binding parent = bindings.peek();
            if (parent != null && previous != parent.generation.program.id) {
                throw new IllegalStateException("Host changed an active program binding outside its scope");
            }
            var binding = new Binding(generation, previous, parent, values);
            generation.pins++;
            bindings.push(binding);
            try {
                backend.useProgram(generation.program.id);
                upload(values);
                return binding;
            } catch (RuntimeException | Error failure) {
                try { closeBinding(binding); }
                catch (RuntimeException | Error restoration) {
                    if (restoration instanceof Error fatal && !(failure instanceof Error)) {
                        if (fatal != failure) fatal.addSuppressed(failure);
                        throw fatal;
                    }
                    if (restoration != failure) failure.addSuppressed(restoration);
                }
                throw failure;
            }
        } finally { end(); }
    }

    private void upload(Map<Integer, UniformValue> values) {
        for (var entry : values.entrySet()) backend.uniform(entry.getKey(), entry.getValue());
    }
    private void closeBinding(Binding binding) {
        if (binding.closed) return;
        if (bindings.peek() != binding) throw new IllegalStateException("Program bindings must close in LIFO order");
        try {
            if (binding.parent != null) {
                var previous = binding.parent.generation;
                if (previous.pins < 1 || previous.program.state == ObjectState.DELETED
                        || previous.program.state == ObjectState.ABANDONED) {
                    throw new IllegalStateException("Prior program no longer has a live pin");
                }
            }
            backend.useProgram(binding.previous);
            if (binding.parent != null) upload(binding.parent.values);
        } catch (RuntimeException | Error failure) {
            binding.orphaned = true;
            diagnostic("restore", failure.toString());
            throw failure;
        }
        bindings.pop();
        binding.closed = true;
        binding.generation.pins--;
        binding.generation.retireIfUnpinned();
    }

    /** A LIFO pin. Close restores program binding and, for nested scopes, outer uniform values. */
    public final class Binding implements AutoCloseable {
        private final ProgramResource.Generation generation;
        private final int previous;
        private final @Nullable Binding parent;
        private final Map<Integer, UniformValue> values;
        private boolean closed;
        private boolean orphaned;
        private Binding(ProgramResource.Generation generation, int previous, @Nullable Binding parent,
                        Map<Integer, UniformValue> values) {
            this.generation = generation;
            this.previous = previous;
            this.parent = parent;
            this.values = new LinkedHashMap<>(values);
        }
        public long generation() { return generation.number; }
        @Override public void close() {
            requireOwner.run();
            if (closed) return;
            begin();
            try { closeBinding(this); } finally { end(); }
        }
    }
}
