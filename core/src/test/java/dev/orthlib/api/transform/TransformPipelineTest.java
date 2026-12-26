package dev.orthlib.api.transform;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.transform.TransformResult.Phase.*;
import static dev.orthlib.api.transform.TransformResult.Status.*;
import static dev.orthlib.api.transform.TransformTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class TransformPipelineTest {

    @Test
    void noncommutativeStepsKeepCallerOrderAndOwnTheStepList() {
        var calls = new ArrayList<String>();
        var steps = new ArrayList<TransformStep<Integer, List<Integer>>>();
        steps.add(TransformStep.step("add", (amount, input) -> {
            calls.add("add");
            input.set(0, input.getFirst() + amount);
            return TransformDecision.continueWith(input);
        }));
        steps.add(TransformStep.step("multiply", (amount, input) -> {
            calls.add("multiply");
            input.set(0, input.getFirst() * amount);
            return TransformDecision.continueWith(input);
        }));
        var pipeline = TransformPipeline.of(VALUES, steps);
        steps.clear();
        var original = source(3);
        try (var attempt = pipeline.beginAttempt(2, () -> { })) {
            assertEquals(List.of(10), value(attempt.transform(original)));
            assertEquals(List.of(3), original);
            assertEquals(List.of("add", "multiply"), calls);
        }
    }

    @Test
    void cancellationStopsLaterStepsAndReturnsNoPartialValue() {
        var later = new AtomicInteger();
        var pipeline = TransformPipeline.of(VALUES, List.of(
                TransformStep.step("cancel", (Object context, List<Integer> input) -> {
                    input.clear();
                    return TransformDecision.cancel("condition_unavailable");
                }), TransformStep.step("later", (Object context, List<Integer> input) -> {
                    later.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
        var original = source(3);
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            var result = failure(attempt.transform(original));
            assertEquals(CANCELLED, result.status());
            assertEquals(STEP, result.phase());
            assertEquals("cancel", result.stepId());
            assertEquals(0, result.stepIndex());
            assertEquals("condition_unavailable", result.reasonCode());
            assertEquals(0, later.get());
            assertEquals(List.of(3), original);
        }
    }

    @Test
    void zeroStepPipelineStillCopiesAndValidates() {
        var pipeline = TransformPipeline.<Object, List<Integer>>of(VALUES, List.of());
        var original = source(2);
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            assertNotSame(original, value(attempt.transform(original)));
            assertEquals(INVALID, failure(attempt.transform(source(-1))).status());
        }
    }

    @Test
    void runtimeAndUnsupportedFailuresKeepPhaseWithoutExceptionText() {
        for (RuntimeException exception : List.of(new IllegalStateException("private secret"),
                new UnsupportedOperationException("private secret"))) {
            var pipeline = TransformPipeline.of(VALUES, List.of(
                    TransformStep.step("broken", (Object context, List<Integer> input) -> { throw exception; })));
            try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
                var result = failure(attempt.transform(source(1)));
                assertEquals(exception instanceof UnsupportedOperationException ? UNSUPPORTED : FAILED, result.status());
                assertEquals(STEP, result.phase());
                assertEquals("broken", result.stepId());
                assertFalse(result.toString().contains("private secret"));
            }
        }
    }

    @Test
    void nullDecisionsAndNullContinuationValuesAreInvalid() {
        List<TransformStep<Object, List<Integer>>> steps = List.of(
                TransformStep.step("null_decision", (context, input) -> null),
                TransformStep.step("null_value", (context, input) -> new TransformDecision.Continue<>(null)));
        for (var step : steps) {
            try (var attempt = TransformPipeline.of(VALUES, List.of(step)).beginAttempt(new Object(), () -> { })) {
                var result = failure(attempt.transform(source(1)));
                assertEquals(INVALID, result.status());
                assertEquals(STEP, result.phase());
                assertEquals(step.id(), result.stepId());
            }
        }
    }

    @Test
    void invalidTransformedValueStopsBeforeNextStep() {
        var later = new AtomicInteger();
        var pipeline = TransformPipeline.of(VALUES, List.of(
                TransformStep.step("negative", (Object context, List<Integer> input) ->
                        TransformDecision.continueWith(source(-1))),
                TransformStep.step("later", (Object context, List<Integer> input) -> {
                    later.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            var result = failure(attempt.transform(source(1)));
            assertEquals(INVALID, result.status());
            assertEquals(VALIDATION, result.phase());
            assertEquals("negative", result.stepId());
            assertEquals(0, later.get());
        }
    }

    @Test
    void stepBoundsIdsAndCancellationCodesRejectInvalidPlans() {
        var steps = new ArrayList<TransformStep<Object, List<Integer>>>();
        for (int i = 0; i < 32; i++) steps.add(TransformStep.step("s" + i,
                (context, input) -> TransformDecision.continueWith(input)));
        TransformPipeline.of(VALUES, steps);
        steps.add(TransformStep.step("overflow", (context, input) -> TransformDecision.continueWith(input)));
        assertThrows(IllegalArgumentException.class, () -> TransformPipeline.of(VALUES, steps));
        assertThrows(IllegalArgumentException.class, () -> TransformPipeline.of(VALUES,
                Collections.nCopies(2, steps.getFirst())));
        for (String id : List.of("", " ", "bad\ncode", "x".repeat(129))) {
            assertThrows(IllegalArgumentException.class, () -> TransformStep.step(id,
                    (Object context, Object input) -> TransformDecision.continueWith(input)));
            assertThrows(IllegalArgumentException.class, () -> TransformDecision.cancel(id));
        }
        TransformStep.step("x".repeat(128), (Object context, Object input) -> TransformDecision.continueWith(input));
    }

    @Test
    void nullSourceIsAProgrammingErrorWithoutCallingSteps() {
        var calls = new AtomicInteger();
        var pipeline = TransformPipeline.of(VALUES, List.of(TransformStep.step("step",
                (Object context, List<Integer> input) -> {
                    calls.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            assertThrows(NullPointerException.class, () -> attempt.transform(null));
            assertEquals(0, calls.get());
            assertEquals(List.of(1), value(attempt.transform(source(1))));
        }
    }
}
