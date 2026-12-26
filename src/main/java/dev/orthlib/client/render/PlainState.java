package dev.orthlib.client.render;

import dev.orthlib.api.render.ContributionShape;
import dev.orthlib.api.render.VertexLayout;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.lwjgl.opengl.GL11;

/**
 * How OrthLib draws a contribution of one shape plainly: the game's draw mode and vertex format for its primitive and
 * layout, whether it samples the blocks atlas, whether it blends and with which source and destination color factors,
 * and whether it writes depth. The factors apply only while blending.
 */
record PlainState(int mode, VertexFormat format, boolean textured, boolean blend, int sourceFactor,
        int destinationFactor, boolean depthWrites) {

    static PlainState of(ContributionShape shape) {
        int mode = switch (shape.primitive()) {
            case QUADS -> GL11.GL_QUADS;
            case TRIANGLES -> GL11.GL_TRIANGLES;
        };
        VertexFormat format = switch (shape.layout()) {
            case POSITION_COLOR -> DefaultVertexFormats.POSITION_COLOR;
            case POSITION_TEXTURE_COLOR -> DefaultVertexFormats.POSITION_TEX_COLOR;
        };
        boolean textured = shape.layout() == VertexLayout.POSITION_TEXTURE_COLOR;
        return switch (shape.blend()) {
            case OPAQUE -> new PlainState(mode, format, textured, false, GL11.GL_ONE, GL11.GL_ZERO, true);
            case ALPHA -> new PlainState(mode, format, textured, true, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                false);
            case ADDITIVE -> new PlainState(mode, format, textured, true, GL11.GL_SRC_ALPHA, GL11.GL_ONE, false);
        };
    }
}
