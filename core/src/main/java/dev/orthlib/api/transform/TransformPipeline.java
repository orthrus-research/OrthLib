package dev.orthlib.api.transform;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Immutable ordered plan. Attempt-local memoization never changes source identity or step order. */
public final class TransformPipeline<C, T> {

    public static final int MAX_STEPS = 32;
    public static final int MAX_SOURCES = 256;

    final OwnedValuePolicy<T> values;
    final List<TransformStep<C, T>> steps;

    private TransformPipeline(OwnedValuePolicy<T> values, List<TransformStep<C, T>> steps) {
        this.values = values;
        this.steps = steps;
    }

    public static <C, T> TransformPipeline<C, T> of(OwnedValuePolicy<T> values,
            List<TransformStep<C, T>> steps) {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(steps, "steps");
        if (steps.size() > MAX_STEPS) throw new IllegalArgumentException("too many transformation steps");
        var ownedSteps = List.copyOf(steps);
        var ids = new HashSet<String>();
        for (var step : ownedSteps) {
            if (!ids.add(step.id())) throw new IllegalArgumentException("duplicate step id: " + step.id());
        }
        return new TransformPipeline<>(values, ownedSteps);
    }

    /** Context must be a stable caller-owned snapshot for this entire attempt. */
    public TransformAttempt<C, T> beginAttempt(C context, Runnable requireThread) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(requireThread, "requireThread").run();
        return new TransformAttempt<>(this, context, requireThread);
    }
}
