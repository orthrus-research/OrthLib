package dev.orthlib.api.diagnostics;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Thread-confined first-failure capture. The caller explicitly decides whether to publish a
 * returned status or record an inner result in its parent attempt. No callbacks are retained.
 */
public final class StatusCapture {

    public static final int MAX_DEPTH = 32;
    private final Runnable requireThread;
    private @Nullable Frame frame;
    private int depth;

    public StatusCapture(Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
    }

    public StatusSnapshot capture(BooleanSupplier operation, StatusSnapshot fallback) {
        requireThread.run();
        Objects.requireNonNull(operation);
        Objects.requireNonNull(fallback);
        if (fallback.isEmpty()) throw new IllegalArgumentException("Capture fallback must be nonempty");
        if (depth >= MAX_DEPTH) throw new IllegalStateException("Status capture nesting limit");
        Frame parent = frame;
        Frame attempt = new Frame();
        frame = attempt;
        depth++;
        try {
            if (operation.getAsBoolean()) return StatusSnapshot.EMPTY;
            return attempt.status.isEmpty() ? fallback : attempt.status;
        } finally {
            frame = parent;
            depth--;
        }
    }

    /** Returns false outside an attempt, for an empty status, or after its first failure. */
    public boolean record(StatusSnapshot status) {
        requireThread.run();
        Objects.requireNonNull(status);
        Frame attempt = frame;
        if (attempt == null || status.isEmpty() || !attempt.status.isEmpty()) return false;
        attempt.status = status;
        return true;
    }

    /** Passive read of the current attempt. It never invokes an evaluator or publishes state. */
    public StatusSnapshot current() {
        requireThread.run();
        return frame == null ? StatusSnapshot.EMPTY : frame.status;
    }

    private static final class Frame {

        private StatusSnapshot status = StatusSnapshot.EMPTY;
    }
}
