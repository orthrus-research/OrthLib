package dev.orthlib.api.transform;

import java.util.Objects;

/** Failures contain no partial value or callback exception text. Success owns its returned value. */
public sealed interface TransformResult<T> permits TransformResult.Success, TransformResult.Failure {

    enum Status { CANCELLED, INVALID, FAILED, UNSUPPORTED, REENTRANT, LIMIT }

    enum Phase { ATTEMPT, SOURCE_COPY, STEP_INPUT_COPY, STEP, STEP_OUTPUT_COPY, VALIDATION_COPY,
        VALIDATION, RESULT_COPY }

    record Success<T>(T value) implements TransformResult<T> {
        public Success {
            Objects.requireNonNull(value, "value");
        }
    }

    /** stepId is empty and stepIndex is -1 outside a step. */
    record Failure<T>(Status status, Phase phase, String stepId, int stepIndex,
                      String reasonCode) implements TransformResult<T> {
        public Failure {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(stepId, "stepId");
            if (stepIndex < -1 || stepIndex >= TransformPipeline.MAX_STEPS ||
                    (stepIndex == -1) != stepId.isEmpty()) {
                throw new IllegalArgumentException("invalid step location");
            }
            if (!stepId.isEmpty()) TransformStep.requireCode(stepId);
            TransformStep.requireCode(reasonCode);
        }
    }
}
