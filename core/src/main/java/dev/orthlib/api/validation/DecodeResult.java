package dev.orthlib.api.validation;

import java.util.Objects;

/** A complete value or an explicit rejection; no partially decoded usable value is returned. */
public sealed interface DecodeResult<T> permits DecodeResult.Success, DecodeResult.Rejected {

    /** Ownership/immutability of arbitrary T is the schema author's contract. */
    record Success<T>(T value) implements DecodeResult<T> {
        public Success { Objects.requireNonNull(value); }
    }

    record Rejected<T>(DecodeProblem problem, RejectedData retained) implements DecodeResult<T> {
        public Rejected {
            Objects.requireNonNull(problem);
            Objects.requireNonNull(retained);
        }
    }
}
