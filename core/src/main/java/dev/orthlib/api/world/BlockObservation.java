package dev.orthlib.api.world;

import java.util.Objects;

/**
 * One observation, not a residency promise for a later operation. Known air is a
 * known value. Unavailable data must never be replaced by air or a default block.
 * Values must be immutable or be independent snapshots made by the reader.
 */
public sealed interface BlockObservation<T> permits BlockObservation.Known,
        BlockObservation.Unavailable, BlockObservation.OutsideBounds {

    /** A state supplied by resident, non-placeholder owner data. */
    record Known<T>(T value) implements BlockObservation<T> {
        public Known {
            Objects.requireNonNull(value, "value");
        }
    }

    /** The position is in bounds, but its block state is not available. */
    record Unavailable<T>() implements BlockObservation<T> { }

    /** The full block cell is outside the supplied legal domain. */
    record OutsideBounds<T>() implements BlockObservation<T> { }
}
