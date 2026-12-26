package dev.orthlib.api.challenge;

import dev.orthlib.api.ticks.ParticipantKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Sources or answers, each under a namespaced name of its own, such as {@code somemod:mask}: not the name of the
 * challenge it concerns, since a challenge can have several sources and many answers. Registration publishes a new
 * immutable snapshot ordered by name, so registration order never changes outcomes. Register and close on any thread;
 * a step takes one snapshot when it starts, so a change made during a step takes effect on the next.
 *
 * @param <E> what is registered
 */
public final class ChallengeRegistry<E> {

    /** One registered entry and its name. */
    public record Entry<E>(ParticipantKey name, E value) {

        public Entry {
            Objects.requireNonNull(name);
            Objects.requireNonNull(value);
        }
    }

    private volatile List<Entry<E>> snapshot = List.of();

    /**
     * Adds an entry.
     *
     * @throws IllegalArgumentException if the name is already registered
     */
    public synchronized Registration register(ParticipantKey name, E value) {
        var entry = new Entry<>(name, value);
        var next = new ArrayList<>(snapshot);
        int at = 0;
        while (at < next.size() && next.get(at).name().compareTo(name) < 0) at++;
        if (at < next.size() && next.get(at).name().equals(name)) {
            throw new IllegalArgumentException("Challenge entry name already registered: " + name.key());
        }
        next.add(at, entry);
        snapshot = List.copyOf(next);
        return new Registration(entry);
    }

    /** The entries in name order; an immutable list that later changes leave as it is. Any thread; constant time. */
    public List<Entry<E>> snapshot() {
        return snapshot;
    }

    private synchronized void remove(Entry<E> entry) {
        var next = new ArrayList<>(snapshot);
        // Identity, so a closed lease never removes a later entry that reused its name.
        next.removeIf(present -> present == entry);
        snapshot = List.copyOf(next);
    }

    /** A registration's lease. Closing it removes exactly that entry; closing twice does nothing. */
    public final class Registration implements AutoCloseable {
        private final Entry<E> entry;

        private Registration(Entry<E> entry) {
            this.entry = entry;
        }

        @Override
        public void close() {
            remove(entry);
        }
    }
}
