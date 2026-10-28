package dev.orthlib.api.transform;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.transform.TransformResult.Status.*;
import static dev.orthlib.api.transform.TransformTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

final class TransformAttemptTest {

    @Test
    void memoUsesIdentityAndNeverLeaksAcrossAttempts() {
        var calls = new AtomicInteger();
        var pipeline = countingPipeline(calls);
        var first = source(1);
        var equal = source(1);
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            var result = value(attempt.transform(first));
            result.clear();
            assertEquals(List.of(1), value(attempt.transform(first)));
            value(attempt.transform(equal));
            assertEquals(2, calls.get());
        }
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            value(attempt.transform(first));
            assertEquals(3, calls.get());
        }
    }

    @Test
    void returnedValueIdentityIsNotAnAliasForTheSourceMemoKey() {
        var calls = new AtomicInteger();
        try (var attempt = countingPipeline(calls).beginAttempt(new Object(), () -> { })) {
            var result = value(attempt.transform(source(2)));
            value(attempt.transform(result));
            assertEquals(2, calls.get());
        }
    }

    @Test
    void cancelledAndFailedSourcesAreMemoizedByIdentity() {
        for (boolean cancelled : List.of(false, true)) {
            var calls = new AtomicInteger();
            var pipeline = TransformPipeline.of(VALUES, List.of(TransformStep.step("stop",
                    (Object context, List<Integer> input) -> {
                        calls.incrementAndGet();
                        if (cancelled) return TransformDecision.cancel("stop");
                        throw new IllegalArgumentException("broken");
                    })));
            var original = source(1);
            try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
                var first = failure(attempt.transform(original));
                assertEquals(first, attempt.transform(original));
                assertEquals(cancelled ? CANCELLED : FAILED, first.status());
                assertEquals(1, calls.get());
            }
        }
    }

    @Test
    void sourceLimitAllowsExistingMemoHitsAndDoesNotCallNewSteps() {
        var calls = new AtomicInteger();
        var first = source(0);
        try (var attempt = countingPipeline(calls).beginAttempt(new Object(), () -> { })) {
            value(attempt.transform(first));
            for (int i = 1; i < 256; i++) value(attempt.transform(source(i)));
            assertEquals(LIMIT, failure(attempt.transform(source(999))).status());
            assertEquals(List.of(0), value(attempt.transform(first)));
            assertEquals(256, calls.get());
        }
    }

    @Test
    void recursiveStepPoisonsOuterEvenWhenNestedFailureIsIgnored() {
        var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
        var later = new AtomicInteger();
        var original = source(1);
        var pipeline = TransformPipeline.of(VALUES, List.of(
                TransformStep.step("recurse", (Object context, List<Integer> input) -> {
                    assertEquals(REENTRANT, failure(holder.get().transform(original)).status());
                    return TransformDecision.continueWith(input);
                }), TransformStep.step("later", (Object context, List<Integer> input) -> {
                    later.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            holder.set(attempt);
            assertEquals(REENTRANT, failure(attempt.transform(original)).status());
            assertEquals(REENTRANT, failure(attempt.transform(source(2))).status());
            assertEquals(0, later.get());
            assertEquals(List.of(1), original);
        }
    }

    @Test
    void recursiveMemoHitStillPoisonsTheOuterAttempt() {
        var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
        var first = source(1);
        var pipeline = TransformPipeline.of(VALUES, List.of(TransformStep.step("recurse",
                (Object context, List<Integer> input) -> {
                    if (input.getFirst() == 2) holder.get().transform(first);
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            holder.set(attempt);
            value(attempt.transform(first));
            assertEquals(REENTRANT, failure(attempt.transform(source(2))).status());
            assertEquals(REENTRANT, failure(attempt.transform(first)).status());
        }
    }

    @Test
    void recursiveCopyOrValidationCannotBeSwallowed() {
        for (boolean inCopy : List.of(false, true)) {
            var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
            var original = source(1);
            var policy = new OwnedValuePolicy<List<Integer>>() {
                @Override
                public List<Integer> copy(List<Integer> input) {
                    if (inCopy) holder.get().transform(original);
                    return VALUES.copy(input);
                }

                @Override
                public boolean isValid(List<Integer> input) {
                    if (!inCopy) holder.get().transform(original);
                    return true;
                }
            };
            try (var attempt = TransformPipeline.<Object, List<Integer>>of(policy, List.of())
                    .beginAttempt(new Object(), () -> { })) {
                holder.set(attempt);
                assertEquals(REENTRANT, failure(attempt.transform(original)).status());
            }
        }
    }

    @Test
    void recursiveResultCopyOnMemoHitCannotPublishSuccess() {
        var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
        var recurse = new AtomicBoolean();
        var original = source(1);
        var policy = new OwnedValuePolicy<List<Integer>>() {
            @Override
            public List<Integer> copy(List<Integer> input) {
                if (recurse.get()) holder.get().transform(original);
                return VALUES.copy(input);
            }

            @Override
            public boolean isValid(List<Integer> input) { return true; }
        };
        try (var attempt = TransformPipeline.<Object, List<Integer>>of(policy, List.of())
                .beginAttempt(new Object(), () -> { })) {
            holder.set(attempt);
            value(attempt.transform(original));
            recurse.set(true);
            assertEquals(REENTRANT, failure(attempt.transform(original)).status());
        }
    }

    @Test
    void swallowedCloseDuringCallbackPoisonsOuterAttempt() {
        var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
        var pipeline = TransformPipeline.of(VALUES, List.of(TransformStep.step("close",
                (Object context, List<Integer> input) -> {
                    assertThrows(IllegalStateException.class, () -> holder.get().close());
                    return TransformDecision.continueWith(input);
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            holder.set(attempt);
            assertEquals(REENTRANT, failure(attempt.transform(source(1))).status());
        }
    }

    @Test
    void thrownExceptionAfterRecursionDoesNotMaskPoison() {
        var holder = new AtomicReference<TransformAttempt<Object, List<Integer>>>();
        var pipeline = TransformPipeline.of(VALUES, List.of(TransformStep.step("recurse",
                (Object context, List<Integer> input) -> {
                    holder.get().transform(input);
                    throw new UnsupportedOperationException("must not replace reentrancy");
                })));
        try (var attempt = pipeline.beginAttempt(new Object(), () -> { })) {
            holder.set(attempt);
            assertEquals(REENTRANT, failure(attempt.transform(source(1))).status());
        }
    }

    @Test
    void fatalErrorsFromAllHookKindsEscapeUnchangedAndDisableAttempt() {
        for (int kind = 0; kind < 3; kind++) {
            int selected = kind;
            var fatal = new AssertionError("fatal");
            var policy = new OwnedValuePolicy<List<Integer>>() {
                @Override
                public List<Integer> copy(List<Integer> input) {
                    if (selected == 0) throw fatal;
                    return VALUES.copy(input);
                }

                @Override
                public boolean isValid(List<Integer> input) {
                    if (selected == 1) throw fatal;
                    return true;
                }
            };
            var pipeline = TransformPipeline.of(policy, List.of(TransformStep.step("fatal",
                    (Object context, List<Integer> input) -> { throw fatal; })));
            var attempt = pipeline.beginAttempt(new Object(), () -> { });
            assertSame(fatal, assertThrows(AssertionError.class, () -> attempt.transform(source(1))));
            assertThrows(IllegalStateException.class, () -> attempt.transform(source(2)));
            attempt.close();
            attempt.close();
        }
    }

    @Test
    void threadGuardRejectsBeforeCallbacksAndCloseOwnershipChanges() {
        var allowed = new AtomicBoolean(false);
        var calls = new AtomicInteger();
        Runnable guard = () -> {
            if (!allowed.get()) throw new IllegalStateException("wrong thread");
        };
        var pipeline = countingPipeline(calls);
        assertThrows(IllegalStateException.class, () -> pipeline.beginAttempt(new Object(), guard));
        allowed.set(true);
        var attempt = pipeline.beginAttempt(new Object(), guard);
        allowed.set(false);
        assertThrows(IllegalStateException.class, () -> attempt.transform(source(1)));
        assertThrows(IllegalStateException.class, attempt::close);
        assertEquals(0, calls.get());
        allowed.set(true);
        value(attempt.transform(source(1)));
        attempt.close();
        assertThrows(IllegalStateException.class, () -> attempt.transform(source(2)));
        assertEquals(1, calls.get());
    }

    private static TransformPipeline<Object, List<Integer>> countingPipeline(AtomicInteger calls) {
        return TransformPipeline.of(VALUES, List.of(TransformStep.step("count",
                (Object context, List<Integer> input) -> {
                    calls.incrementAndGet();
                    return TransformDecision.continueWith(input);
                })));
    }
}
