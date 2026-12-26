package dev.orthlib.client.challenge;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

/** Runs a mod's drawing so that it finds the state it was promised, and so that it leaves nothing behind. */
final class ModDrawing {

    /** What this needs from the game's graphics. */
    interface Graphics {

        /** The buffer that all of the game's drawings share. */
        BufferBuilder buffer();

        /** Puts the state in order that {@link ChallengeLook.Drawing} promises. */
        void resetState();

        /** @return the depth to go back to */
        int pushMatrix();

        void popMatrix(int depth);
    }

    private ModDrawing() {
    }

    /**
     * A buffer that someone else left begun before this is closed too, and held against this drawing: the two cannot be
     * told apart afterwards, and the game itself would fail at its next drawing.
     *
     * @throws IllegalStateException if the shared buffer is begun when the drawing returns; it is closed by then
     */
    static void run(Graphics graphics, Runnable drawing) {
        graphics.resetState();
        int depth = graphics.pushMatrix();
        boolean leftBegun;
        try {
            drawing.run();
        } finally {
            leftBegun = close(graphics.buffer());
            graphics.popMatrix(depth);
            graphics.resetState();
        }
        if (leftBegun) throw new IllegalStateException("The drawing began the shared vertex buffer and did not draw it");
    }

    /**
     * Closes the buffer if it was left begun: the next drawing, of whomever, could not begin it.
     *
     * @return whether it was
     */
    static boolean close(BufferBuilder buffer) {
        boolean begun = false;
        try {
            // The buffer does not tell. Beginning it throws only where it was left begun, so a good drawing costs little.
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION);
        } catch (IllegalStateException alreadyBegun) {
            begun = true;
        }
        buffer.finishDrawing();
        buffer.reset();
        return begun;
    }
}
