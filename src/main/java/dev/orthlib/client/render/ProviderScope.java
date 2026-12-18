package dev.orthlib.client.render;

import dev.orthlib.api.render.DeclaredLayer;
import java.util.Objects;
import net.minecraft.util.BlockRenderLayer;
import org.jspecify.annotations.Nullable;

/**
 * A provider's statement about what the current thread is doing, opened through its {@link ProviderHandle}:
 * {@linkplain ProviderHandle#providing() providing} (meshing the game's layers, so a declared layer is not current in
 * its fallback) or {@linkplain ProviderHandle#meshing meshing} one declared layer (that layer alone is current, and
 * Forge's layer is null). The thread's innermost open scope decides the answers; other threads never see it.
 *
 * <p>Scopes nest and close in the reverse order they were opened, on the thread that opened them; use them in
 * {@code try}-with-resources statements, which restore the thread's state on normal and exceptional exit alike.
 * Closing a scope that is not the thread's innermost, or closing on another thread, throws
 * {@link IllegalStateException} and changes nothing. Closing a scope again does nothing.
 */
public final class ProviderScope implements AutoCloseable {

    private static final ThreadLocal<@Nullable ProviderScope> INNERMOST = new ThreadLocal<>();

    // Null for a providing scope.
    private final @Nullable DeclaredLayer<?> layer;
    private final @Nullable ProviderScope outer;
    private final Thread thread;
    // A meshing scope's Forge layer: where to restore it, and what it was.
    private final RenderHost.@Nullable ForgeLayer forge;
    private final @Nullable BlockRenderLayer forgeBefore;
    // Confined to the opening thread.
    private boolean closed;

    private ProviderScope(@Nullable DeclaredLayer<?> layer, RenderHost.@Nullable ForgeLayer forge,
            @Nullable BlockRenderLayer forgeBefore) {
        this.layer = layer;
        this.outer = INNERMOST.get();
        this.thread = Thread.currentThread();
        this.forge = forge;
        this.forgeBefore = forgeBefore;
    }

    static ProviderScope providing() {
        var scope = new ProviderScope(null, null, null);
        INNERMOST.set(scope);
        return scope;
    }

    /** Opens a meshing scope and sets Forge's layer to null until it closes. */
    static ProviderScope meshing(DeclaredLayer<?> layer, RenderHost.ForgeLayer forge) {
        Objects.requireNonNull(layer);
        var scope = new ProviderScope(layer, forge, forge.get());
        INNERMOST.set(scope);
        forge.set(null);
        return scope;
    }

    /** This thread's innermost open scope, or {@code null} outside every scope. Constant time; allocates nothing. */
    static @Nullable ProviderScope innermost() {
        return INNERMOST.get();
    }

    /** The declared layer a meshing scope meshes, or {@code null} for a providing scope. */
    @Nullable DeclaredLayer<?> layer() {
        return layer;
    }

    @Override
    public void close() {
        if (Thread.currentThread() != thread) {
            throw new IllegalStateException("A provider scope closes on the thread that opened it");
        }
        if (closed) return;
        if (INNERMOST.get() != this) {
            throw new IllegalStateException("Provider scopes close in the reverse order they were opened");
        }
        closed = true;
        // Setting null rather than removing keeps the thread's slot, so later queries allocate nothing.
        INNERMOST.set(outer);
        if (forge != null) forge.set(forgeBefore);
    }
}
