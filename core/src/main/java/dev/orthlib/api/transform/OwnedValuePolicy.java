package dev.orthlib.api.transform;

/**
 * Supplies a detached value copy and pure validation. A copy must share no mutable
 * state with its source; immutable values may retain identity. Validation receives
 * a detached snapshot, never the pipeline's retained working value.
 */
public interface OwnedValuePolicy<T> {

    T copy(T value);

    boolean isValid(T value);
}
