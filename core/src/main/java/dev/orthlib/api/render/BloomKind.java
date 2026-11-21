package dev.orthlib.api.render;

/**
 * A bloom kind's handle and lease. Handles compare by identity; a key defined again after its kind was retired gets
 * a new, distinct handle.
 *
 * <p>Closing the handle retires the kind, on the registry's thread (another thread is refused and the kind stays
 * live); closing it again does nothing. A kind still named by a live emissive layer or used by a live contribution
 * cannot be retired: closing it throws {@link IllegalStateException} and changes nothing, so close those first.
 */
public final class BloomKind implements AutoCloseable {

    private final RenderRegistry<?, ?> registry;
    private final BloomKindDefinition definition;
    private volatile boolean live = true;

    BloomKind(RenderRegistry<?, ?> registry, BloomKindDefinition definition) {
        this.registry = registry;
        this.definition = definition;
    }

    public BloomKindDefinition definition() {
        return definition;
    }

    /** Whether the kind is live; false once its lease has closed. Read on any thread. */
    public boolean isLive() {
        return live;
    }

    /** @throws IllegalStateException if a live layer or contribution still uses this kind */
    @Override
    public void close() {
        registry.retire(this);
    }

    /** Under the registry's lock. */
    void retired() {
        live = false;
    }

    RenderRegistry<?, ?> registry() {
        return registry;
    }

    @Override
    public String toString() {
        return "BloomKind[" + definition.key().key() + (live ? "" : ", retired") + "]";
    }
}
