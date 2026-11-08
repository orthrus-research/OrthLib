package dev.orthlib.api.scheduling;

import dev.orthlib.api.ownership.GuardedOwner;
import dev.orthlib.api.ownership.ObservedHandle;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Caller-driven admission for the latest background request. The host owns executors, immutable
 * input/result data, queueing and cleanup. Only a ticket's cancellation probe is worker-readable;
 * all gate operations, context checks and publication callbacks run on the injected owner thread.
 */
public final class LatestTaskGate implements AutoCloseable {

    private final GuardedOwner owner;
    private final Runnable requireThread;
    private @Nullable Ticket current;
    private boolean closed;

    public LatestTaskGate(String ownerKey, Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
        owner = new GuardedOwner(ownerKey, requireThread);
    }

    /**
     * Invalidates the previous request before signalling cancellation. Workers may ignore the
     * cooperative signal; their late publication is still rejected. No task is submitted here.
     */
    public Ticket begin() {
        requireThread.run();
        ObservedHandle observation = owner.invalidate();
        Ticket next = new Ticket(observation);
        cancelCurrent();
        current = next;
        return next;
    }

    /** Invalidates pending work. Calling this after close is an owner-thread no-op. */
    public boolean cancel() {
        requireThread.run();
        if (closed) return false;
        owner.invalidate();
        boolean pending = current != null;
        cancelCurrent();
        return pending;
    }

    /**
     * A current, admitted ticket is consumed before mutation, including when mutation throws.
     * Denial or a throwing context check retains it for retry. Rejected callbacks are never invoked.
     * No result ownership transfers to the gate: the caller must release an unused result and must
     * handle an unavailable owner executor. Admission is not an atomic consumer transaction.
     */
    public GuardedOwner.ActionOutcome publish(Ticket ticket, BooleanSupplier contextCheck, Runnable mutation) {
        requireThread.run();
        Objects.requireNonNull(ticket);
        Objects.requireNonNull(contextCheck);
        Objects.requireNonNull(mutation);
        return owner.execute(ticket.observation, contextCheck, () -> {
            if (current != ticket) throw new IllegalStateException("Current task ticket identity mismatch");
            cancelCurrent();
            mutation.run();
        });
    }

    /** Passive bounded state; it never polls a worker or executes a callback. */
    public Snapshot snapshot() {
        requireThread.run();
        return new Snapshot(closed, current != null);
    }

    @Override
    public void close() {
        requireThread.run();
        if (closed) return;
        owner.close();
        cancelCurrent();
        closed = true;
    }

    private void cancelCurrent() {
        if (current != null) {
            current.cancellation.set(true);
            current = null;
        }
    }

    /** Opaque request identity, not an authority token. Only cancellationRequested is thread-safe. */
    public static final class Ticket {

        private final ObservedHandle observation;
        private final AtomicBoolean cancellation = new AtomicBoolean();

        private Ticket(ObservedHandle observation) {
            this.observation = observation;
        }

        public boolean cancellationRequested() {
            return cancellation.get();
        }
    }

    public record Snapshot(boolean closed, boolean pending) {

        public Snapshot {
            if (closed && pending) throw new IllegalArgumentException("Closed task gate cannot be pending");
        }
    }
}
