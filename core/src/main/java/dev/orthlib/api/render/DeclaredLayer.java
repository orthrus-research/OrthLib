package dev.orthlib.api.render;

import java.util.function.Predicate;

/**
 * A declared layer's handle and lease. Handles compare by identity: a key declared again after its layer was
 * retired gets a new, distinct handle, and the old one stays retired.
 *
 * <p>Closing the handle retires the declaration, on the registry's thread (another thread is refused and the layer
 * stays live); closing it again does nothing. A provider never closes a consumer's layer.
 *
 * @param <S> the block-state type the membership predicate takes
 */
public final class DeclaredLayer<S> implements AutoCloseable {

    private final RenderRegistry<S, ?> registry;
    private final LayerDefinition definition;
    private final Predicate<S> membership;
    private volatile boolean live = true;

    DeclaredLayer(RenderRegistry<S, ?> registry, LayerDefinition definition, Predicate<S> membership) {
        this.registry = registry;
        this.definition = definition;
        this.membership = membership;
    }

    public LayerDefinition definition() {
        return definition;
    }

    /**
     * Whether a block state draws anything in this layer. Called on any thread, concurrently, often on chunk-meshing
     * threads; it is pure, fast and does not block, and a provider may cache its answer per state until resources
     * reload. It stays safe to call after the lease closes: closing does not wait for calls in progress elsewhere.
     */
    public Predicate<S> membership() {
        return membership;
    }

    /** Whether the declaration is live; false once its lease has closed. Read on any thread. */
    public boolean isLive() {
        return live;
    }

    @Override
    public void close() {
        registry.retire(this);
    }

    /** Under the registry's lock. */
    void retired() {
        live = false;
    }

    @Override
    public String toString() {
        return "DeclaredLayer[" + definition.key().key() + (live ? "" : ", retired") + "]";
    }
}
