package dev.orthlib.api.transform;

import java.util.Objects;
import java.util.function.BiFunction;

/** An ordered pure transformation of an owned input; callbacks must not apply external effects. */
public record TransformStep<C, T>(String id,
                                 BiFunction<? super C, ? super T, TransformDecision<T>> callback) {

    public TransformStep {
        requireCode(id);
        Objects.requireNonNull(callback, "callback");
    }

    public static <C, T> TransformStep<C, T> step(String id,
            BiFunction<? super C, ? super T, TransformDecision<T>> callback) {
        return new TransformStep<>(id, callback);
    }

    static void requireCode(String code) {
        if (code == null || code.isBlank() || code.length() > 128 ||
                code.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("code must be 1..128 non-control characters and not blank");
        }
    }
}
