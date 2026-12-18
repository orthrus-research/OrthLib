package dev.orthlib.api.scheduling;

import dev.orthlib.api.ownership.GuardedOwner;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class LatestTaskGateTest {

    @Test
    void manuallyReversedCompletionPublishesOnlyLatestRequest() {
        var gate = new LatestTaskGate("test:page", () -> { });
        var publications = new ArrayList<String>();
        var completions = new ArrayDeque<Runnable>();
        var first = gate.begin();
        completions.add(() -> assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            gate.publish(first, () -> fail("stale context"), () -> publications.add("first"))));
        var second = gate.begin();
        completions.add(() -> assertEquals(GuardedOwner.ActionOutcome.APPLIED,
            gate.publish(second, () -> true, () -> publications.add("second"))));
        assertTrue(first.cancellationRequested());
        assertFalse(second.cancellationRequested());
        completions.removeLast().run();
        completions.removeFirst().run();
        assertEquals(List.of("second"), publications);
        assertTrue(second.cancellationRequested());
        assertEquals(new LatestTaskGate.Snapshot(false, false), gate.snapshot());
        assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            gate.publish(second, () -> fail("duplicate context"), () -> fail("duplicate mutation")));
    }

    @Test
    void cancelledAndClosedTicketsNeverInvokePublicationCallbacks() {
        var gate = new LatestTaskGate("test:page", () -> { });
        assertFalse(gate.cancel());
        var first = gate.begin();
        assertTrue(gate.cancel());
        assertTrue(first.cancellationRequested());
        assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            gate.publish(first, () -> fail("cancelled context"), () -> fail("cancelled mutation")));
        var second = gate.begin();
        gate.close();
        gate.close();
        assertTrue(second.cancellationRequested());
        assertFalse(gate.cancel());
        assertEquals(new LatestTaskGate.Snapshot(true, false), gate.snapshot());
        assertEquals(GuardedOwner.ActionOutcome.CLOSED,
            gate.publish(second, () -> fail("closed context"), () -> fail("closed mutation")));
        assertThrows(IllegalStateException.class, gate::begin);
    }

    @Test
    void equalLogicalOwnerKeyDoesNotAcceptAnotherGatesTicket() {
        var gate = new LatestTaskGate("test:page", () -> { });
        var other = new LatestTaskGate("test:page", () -> { });
        var current = gate.begin();
        var foreign = other.begin();
        assertEquals(GuardedOwner.ActionOutcome.STALE_OWNER,
            gate.publish(foreign, () -> fail("foreign context"), () -> fail("foreign mutation")));
        assertFalse(foreign.cancellationRequested());
        assertFalse(current.cancellationRequested());
        assertEquals(new LatestTaskGate.Snapshot(false, true), gate.snapshot());
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, gate.publish(current, () -> true, () -> { }));
    }

    @Test
    void deniedOrThrowingContextRetainsCurrentTicketForRetry() {
        var gate = new LatestTaskGate("test:page", () -> { });
        var ticket = gate.begin();
        assertEquals(GuardedOwner.ActionOutcome.DENIED,
            gate.publish(ticket, () -> false, () -> fail("denied mutation")));
        assertFalse(ticket.cancellationRequested());
        var failure = new IllegalArgumentException("native context failed");
        assertSame(failure, assertThrows(IllegalArgumentException.class,
            () -> gate.publish(ticket, () -> { throw failure; }, () -> fail("context exception mutation"))));
        assertFalse(ticket.cancellationRequested());
        assertEquals(new LatestTaskGate.Snapshot(false, true), gate.snapshot());
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, gate.publish(ticket, () -> true, () -> { }));
    }

    @Test
    void mutationFailureConsumesTicketBeforeCallbackAndPreservesFatalIdentity() {
        var gate = new LatestTaskGate("test:page", () -> { });
        var ticket = gate.begin();
        var failure = new AssertionError("partially applied consumer mutation");
        assertSame(failure, assertThrows(AssertionError.class, () -> gate.publish(ticket, () -> true, () -> {
            assertTrue(ticket.cancellationRequested());
            assertEquals(new LatestTaskGate.Snapshot(false, false), gate.snapshot());
            throw failure;
        })));
        assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            gate.publish(ticket, () -> fail("consumed context"), () -> fail("consumed mutation")));
        var replacement = gate.begin();
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, gate.publish(replacement, () -> true, () -> { }));
    }

    @Test
    void threadCheckPrecedesCancellationAndPublicationIncludingAfterClose() {
        var allowed = new AtomicBoolean(true);
        Runnable check = () -> { if (!allowed.get()) throw new IllegalStateException("wrong thread"); };
        var gate = new LatestTaskGate("test:page", check);
        var ticket = gate.begin();
        allowed.set(false);
        assertThrows(IllegalStateException.class, gate::begin);
        assertThrows(IllegalStateException.class, gate::cancel);
        assertThrows(IllegalStateException.class, gate::close);
        assertThrows(IllegalStateException.class, gate::snapshot);
        assertThrows(IllegalStateException.class,
            () -> gate.publish(ticket, () -> fail("wrong-thread context"), () -> fail("wrong-thread mutation")));
        assertFalse(ticket.cancellationRequested());
        allowed.set(true);
        assertEquals(new LatestTaskGate.Snapshot(false, true), gate.snapshot());
        gate.close();
        assertTrue(ticket.cancellationRequested());
        allowed.set(false);
        assertThrows(IllegalStateException.class, gate::close);
        assertThrows(IllegalStateException.class, gate::cancel);
    }

    @Test
    void workerMayReadOnlyTheCooperativeCancellationProbe() throws InterruptedException {
        Thread ownerThread = Thread.currentThread();
        var gate = new LatestTaskGate("test:page", () -> {
            if (Thread.currentThread() != ownerThread) throw new IllegalStateException("wrong thread");
        });
        var ticket = gate.begin();
        gate.cancel();
        var observed = new AtomicBoolean();
        var failure = new AtomicReference<Throwable>();
        Thread worker = Thread.ofPlatform().unstarted(() -> {
            try {
                observed.set(ticket.cancellationRequested());
                assertThrows(IllegalStateException.class, gate::begin);
                assertThrows(IllegalStateException.class,
                    () -> gate.publish(ticket, () -> fail("worker context"), () -> fail("worker mutation")));
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        worker.start();
        worker.join();
        assertNull(failure.get());
        assertTrue(observed.get());
    }

    @Test
    void reentrantContextOrMutationCannotCancelReplaceOrCloseTheGate() {
        var gate = new LatestTaskGate("test:page", () -> { });
        var ticket = gate.begin();
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, gate.publish(ticket, () -> {
            assertThrows(IllegalStateException.class, gate::begin);
            assertThrows(IllegalStateException.class, gate::cancel);
            assertThrows(IllegalStateException.class, gate::close);
            assertFalse(ticket.cancellationRequested());
            return true;
        }, () -> {
            assertThrows(IllegalStateException.class, gate::begin);
            assertThrows(IllegalStateException.class, gate::cancel);
            assertThrows(IllegalStateException.class, gate::close);
            assertThrows(IllegalStateException.class,
                () -> gate.publish(ticket, () -> true, () -> fail("nested mutation")));
        }));
        assertEquals(new LatestTaskGate.Snapshot(false, false), gate.snapshot());
        gate.close();
    }

    @Test
    void callerRetainsResultOwnershipAcrossRejectedOrThrowingPublication() throws Exception {
        var gate = new LatestTaskGate("test:page", () -> { });
        var stale = gate.begin();
        gate.begin();
        var releases = new AtomicInteger();
        AutoCloseable result = releases::incrementAndGet;
        assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            gate.publish(stale, () -> true, () -> fail("stale mutation")));
        assertEquals(0, releases.get());
        result.close();
        assertEquals(1, releases.get());
    }

    @Test
    void rejectsInvalidArgumentsWithoutConsumingPendingRequest() {
        assertThrows(NullPointerException.class, () -> new LatestTaskGate("test:page", null));
        assertThrows(IllegalArgumentException.class, () -> new LatestTaskGate("unqualified", () -> { }));
        var gate = new LatestTaskGate("test:page", () -> { });
        var ticket = gate.begin();
        assertThrows(NullPointerException.class, () -> gate.publish(null, () -> true, () -> { }));
        assertThrows(NullPointerException.class, () -> gate.publish(ticket, null, () -> { }));
        assertThrows(NullPointerException.class, () -> gate.publish(ticket, () -> true, null));
        assertFalse(ticket.cancellationRequested());
        assertThrows(IllegalArgumentException.class, () -> new LatestTaskGate.Snapshot(true, true));
    }
}
