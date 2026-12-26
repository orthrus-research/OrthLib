package dev.orthlib.api.render;

/** The vertex layout a contribution writes in. */
public enum VertexLayout {
    /** Position and color, untextured. */
    POSITION_COLOR,
    /** Position, texture coordinates on the blocks atlas, and color. */
    POSITION_TEXTURE_COLOR
}
