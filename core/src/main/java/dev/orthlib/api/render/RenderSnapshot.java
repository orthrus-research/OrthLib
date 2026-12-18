package dev.orthlib.api.render;

import java.util.List;
import java.util.function.Function;

/**
 * The registry's declarations at one generation. The lists are immutable: layers and kinds in key order,
 * contributions in registration order. A registry publishes a new snapshot with a greater generation at every
 * declaration, definition, contribution and retirement, so a reader compares generations to see a change and keeps
 * a snapshot whole however the registry changes afterwards. Entries may have been retired since; their handles say
 * so.
 */
public record RenderSnapshot<S, C>(long generation, List<DeclaredLayer<S>> layers, List<BloomKind> kinds,
        List<Contribution<C>> contributions) {

    /** @throws IllegalArgumentException if the generation is negative or layers or kinds are not in key order */
    public RenderSnapshot {
        if (generation < 0) {
            throw new IllegalArgumentException("A snapshot's generation is at least 0");
        }
        layers = List.copyOf(layers);
        kinds = List.copyOf(kinds);
        contributions = List.copyOf(contributions);
        requireKeyOrder(layers, layer -> layer.definition().key());
        requireKeyOrder(kinds, kind -> kind.definition().key());
    }

    private static <T> void requireKeyOrder(List<T> entries, Function<T, RenderKey> key) {
        for (int i = 1; i < entries.size(); i++) {
            if (key.apply(entries.get(i - 1)).compareTo(key.apply(entries.get(i))) >= 0) {
                throw new IllegalArgumentException("Snapshot entries are in strictly ascending key order");
            }
        }
    }
}
