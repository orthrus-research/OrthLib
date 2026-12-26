package dev.orthlib.api.render;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The declared rules at one generation, immutable and in key order. A registry publishes a new snapshot with a greater
 * generation at every declaration and retirement, so a reader compares generations to see a change and keeps a
 * snapshot whole however the registry changes afterwards. Entries may have been retired since; their handles say so.
 *
 * @param <R> the rule's type
 */
public record RuleSnapshot<R>(long generation, List<DeclaredRule<R>> rules) {

    /** @throws IllegalArgumentException if the generation is negative or the rules are not in key order */
    public RuleSnapshot {
        if (generation < 0) {
            throw new IllegalArgumentException("A snapshot's generation is at least 0");
        }
        rules = List.copyOf(rules);
        for (int i = 1; i < rules.size(); i++) {
            if (rules.get(i - 1).key().compareTo(rules.get(i).key()) >= 0) {
                throw new IllegalArgumentException("Snapshot entries are in strictly ascending key order");
            }
        }
    }

    /** The rule declared under {@code key}, or {@code null}. Any thread; logarithmic time. */
    public @Nullable DeclaredRule<R> get(RenderKey key) {
        Objects.requireNonNull(key);
        int low = 0;
        int high = rules.size() - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            DeclaredRule<R> entry = rules.get(middle);
            int order = entry.key().compareTo(key);
            if (order == 0) return entry;
            if (order < 0) low = middle + 1;
            else high = middle - 1;
        }
        return null;
    }
}
