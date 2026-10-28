package dev.orthlib.api.transform;

import org.jspecify.annotations.Nullable;

public sealed interface TransformDecision<T> permits TransformDecision.Continue, TransformDecision.Cancel {

    static <T> TransformDecision<T> continueWith(T value) {
        return new Continue<>(value);
    }

    static <T> TransformDecision<T> cancel(String reasonCode) {
        return new Cancel<>(reasonCode);
    }

    /** A null callback value is diagnosed as INVALID by the attempt. */
    record Continue<T>(@Nullable T value) implements TransformDecision<T> { }

    record Cancel<T>(String reasonCode) implements TransformDecision<T> {
        public Cancel {
            TransformStep.requireCode(reasonCode);
        }
    }
}
