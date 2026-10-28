package dev.orthlib.api.scheduling;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Coalesces caller notifications and bounded retry delays on one guarded thread.
 * The caller supplies clock units, callback cadence, admission and any safety wake.
 * This object is transient and is initially awake.
 */
public final class WakeGate {

    public enum Outcome { CONTINUE, RETRY_LATER, AWAIT_WAKE }

    private final long retryInterval;
    private final Runnable requireThread;
    private boolean wake = true;
    private boolean retry;
    private long retryStart;
    private @Nullable Attempt active;

    public WakeGate(long retryInterval, Runnable requireThread) {
        if (retryInterval <= 0) throw new IllegalArgumentException("retryInterval must be positive");
        this.retryInterval = retryInterval;
        this.requireThread = Objects.requireNonNull(requireThread, "requireThread");
    }

    public void requestWake() {
        requireThread.run();
        wake = true;
    }

    /** A pure probe. A clock before the attempt anchor or an overflowing elapsed interval is due. */
    public boolean isDue(long now) {
        requireThread.run();
        return due(now);
    }

    private boolean due(long now) {
        if (active != null) return false;
        if (wake) return true;
        if (!retry) return false;
        long elapsed = now - retryStart;
        return now < retryStart || elapsed < 0 || elapsed >= retryInterval;
    }

    /** Consumes only notifications already present at this actual entry. */
    public Attempt beginAttempt(long now) {
        requireThread.run();
        if (!due(now)) throw new IllegalStateException("gate is not due or has an active attempt");
        var attempt = new Attempt(now);
        wake = false;
        active = attempt;
        return attempt;
    }

    /** Close in a finally block or try-with-resources; an incomplete attempt wakes again. */
    public final class Attempt implements AutoCloseable {

        private final long startedAt;
        private boolean finished;

        private Attempt(long startedAt) {
            this.startedAt = startedAt;
        }

        public void complete(Outcome outcome) {
            requireThread.run();
            Objects.requireNonNull(outcome, "outcome");
            if (finished || active != this) throw new IllegalStateException("attempt is finished");
            retry = outcome == Outcome.RETRY_LATER;
            retryStart = startedAt;
            if (outcome == Outcome.CONTINUE) wake = true;
            // Never acknowledge a notification raised after beginAttempt.
            finished = true;
            active = null;
        }

        @Override
        public void close() {
            requireThread.run();
            if (finished) return;
            if (active != this) throw new IllegalStateException("attempt is not active");
            wake = true;
            retry = false;
            finished = true;
            active = null;
        }
    }
}
