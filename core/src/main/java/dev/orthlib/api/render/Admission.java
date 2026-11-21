package dev.orthlib.api.render;

import java.util.Objects;

/**
 * The outcome of a declaration, definition or contribution: admitted with its handle, or refused because the
 * registry already holds its limit of live entries of that sort. Refusal at a limit changes nothing. Misuse (the
 * wrong thread, a null, a key already live, a retired handle) is not an outcome: it throws before any change. These
 * two outcomes are fixed for major version 1.
 *
 * @param <T> the handle type
 */
public sealed interface Admission<T> permits Admission.Admitted, Admission.Exhausted {

    /** Admitted; {@code handle} is the entry's lease. */
    record Admitted<T>(T handle) implements Admission<T> {
        public Admitted {
            Objects.requireNonNull(handle);
        }
    }

    /** Refused: {@code limit} live entries of this sort are registered. Retiring one makes room. */
    record Exhausted<T>(int limit) implements Admission<T> {
        public Exhausted {
            if (limit < 1) throw new IllegalArgumentException("A limit is positive");
        }
    }
}
