package dev.orthlib.api.mesh;

import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.RenderKey;
import java.util.Objects;

/**
 * The layer a part's quads are drawn in: one of the game's terrain layers, or a declared layer named by its key.
 * A declared key is resolved to the live declaration when the part is baked; the description itself holds no handle.
 */
public sealed interface PartLayer {
    /** One of the game's terrain layers. */
    record Game(GameLayer layer) implements PartLayer {
        public Game { Objects.requireNonNull(layer); }
    }

    /** A declared layer, by its key. */
    record Declared(RenderKey key) implements PartLayer {
        public Declared { Objects.requireNonNull(key); }
    }

    static PartLayer game(GameLayer layer) { return new Game(layer); }

    static PartLayer declared(RenderKey key) { return new Declared(key); }
}
