package dev.orthlib.api.render;

/**
 * A declared rule's handle and lease. Handles compare by identity: a key declared again after its rule was retired
 * gets a new, distinct handle, and the old one stays retired. Rules are named apart from layers and bloom kinds.
 *
 * <p>Closing the handle retires the declaration, on the registry's thread. Another thread is refused and the rule
 * stays live. Closing it again does nothing. A provider never closes a consumer's rule.
 *
 * @param <R> the rule's type
 */
public final class DeclaredRule<R> implements AutoCloseable {

    private final RuleRegistry<R> registry;
    private final RenderKey key;
    private final R rule;
    private volatile boolean live = true;

    DeclaredRule(RuleRegistry<R> registry, RenderKey key, R rule) {
        this.registry = registry;
        this.key = key;
        this.rule = rule;
    }

    public RenderKey key() {
        return key;
    }

    /** The declared rule. It stays safe to call after the lease closes: builds in progress may still call it. */
    public R rule() {
        return rule;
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
        return "DeclaredRule[" + key.key() + (live ? "" : ", retired") + "]";
    }
}
