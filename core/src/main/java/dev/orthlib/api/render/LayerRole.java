package dev.orthlib.api.render;

/** What a declared layer's geometry is for. */
public enum LayerRole {
    /** Drawn like terrain, in a layer of its own. */
    PLAIN,
    /** Drawn into the scene and into its bloom kind's glow; it names that kind. */
    EMISSIVE
}
