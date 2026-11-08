package dev.orthlib.client.mesh;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * An explicit host admission boundary, not an observer of Minecraft's global rebuild state.
 * The host captures actual request/world/atlas identities and supplies their current state.
 * A null current state means that the world is unavailable or retired.
 */
public final class MeshCapture {
    public record Identity(Object request, Object world, Object atlas) {
        public Identity {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(world, "world");
            Objects.requireNonNull(atlas, "atlas");
        }
    }

    private final Identity captured;
    private final Runnable requireThread;
    private final Supplier<Identity> current;
    private boolean readingCurrent;
    private boolean emitting;

    public MeshCapture(Identity captured, Runnable requireThread, Supplier<Identity> current) {
        this.captured = Objects.requireNonNull(captured);
        this.requireThread = Objects.requireNonNull(requireThread);
        this.current = Objects.requireNonNull(current);
    }

    public Identity captured() { return captured; }

    MeshFailure assess() {
        // A wrong thread cannot query or change native ownership through the supplied callback.
        requireThread.run();
        if (readingCurrent) throw new IllegalStateException("Reentrant mesh admission callback");
        readingCurrent = true;
        try {
            Identity now = current.get();
            if (now == null || now.world() != captured.world()) return MeshFailure.WORLD_CHANGED;
            if (now.atlas() != captured.atlas()) return MeshFailure.ATLAS_CHANGED;
            if (now.request() != captured.request()) return MeshFailure.REQUEST_CHANGED;
            return null;
        } finally {
            readingCurrent = false;
        }
    }

    void enterEmission() {
        requireThread.run();
        if (emitting) throw new IllegalStateException("Reentrant emission for one captured request");
        emitting = true;
    }

    void leaveEmission() { emitting = false; }
}
