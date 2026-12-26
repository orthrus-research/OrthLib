package dev.orthlib.api.scheduling;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.scheduling.WakeGate.Outcome.AWAIT_WAKE;
import static dev.orthlib.api.scheduling.WakeGate.Outcome.CONTINUE;
import static dev.orthlib.api.scheduling.WakeGate.Outcome.RETRY_LATER;
import static org.junit.jupiter.api.Assertions.*;

final class WakeGateTest {

    @Test
    void initialWakeAndPureProbesDoNotConsumeWork() {
        var gate = gate(20);
        for (int i = 0; i < 100; i++) assertTrue(gate.isDue(i));
        try (var attempt = gate.beginAttempt(100)) {
            assertFalse(gate.isDue(100));
            attempt.complete(AWAIT_WAKE);
        }
        assertFalse(gate.isDue(Long.MAX_VALUE));
    }

    @Test
    void notificationsCoalesceUntilAnActualAttempt() {
        var gate = gate(20);
        complete(gate, 0, AWAIT_WAKE);
        gate.requestWake();
        gate.requestWake();
        assertTrue(gate.isDue(0));
        complete(gate, 0, AWAIT_WAKE);
        assertFalse(gate.isDue(1));
    }

    @Test
    void completionPreservesNotificationsRaisedDuringEveryOutcome() {
        for (var outcome : WakeGate.Outcome.values()) {
            var gate = gate(20);
            try (var attempt = gate.beginAttempt(0)) {
                gate.requestWake();
                attempt.complete(outcome);
            }
            assertTrue(gate.isDue(1), outcome.name());
        }
    }

    @Test
    void incompleteAttemptWakesAgainIncludingAfterException() {
        var gate = gate(20);
        assertThrows(IllegalArgumentException.class, () -> {
            try (var _ = gate.beginAttempt(10)) {
                throw new IllegalArgumentException("work failed");
            }
        });
        assertTrue(gate.isDue(10));
        complete(gate, 10, RETRY_LATER);
        assertFalse(gate.isDue(11));
    }

    @Test
    void continueAdmitsNextCallbackAndAwaitNeedsExplicitWake() {
        var gate = gate(20);
        complete(gate, 4, CONTINUE);
        assertTrue(gate.isDue(4));
        complete(gate, 4, AWAIT_WAKE);
        assertFalse(gate.isDue(-100));
        gate.requestWake();
        assertTrue(gate.isDue(-100));
    }

    @Test
    void retryIsAnchoredToEntryAndHasAnExactBoundary() {
        var gate = gate(20);
        complete(gate, 100, RETRY_LATER);
        assertFalse(gate.isDue(100));
        assertFalse(gate.isDue(119));
        assertTrue(gate.isDue(120));
        assertTrue(gate.isDue(121));
    }

    @Test
    void backwardClockAndOverflowCannotExtendDelay() {
        var gate = gate(20);
        complete(gate, 100, RETRY_LATER);
        assertTrue(gate.isDue(99));
        assertTrue(gate.isDue(Long.MIN_VALUE));
        gate.requestWake();
        complete(gate, Long.MIN_VALUE + 10, RETRY_LATER);
        assertFalse(gate.isDue(Long.MIN_VALUE + 29));
        assertTrue(gate.isDue(Long.MAX_VALUE));
    }

    @Test
    void largeIntervalAndForwardJumpDoNotWrapDeadline() {
        var gate = gate(Long.MAX_VALUE);
        complete(gate, 7, RETRY_LATER);
        assertFalse(gate.isDue(Long.MAX_VALUE));
        assertTrue(gate.isDue(-1));
        gate.requestWake();
        complete(gate, 0, RETRY_LATER);
        assertTrue(gate.isDue(Long.MAX_VALUE));
    }

    @Test
    void overlappingAndRepeatedCompletionRejectWithoutLosingWake() {
        var gate = gate(20);
        var first = gate.beginAttempt(0);
        assertThrows(IllegalStateException.class, () -> gate.beginAttempt(0));
        first.complete(CONTINUE);
        var second = gate.beginAttempt(1);
        first.close();
        assertThrows(IllegalStateException.class, () -> first.complete(AWAIT_WAKE));
        assertFalse(gate.isDue(1));
        second.close();
        assertTrue(gate.isDue(1));
    }

    @Test
    void nullCompletionCanStillBeClosedAndSleepingEntryRejects() {
        var gate = gate(20);
        try (var attempt = gate.beginAttempt(0)) {
            assertThrows(NullPointerException.class, () -> attempt.complete(null));
        }
        complete(gate, 0, AWAIT_WAKE);
        assertThrows(IllegalStateException.class, () -> gate.beginAttempt(1));
        assertFalse(gate.isDue(1));
    }

    @Test
    void callerOwnsDisabledAndPhaseAlignmentWithoutLosingNotifications() {
        var gate = gate(20);
        complete(gate, 0, AWAIT_WAKE);
        gate.requestWake();
        int callbacks = 0;
        for (int tick = 1; tick <= 30; tick++) {
            boolean enabled = tick >= 13;
            if (enabled && tick % 5 == 0 && gate.isDue(tick)) {
                callbacks++;
                assertEquals(15, tick);
                complete(gate, tick, AWAIT_WAKE);
            }
        }
        assertEquals(1, callbacks);
    }

    @Test
    void threadGuardRunsBeforeReadsOrOwnershipChanges() {
        var allowed = new AtomicBoolean(true);
        var gate = new WakeGate(20, () -> {
            if (!allowed.get()) throw new IllegalStateException("wrong thread");
        });
        var attempt = gate.beginAttempt(0);
        allowed.set(false);
        assertThrows(IllegalStateException.class, () -> gate.isDue(0));
        assertThrows(IllegalStateException.class, gate::requestWake);
        assertThrows(IllegalStateException.class, () -> gate.beginAttempt(0));
        assertThrows(IllegalStateException.class, () -> attempt.complete(CONTINUE));
        assertThrows(IllegalStateException.class, attempt::close);
        allowed.set(true);
        assertFalse(gate.isDue(0));
        attempt.complete(AWAIT_WAKE);
        assertFalse(gate.isDue(1));
    }

    @Test
    void invalidIntervalsRejectAtConstruction() {
        assertThrows(IllegalArgumentException.class, () -> gate(0));
        assertThrows(IllegalArgumentException.class, () -> gate(-1));
    }

    private static WakeGate gate(long interval) {
        return new WakeGate(interval, () -> { });
    }

    private static void complete(WakeGate gate, long now, WakeGate.Outcome outcome) {
        try (var attempt = gate.beginAttempt(now)) {
            attempt.complete(outcome);
        }
    }
}
