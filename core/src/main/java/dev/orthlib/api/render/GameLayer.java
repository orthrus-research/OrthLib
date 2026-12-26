package dev.orthlib.api.render;

/**
 * The game's terrain layers, named as the game names them. A declared layer falls back to one: with no drawing
 * provider, the game meshes and draws the declared layer's geometry there.
 */
public enum GameLayer {
    SOLID,
    CUTOUT_MIPPED,
    CUTOUT,
    TRANSLUCENT
}
