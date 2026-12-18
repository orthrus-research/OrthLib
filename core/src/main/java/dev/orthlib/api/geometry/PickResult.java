package dev.orthlib.api.geometry;

import java.util.Objects;

/** Definitive surface result over the entire supplied ShapeSet, not a world query. */
public sealed interface PickResult<T> permits PickResult.Hit, PickResult.Miss {
    record Hit<T>(ShapeHit<T> hit) implements PickResult<T> {
        public Hit { Objects.requireNonNull(hit); }
    }

    record Miss<T>() implements PickResult<T> {}
}
