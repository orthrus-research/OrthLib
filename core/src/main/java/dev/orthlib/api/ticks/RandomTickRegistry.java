package dev.orthlib.api.ticks;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The participants of one owner type. Registration publishes a new immutable snapshot ordered by key, so
 * registration order never changes outcomes and a pass keeps the snapshot it opened with.
 */
public final class RandomTickRegistry<W, S> {

    private volatile List<RandomTickParticipant<W, S>> snapshot = List.of();

    /** Adds a participant; a key already registered is an error. */
    public synchronized Registration register(RandomTickParticipant<W, S> participant) {
        Objects.requireNonNull(participant);
        var next = new ArrayList<RandomTickParticipant<W, S>>(snapshot.size() + 1);
        boolean placed = false;
        for (var present : snapshot) {
            int order = participant.key().compareTo(present.key());
            if (order == 0) throw new IllegalArgumentException("Participant key already registered: " + participant.key().key());
            if (!placed && order < 0) {
                next.add(participant);
                placed = true;
            }
            next.add(present);
        }
        if (!placed) next.add(participant);
        snapshot = List.copyOf(next);
        return new Registration(participant);
    }

    public List<RandomTickParticipant<W, S>> snapshot() {
        return snapshot;
    }

    public boolean isEmpty() {
        return snapshot.isEmpty();
    }

    private synchronized void remove(RandomTickParticipant<W, S> participant) {
        var next = new ArrayList<>(snapshot);
        // Identity, so a lease never removes another participant that reused its key.
        next.removeIf(present -> present == participant);
        snapshot = List.copyOf(next);
    }

    /** A registration's lease. Closing it removes exactly that participant; closing twice does nothing. */
    public final class Registration implements AutoCloseable {
        private final RandomTickParticipant<W, S> participant;
        private boolean closed;

        private Registration(RandomTickParticipant<W, S> participant) {
            this.participant = participant;
        }

        public RandomTickParticipant<W, S> participant() {
            return participant;
        }

        @Override
        public void close() {
            synchronized (RandomTickRegistry.this) {
                if (closed) return;
                closed = true;
                remove(participant);
            }
        }
    }
}
