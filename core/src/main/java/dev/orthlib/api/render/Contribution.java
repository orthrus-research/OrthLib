package dev.orthlib.api.render;

/**
 * An emissive contribution's handle and lease: geometry that is not terrain, written by its source into a buffer
 * begun in the contribution's shape. The provider draws it into the scene and into its bloom kind's glow; in a frame
 * the provider does not draw it in, OrthLib's client draws it plainly, without glow. Handles compare by identity.
 *
 * <p>Closing the handle retires the contribution, on the registry's thread (another thread is refused and the
 * contribution stays live); closing it again does nothing. Retirement also happens when OrthLib's client finds the
 * source invalid or its world unloaded. A provider never closes a consumer's contribution.
 *
 * @param <C> the source type
 */
public final class Contribution<C> implements AutoCloseable {

    private final RenderRegistry<?, C> registry;
    private final ContributionShape shape;
    private final BloomKind kind;
    private final C source;
    private volatile boolean live = true;

    Contribution(RenderRegistry<?, C> registry, ContributionShape shape, BloomKind kind, C source) {
        this.registry = registry;
        this.shape = shape;
        this.kind = kind;
        this.source = source;
    }

    public ContributionShape shape() {
        return shape;
    }

    /** The bloom kind the contribution's glow belongs to; it stays live while the contribution is. */
    public BloomKind kind() {
        return kind;
    }

    public C source() {
        return source;
    }

    /** Whether the contribution is live; false once retired. Read on any thread. */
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
        return "Contribution[" + kind.definition().key().key() + ", " + shape.layout() + " " + shape.primitive() + " "
            + shape.blend() + ", " + source.getClass().getName() + (live ? "" : ", retired") + "]";
    }
}
