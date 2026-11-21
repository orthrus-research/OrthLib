package dev.orthlib.client.render;

import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.RenderSnapshot;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;

/**
 * What the registered provider, and only it, holds: the operations that state what a thread is meshing, read the
 * declarations and draw contributions. Returned once, by {@link RenderInterface#registerProvider}; a provider stays
 * registered, so the handle never closes.
 */
public final class ProviderHandle {

    private final RenderHost host;

    ProviderHandle(RenderHost host) {
        this.host = host;
    }

    /**
     * Opens a providing scope on this thread, for meshing the game's layers: while it is the thread's innermost scope,
     * no declared layer is current, a game layer is current while Forge's layer is it, and
     * {@link RenderInterface#gameLayerFor} answers {@code null}, since the provider meshes declared layers itself.
     * Any thread; constant time. Close it on the same thread, in reverse order of opening.
     */
    public ProviderScope providing() {
        return ProviderScope.providing();
    }

    /**
     * Opens a meshing scope for {@code layer} on this thread: while it is the thread's innermost scope, {@code layer}
     * alone is current, no game layer is, {@link RenderInterface#currentDeclaredLayer()} answers {@code layer}, and
     * Forge's layer is null (it is restored when the scope closes). A meshing scope is a providing scope for its
     * duration. A retired layer may be meshed while a retirement races the provider; it makes nothing current. Any
     * thread; constant time.
     */
    public ProviderScope meshing(DeclaredLayer<?> layer) {
        return ProviderScope.meshing(layer, host.forgeLayer);
    }

    /** The declarations at the current generation. Any thread; constant time. */
    public RenderSnapshot<IBlockState, EmissiveSource> snapshot() {
        return host.registry.snapshot();
    }

    /**
     * Writes one contribution into {@code buffer}, begun in the contribution's layout and primitive, on the client
     * thread. A retired contribution, or one whose source names a world other than the frame's, is skipped; otherwise
     * the source's {@code shouldDraw} and then {@code write} are called. An exception from the source is caught here,
     * reported once and retires that contribution only; the buffer may then hold part of its vertices, which the
     * provider discards or keeps. Errors are not caught.
     *
     * @return whether the source wrote its vertices
     * @throws IllegalStateException off the client thread, before the source is called
     */
    public boolean writeContribution(Contribution<EmissiveSource> contribution, BufferBuilder buffer, FrameView view) {
        return host.writeContribution(contribution, buffer, view);
    }
}
