package dev.orthlib.api.render;

/** How a contribution's color combines with what is already drawn. */
public enum Blend {
    /** Replaces it. */
    OPAQUE,
    /** Source alpha over the rest. */
    ALPHA,
    /** Adds to it. */
    ADDITIVE
}
