package dev.orthlib.client.challenge;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.junit.jupiter.api.Test;

/** The care around a mod's drawing, with the game's own buffer and without a screen. */
class ModDrawingTest {

    private static final int QUADS = 7;

    private final BufferBuilder buffer = new BufferBuilder(64);
    private final List<String> done = new ArrayList<>();
    private final ModDrawing.Graphics graphics = new ModDrawing.Graphics() {

        @Override
        public BufferBuilder buffer() {
            return buffer;
        }

        @Override
        public void resetState() {
            done.add("state");
        }

        @Override
        public int pushMatrix() {
            done.add("push");
            return 3;
        }

        @Override
        public void popMatrix(int depth) {
            done.add("pop to " + depth);
        }
    };

    private void begin() {
        buffer.begin(QUADS, DefaultVertexFormats.POSITION);
    }

    /** Throws where the buffer was left begun. */
    private void nextDrawingWorks() {
        begin();
        buffer.pos(1, 2, 3).endVertex();
        assertEquals(1, buffer.getVertexCount());
        buffer.finishDrawing();
        buffer.reset();
    }

    @Test
    void theStateIsInOrderBeforeADrawingAndAfterIt() {
        ModDrawing.run(graphics, () -> done.add("draw"));
        assertEquals(List.of("state", "push", "draw", "pop to 3", "state"), done);
        nextDrawingWorks();
    }

    @Test
    void aDrawingThatFinishesItsBufferIsFine() {
        ModDrawing.run(graphics, this::nextDrawingWorks);
        assertFalse(ModDrawing.close(buffer));
        nextDrawingWorks();
    }

    @Test
    void aBufferLeftBegunIsClosedAndCountsAsAFailure() {
        assertThrows(IllegalStateException.class, () -> ModDrawing.run(graphics, () -> {
            begin();
            buffer.pos(1, 2, 3).endVertex();
        }));
        assertEquals(List.of("state", "push", "pop to 3", "state"), done);
        nextDrawingWorks();
    }

    @Test
    void whatADrawingThrewIsWhatIsReported() {
        var thrown = new IllegalArgumentException("the drawing's own");
        assertSame(thrown, assertThrows(IllegalArgumentException.class, () -> ModDrawing.run(graphics, () -> {
            begin();
            throw thrown;
        })));
        assertEquals(List.of("state", "push", "pop to 3", "state"), done);
        nextDrawingWorks();
    }
}
