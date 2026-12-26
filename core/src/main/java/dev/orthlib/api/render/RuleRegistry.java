package dev.orthlib.api.render;

import java.util.List;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The declared rules of one kind, such as connection rules, kept apart from {@link RenderRegistry}'s layers and kinds.
 *
 * <p>This is OrthLib's own machinery: public only because its packages need it, outside the frozen interface and not
 * part of the interface mods build against.
 *
 * <p><b>Threads.</b> Declaring and closing a lease first run the {@code requireThread} check the registry was built
 * with, so a call on another thread is refused before anything changes. Changes take a short internal lock that
 * readers never take. {@link #snapshot()} and the limit are read on any thread.
 *
 * <p><b>Admission.</b> A null or a key already live throws before any change. A full limit is not misuse: the call
 * returns {@link Admission.Exhausted} and changes nothing. Retired entries do not count.
 *
 * <p><b>Snapshots.</b> Each declaration and retirement publishes one new immutable {@link RuleSnapshot} with the next
 * generation, in key order.
 *
 * @param <R> the rule's type
 */
public final class RuleRegistry<R> {

    private static final int MAX_RULES = 256;

    private final Runnable requireThread;
    private final Object lock = new Object();

    // Live entries, guarded by lock.
    private final TreeMap<RenderKey, DeclaredRule<R>> rules = new TreeMap<>();
    private long generation;

    private volatile RuleSnapshot<R> snapshot = new RuleSnapshot<>(0, List.of());

    /**
     * @param requireThread throws, typically {@link IllegalStateException}, unless called on the thread that owns
     *     this registry
     */
    public RuleRegistry(Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
    }

    /** At most this many rules are live: 256. */
    public int maxRules() {
        return MAX_RULES;
    }

    /**
     * Declares a rule; the admitted handle is its lease.
     *
     * @throws IllegalArgumentException if a live rule has the key
     */
    public Admission<DeclaredRule<R>> declare(RenderKey key, R rule) {
        requireThread.run();
        Objects.requireNonNull(key);
        Objects.requireNonNull(rule);
        synchronized (lock) {
            if (rules.containsKey(key)) {
                throw new IllegalArgumentException("A live rule already has the key " + key.key());
            }
            if (rules.size() >= MAX_RULES) return new Admission.Exhausted<>(MAX_RULES);
            var declared = new DeclaredRule<>(this, key, rule);
            rules.put(key, declared);
            publish();
            return new Admission.Admitted<>(declared);
        }
    }

    /** The current snapshot. Any thread; constant time. */
    public RuleSnapshot<R> snapshot() {
        return snapshot;
    }

    void retire(DeclaredRule<R> declared) {
        requireThread.run();
        synchronized (lock) {
            if (!declared.isLive()) return;
            rules.remove(declared.key(), declared);
            declared.retired();
            publish();
        }
    }

    /** Under lock. */
    private void publish() {
        generation++;
        snapshot = new RuleSnapshot<>(generation, List.copyOf(rules.values()));
    }
}
