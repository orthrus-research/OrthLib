package dev.orthlib.api.transform;

import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import dev.orthlib.api.transform.TransformResult.Failure;
import dev.orthlib.api.transform.TransformResult.Phase;
import dev.orthlib.api.transform.TransformResult.Status;
import dev.orthlib.api.transform.TransformResult.Success;

/**
 * One guarded attempt, with at most 256 source identities and no external effects.
 * Sources must stay stable until close. Recursive use poisons the whole attempt,
 * including when a callback swallows the nested result or exception. Errors escape
 * unchanged and make the attempt unusable. Close releases context and memo references.
 */
public final class TransformAttempt<C, T> implements AutoCloseable {

    private final TransformPipeline<C, T> pipeline;
    private final Runnable requireThread;
    private final IdentityHashMap<T, TransformResult<T>> memo = new IdentityHashMap<>();
    private @Nullable C context;
    private boolean evaluating;
    private boolean poisoned;
    private boolean closed;
    private boolean broken;

    TransformAttempt(TransformPipeline<C, T> pipeline, C context, Runnable requireThread) {
        this.pipeline = pipeline;
        this.context = context;
        this.requireThread = requireThread;
    }

    public TransformResult<T> transform(T source) {
        requireThread.run();
        if (evaluating) {
            poisoned = true;
            return reentrant();
        }
        if (closed || broken) throw new IllegalStateException("attempt is closed or failed with an Error");
        if (poisoned) return reentrant();
        Objects.requireNonNull(source, "source");
        TransformResult<T> retained = memo.get(source);
        if (retained == null && memo.size() >= TransformPipeline.MAX_SOURCES) {
            return failure(Status.LIMIT, Phase.ATTEMPT, "", -1, "source_limit");
        }
        evaluating = true;
        try {
            if (retained == null) {
                retained = run(source);
                memo.put(source, retained);
            }
            if (retained instanceof Success<T> success) {
                T result = copy(success.value(), Phase.RESULT_COPY, "", -1);
                validate(result, "", -1);
                return new Success<>(result);
            }
            return retained;
        } catch (Abort abort) {
            Failure<T> result = failure(abort.status, abort.phase, abort.stepId, abort.stepIndex, abort.code);
            if (!poisoned) memo.put(source, result);
            return result;
        } catch (Error fatal) {
            broken = true;
            throw fatal;
        } finally {
            evaluating = false;
            if (poisoned || broken || closed) memo.clear();
        }
    }

    private TransformResult<T> run(T source) {
        T current = copy(source, Phase.SOURCE_COPY, "", -1);
        validate(current, "", -1);
        for (int i = 0; i < pipeline.steps.size(); i++) {
            var step = pipeline.steps.get(i);
            String id = step.id();
            int index = i;
            T input = copy(current, Phase.STEP_INPUT_COPY, id, index);
            validate(input, id, index);
            TransformDecision<T> decision = invoke(() -> step.callback().apply(Objects.requireNonNull(context), input),
                    Phase.STEP, id, index);
            if (decision == null) throw abort(Status.INVALID, Phase.STEP, id, index, "null_decision");
            switch (decision) {
                case TransformDecision.Cancel<T> cancel -> {
                    return failure(Status.CANCELLED, Phase.STEP, id, index, cancel.reasonCode());
                }
                case TransformDecision.Continue<T> next -> {
                    if (next.value() == null) throw abort(Status.INVALID, Phase.STEP, id, index, "null_value");
                    current = copy(next.value(), Phase.STEP_OUTPUT_COPY, id, index);
                    validate(current, id, index);
                }
            }
        }
        return new Success<>(current);
    }

    private T copy(T value, Phase phase, String id, int index) {
        T copy = invoke(() -> pipeline.values.copy(value), phase, id, index);
        if (copy == null) throw abort(Status.INVALID, phase, id, index, "null_copy");
        return copy;
    }

    private void validate(T value, String id, int index) {
        T snapshot = copy(value, Phase.VALIDATION_COPY, id, index);
        if (!invoke(() -> pipeline.values.isValid(snapshot), Phase.VALIDATION, id, index)) {
            throw abort(Status.INVALID, Phase.VALIDATION, id, index, "invalid_value");
        }
    }

    private <R> R invoke(Supplier<R> hook, Phase phase, String id, int index) {
        if (poisoned) throw abort(Status.REENTRANT, Phase.ATTEMPT, "", -1, "reentrant_attempt");
        R result;
        try {
            result = hook.get();
        } catch (RuntimeException failure) {
            if (poisoned) throw abort(Status.REENTRANT, Phase.ATTEMPT, "", -1, "reentrant_attempt");
            throw abort(failure instanceof UnsupportedOperationException ? Status.UNSUPPORTED : Status.FAILED,
                    phase, id, index, "operation_failed");
        } catch (Error fatal) {
            broken = true;
            throw fatal;
        }
        if (poisoned) throw abort(Status.REENTRANT, Phase.ATTEMPT, "", -1, "reentrant_attempt");
        return result;
    }

    private Failure<T> reentrant() {
        return failure(Status.REENTRANT, Phase.ATTEMPT, "", -1, "reentrant_attempt");
    }

    private static <T> Failure<T> failure(Status status, Phase phase, String id, int index, String code) {
        return new Failure<>(status, phase, id, index, code);
    }

    private static Abort abort(Status status, Phase phase, String id, int index, String code) {
        return new Abort(status, phase, id, index, code);
    }

    @Override
    public void close() {
        requireThread.run();
        if (evaluating) {
            poisoned = true;
            throw new IllegalStateException("cannot close while evaluating");
        }
        closed = true;
        context = null;
        memo.clear();
    }

    private static final class Abort extends RuntimeException {
        private final Status status;
        private final Phase phase;
        private final String stepId;
        private final int stepIndex;
        private final String code;

        private Abort(Status status, Phase phase, String stepId, int stepIndex, String code) {
            super(null, null, false, false);
            this.status = status;
            this.phase = phase;
            this.stepId = stepId;
            this.stepIndex = stepIndex;
            this.code = code;
        }
    }
}
