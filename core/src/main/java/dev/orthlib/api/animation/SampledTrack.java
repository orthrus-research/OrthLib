package dev.orthlib.api.animation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.DoubleUnaryOperator;

/**
 * Structurally immutable property track in caller-defined time units. Values and
 * interpolation results must be immutable; supplied functions must be pure.
 * Sampling retains no playback state and invokes no lifecycle/event callbacks.
 * Equal-time keys are all retained, in input order, and form a step: at and after
 * a duplicated time the value is the last duplicate's, while just before it the track
 * interpolates toward the first duplicate's value using the first duplicate's curve
 * (later duplicates' curves are ignored). Before the track the first key's value is
 * held, after it the last key's. Samples outside the track hold its endpoints; non-finite times and progress outside [0, 1] are rejected.
 */
public final class SampledTrack<T> {
    private final List<Key<T>> keys;
    private final Interpolator<T> interpolator;

    private static final DoubleUnaryOperator LINEAR = t -> t;

    /**
     * Progress belongs to the incoming segment. Exact key times return that key's value.
     * The first key's progress curve is never evaluated and has no effect.
     * Equality is component-wise; functions have no value equality, so {@code progress}
     * compares by identity. Keys built with the two-argument constructor share one
     * linear curve and are equal when time and value are equal; keys with caller-supplied
     * curves are equal only if they share the same curve instance.
     */
    public record Key<T>(double time, T value, DoubleUnaryOperator progress) {
        public Key {
            if (!Double.isFinite(time)) throw new IllegalArgumentException("Non-finite key time");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(progress, "progress");
        }

        public Key(double time, T value) { this(time, value, LINEAR); }
    }

    @FunctionalInterface
    public interface Interpolator<T> {
        T interpolate(T from, T to, double progress);
    }

    public SampledTrack(List<Key<T>> keys, Interpolator<T> interpolator) {
        Objects.requireNonNull(keys, "keys");
        this.interpolator = Objects.requireNonNull(interpolator, "interpolator");
        if (keys.isEmpty()) throw new IllegalArgumentException("Track needs a key");
        var copy = new ArrayList<Key<T>>(keys.size());
        for (var key : keys) {
            Objects.requireNonNull(key, "key");
            if (!copy.isEmpty()) {
                var previous = copy.getLast();
                if (key.time() < previous.time()) throw new IllegalArgumentException("Unordered keys");
            }
            copy.add(key);
        }
        if (!Double.isFinite(copy.getLast().time() - copy.getFirst().time())) {
            throw new IllegalArgumentException("Track time span overflows");
        }
        this.keys = List.copyOf(copy);
    }

    public List<Key<T>> keys() { return keys; }

    public T sample(double time) {
        if (!Double.isFinite(time)) throw new IllegalArgumentException("Non-finite sample time");
        if (time < keys.getFirst().time()) return keys.getFirst().value();
        if (time >= keys.getLast().time()) return keys.getLast().value();
        int low = 0, high = keys.size();
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (keys.get(mid).time() <= time) low = mid + 1; else high = mid;
        }
        // low is the first key with time > t: keys[low] is the first duplicate at its time,
        // keys[low-1] the last key at or before t.
        var from = keys.get(low - 1);
        if (time == from.time()) return from.value();
        var to = keys.get(low);
        double fraction = (time - from.time()) / (to.time() - from.time());
        double progress = to.progress().applyAsDouble(fraction);
        if (!Double.isFinite(progress) || progress < 0 || progress > 1) {
            throw new IllegalArgumentException("Progress must be finite and within [0, 1]");
        }
        return Objects.requireNonNull(interpolator.interpolate(from.value(), to.value(), progress), "sample");
    }
}
