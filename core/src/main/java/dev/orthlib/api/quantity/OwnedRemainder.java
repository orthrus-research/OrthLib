package dev.orthlib.api.quantity;

import java.util.Objects;
import java.util.function.ToLongFunction;

/** Tracks an owned remainder without assuming that external sinks are transactional. */
public final class OwnedRemainder<K> {
    public enum State { READY, COMPLETE, UNCERTAIN }
    public enum Cause { NONE, SINK_EXCEPTION, INVALID_ACCEPTANCE, REENTRANT, FATAL_ERROR }
    /** UNCERTAIN amounts are last-known quantities, not evidence that all remain owned. */
    public record Snapshot<K>(Quantity<K> lastKnown, State state, Cause cause) {}

    private final Runnable requireThread;
    private Quantity<K> remaining;
    private State state;
    private Cause cause = Cause.NONE;
    private boolean offering;

    public OwnedRemainder(Runnable requireThread, Quantity<K> initial) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
        remaining = Objects.requireNonNull(initial);
        state = initial.amount() == 0 ? State.COMPLETE : State.READY;
    }

    public Snapshot<K> snapshot() {
        requireThread.run();
        return new Snapshot<>(remaining, state, cause);
    }

    /** Sink returns the amount actually accepted; zero refuses the offer. */
    public Snapshot<K> offer(ToLongFunction<Quantity<K>> sink) {
        requireThread.run();
        rejectReentry();
        Objects.requireNonNull(sink);
        if (state == State.UNCERTAIN) throw new IllegalStateException("Reconcile uncertain ownership before retry");
        if (state == State.COMPLETE) return snapshot();
        offering = true;
        try {
            long accepted = sink.applyAsLong(remaining);
            if (state != State.UNCERTAIN) {
                if (accepted < 0 || accepted > remaining.amount()) uncertain(Cause.INVALID_ACCEPTANCE);
                else {
                    remaining = remaining.remainder(accepted);
                    state = remaining.amount() == 0 ? State.COMPLETE : State.READY;
                }
            }
        } catch (RuntimeException failure) {
            if (state != State.UNCERTAIN) uncertain(Cause.SINK_EXCEPTION);
        } catch (Error failure) {
            if (state != State.UNCERTAIN) uncertain(Cause.FATAL_ERROR);
            throw failure;
        } finally {
            offering = false;
        }
        return snapshot();
    }

    /** Consumer must first establish the actual owned remainder using its authoritative state. */
    public Snapshot<K> reconcile(long actualRemaining) {
        requireThread.run();
        rejectReentry();
        if (state != State.UNCERTAIN) throw new IllegalStateException("Ownership is already certain");
        if (actualRemaining < 0 || actualRemaining > remaining.amount())
            throw new IllegalArgumentException("Reconciliation exceeds the uncertain offer");
        remaining = new Quantity<>(remaining.key(), actualRemaining);
        state = actualRemaining == 0 ? State.COMPLETE : State.READY;
        cause = Cause.NONE;
        return snapshot();
    }

    private void rejectReentry() {
        if (offering) {
            uncertain(Cause.REENTRANT);
            throw new IllegalStateException("Reentrant settlement");
        }
    }
    private void uncertain(Cause why) { state = State.UNCERTAIN; cause = why; }
}
