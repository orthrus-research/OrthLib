package dev.orthlib.api.transform;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.transform.TransformResult.Phase.*;
import static dev.orthlib.api.transform.TransformResult.Status.*;
import static dev.orthlib.api.transform.TransformTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class TransformOwnershipTest {

    @Test
    void retainedStepInputAndReturnedValueCannotMutateMemoOrNextStep() {
        var retained = new AtomicReference<List<Integer>>();
        var supplied = source(7);
        var pipeline = TransformPipeline.of(VALUES, List.of(
                TransformStep.step("first", (Object context, List<Integer> input) -> {
                    retained.set(input);
                    return TransformDecision.continueWith(supplied);
                }), TransformStep.step("second", (Object context, List<Integer> input) -> {
                    retained.get().set(0, 99);
                    supplied.set(0, 88);
                    input.set(0, input.getFirst() + 1);
                    return TransformDecision.continueWith(input);
                })));
        var original = source(1);
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            var result = value(attempt.transform(original));
            assertEquals(List.of(8), result);
            retained.get().clear();
            supplied.clear();
            result.set(0, 100);
            assertEquals(List.of(8), value(attempt.transform(original)));
            assertEquals(List.of(1), original);
        }
    }

    @Test
    void validationReceivesDetachedSnapshotsEvenWhenItRetainsAndMutatesThem() {
        var retained = new ArrayList<List<Integer>>();
        var policy = new OwnedValuePolicy<List<Integer>>() {
            @Override
            public List<Integer> copy(List<Integer> input) {
                return VALUES.copy(input);
            }

            @Override
            public boolean isValid(List<Integer> input) {
                boolean valid = VALUES.isValid(input);
                retained.add(input);
                input.clear();
                return valid;
            }
        };
        var original = source(3);
        try (var attempt = TransformPipeline.<Object, List<Integer>>of(policy, List.of())
                .beginAttempt(new Object(), () -> { })) {
            assertEquals(List.of(3), value(attempt.transform(original)));
            retained.forEach(value -> value.add(99));
            assertEquals(List.of(3), value(attempt.transform(original)));
            assertEquals(List.of(3), original);
        }
    }

    @Test
    void nestedMutableValuesUseCallerSuppliedDeepCopyPolicy() {
        var policy = new OwnedValuePolicy<List<List<Integer>>>() {
            @Override
            public List<List<Integer>> copy(List<List<Integer>> input) {
                var result = new ArrayList<List<Integer>>();
                input.forEach(row -> result.add(new ArrayList<>(row)));
                return result;
            }

            @Override
            public boolean isValid(List<List<Integer>> input) {
                return !input.isEmpty();
            }
        };
        var original = new ArrayList<List<Integer>>();
        original.add(source(4));
        var pipeline = TransformPipeline.of(policy, List.of(TransformStep.step("change",
                (Object context, List<List<Integer>> input) -> {
                    input.getFirst().set(0, 8);
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            var result = (TransformResult.Success<List<List<Integer>>>) attempt.transform(original);
            result.value().getFirst().set(0, 16);
            assertEquals(List.of(List.of(4)), original);
            assertEquals(List.of(List.of(8)),
                    ((TransformResult.Success<List<List<Integer>>>) attempt.transform(original)).value());
        }
    }

    @Test
    void everyCopyBoundaryReportsItsPhaseAndStopsWithoutPublishing() {
        var phases = List.of(SOURCE_COPY, VALIDATION_COPY, STEP_INPUT_COPY, VALIDATION_COPY,
                STEP_OUTPUT_COPY, VALIDATION_COPY, RESULT_COPY, VALIDATION_COPY);
        for (int boundary = 1; boundary <= phases.size(); boundary++) {
            for (int mode = 0; mode < 3; mode++) {
                final int failAt = boundary;
                final int failureMode = mode;
                var copies = new AtomicInteger();
                var policy = new OwnedValuePolicy<List<Integer>>() {
                    @Override
                    public List<Integer> copy(List<Integer> input) {
                        if (copies.incrementAndGet() == failAt) {
                            if (failureMode == 0) return null;
                            if (failureMode == 1) throw new IllegalArgumentException("private copy failure");
                            throw new UnsupportedOperationException("copy unsupported");
                        }
                        return VALUES.copy(input);
                    }

                    @Override
                    public boolean isValid(List<Integer> input) {
                        return VALUES.isValid(input);
                    }
                };
                var pipeline = TransformPipeline.of(policy, List.of(TransformStep.step("identity",
                        (Object context, List<Integer> input) -> TransformDecision.continueWith(input))));
                var original = source(2);
                try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
                    var result = failure(attempt.transform(original));
                    assertEquals(phases.get(boundary - 1), result.phase(), "copy " + boundary);
                    assertEquals(mode == 0 ? INVALID : mode == 1 ? FAILED : UNSUPPORTED, result.status());
                    assertEquals(boundary >= 3 && boundary <= 6 ? 0 : -1, result.stepIndex());
                    assertEquals(List.of(2), original);
                    int stoppedAt = copies.get();
                    assertEquals(result, attempt.transform(original));
                    assertEquals(stoppedAt, copies.get(), "failed source must be memoized");
                }
            }
        }
    }

    @Test
    void everyValidationBoundaryRejectsInvalidOrBrokenValidation() {
        for (int boundary = 1; boundary <= 4; boundary++) {
            for (boolean throwing : List.of(false, true)) {
                int failAt = boundary;
                var validations = new AtomicInteger();
                var policy = new OwnedValuePolicy<List<Integer>>() {
                    @Override
                    public List<Integer> copy(List<Integer> input) {
                        return VALUES.copy(input);
                    }

                    @Override
                    public boolean isValid(List<Integer> input) {
                        if (validations.incrementAndGet() == failAt) {
                            if (throwing) throw new UnsupportedOperationException("validation unsupported");
                            return false;
                        }
                        return true;
                    }
                };
                var pipeline = TransformPipeline.of(policy, List.of(TransformStep.step("identity",
                        (Object context, List<Integer> input) -> TransformDecision.continueWith(input))));
                try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
                    var result = failure(attempt.transform(source(1)));
                    assertEquals(VALIDATION, result.phase());
                    assertEquals(throwing ? UNSUPPORTED : INVALID, result.status());
                    assertEquals(boundary == 2 || boundary == 3 ? 0 : -1, result.stepIndex());
                    assertEquals(boundary, validations.get());
                }
            }
        }
    }

    @Test
    void badStepInputCopyIsValidatedBeforeStepRuns() {
        var copies = new AtomicInteger();
        var steps = new AtomicInteger();
        var policy = new OwnedValuePolicy<List<Integer>>() {
            @Override
            public List<Integer> copy(List<Integer> input) {
                return copies.incrementAndGet() == 3 ? source(-1) : VALUES.copy(input);
            }

            @Override
            public boolean isValid(List<Integer> input) {
                return VALUES.isValid(input);
            }
        };
        var pipeline = TransformPipeline.of(policy, List.of(TransformStep.step("step",
                (Object context, List<Integer> input) -> {
                    steps.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            assertEquals(INVALID, failure(attempt.transform(source(1))).status());
            assertEquals(0, steps.get());
        }
    }

    @Test
    void immutableValuesMayRetainIdentityUnderAnExplicitPolicy() {
        var policy = new OwnedValuePolicy<String>() {
            @Override
            public String copy(String value) { return value; }
            @Override
            public boolean isValid(String value) { return !value.isBlank(); }
        };
        try (var attempt = TransformPipeline.<Object, String>of(policy, List.of())
                .beginAttempt(new Object(), () -> { })) {
            assertEquals(new TransformResult.Success<>("immutable"), attempt.transform("immutable"));
        }
    }
}
