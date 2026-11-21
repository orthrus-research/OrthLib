package dev.orthlib.client.render;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.world.World;
import org.jspecify.annotations.Nullable;

/**
 * Emissive geometry that is not terrain, such as a machine's beam or a particle, written on request. Every method
 * runs on the client thread: {@link #valid()} at OrthLib's client tick, the others as the provider draws, or as
 * OrthLib draws in a frame the provider does not. A source never begins, finishes or draws a buffer and makes no GL
 * call.
 *
 * <p>An exception from any method is caught at OrthLib's boundary, reported once, and retires that contribution only.
 */
public interface EmissiveSource {

    /** Whether the source still exists. A false answer at a client tick retires its contribution. */
    boolean valid();

    /**
     * The world the source belongs to, or {@code null} for none. A source with a world is drawn only in that world,
     * and its contribution is retired when the world unloads; one with none is drawn in whichever world is drawn.
     */
    @Nullable World world();

    /** Whether to draw in this frame, for instance by distance from the camera. */
    boolean shouldDraw(FrameView view);

    /**
     * Writes the source's vertices into {@code buffer}, which the provider, or OrthLib, has begun in the contribution's
     * layout and primitive, with positions relative to the frame's camera.
     */
    void write(BufferBuilder buffer, FrameView view);
}
