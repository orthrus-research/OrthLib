package dev.orthlib.client.render;

import dev.orthlib.api.render.Contribution;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.RenderSnapshot;
import dev.orthlib.api.render.RuleSnapshot;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;

/**
 * What the registered provider, and only it, holds: the operations that state what a thread is meshing, read the
 * declarations, draw contributions and mark the frames in which it draws them. Returned once, by
 * {@link RenderInterface#registerProvider}; a provider stays registered, so the handle never closes.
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
     * The declared connection rules at the current generation. Any thread; constant time. A provider calls them only
     * if it states {@link dev.orthlib.api.render.RenderCapability#CONNECTED_TEXTURES}; each {@code rule()} is guarded,
     * so a throw answers false. When the generation moves, it remeshes loaded cubes. An entry whose rule is not live
     * is unusable. Added in interface version 1.2.
     */
    public RuleSnapshot<ConnectionRule> connectionRules() {
        return host.connectionRules.snapshot();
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

    /**
     * Marks the current frame as one in which the provider draws the live contributions itself, so OrthLib does not
     * draw them plainly. The provider calls it in each frame in which it draws them, on the client thread, before the
     * frame's world pass ends. OrthLib reads and clears the mark at the end of every world pass (Forge's
     * {@code RenderWorldLastEvent}): each pass decides afresh, a pass the provider has not marked is drawn by OrthLib,
     * and a call after a pass has ended counts for the next. Calling it again in the same pass changes nothing.
     * Constant time.
     *
     * @throws IllegalStateException off the client thread; nothing changes
     */
    public void drawingContributions() {
        host.markDrawnByProvider();
    }
}
