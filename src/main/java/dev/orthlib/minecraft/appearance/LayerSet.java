package dev.orthlib.minecraft.appearance;

import dev.orthlib.api.render.DeclaredLayer;
import java.util.List;
import java.util.Objects;
import net.minecraft.util.BlockRenderLayer;

/**
 * Layers a block may draw in, which it can only narrow ({@link LayersByPosition}). A provider makes one and reuses it;
 * one thread uses it at a time. Added in render interface 1.2.
 */
public final class LayerSet {

    // The game layers' bits, by ordinal, are the low half; the declared layers' are the high half.
    private static final int HALF = 32;

    long bits;
    private final DeclaredLayer<?>[] declared;

    /**
     * For providers.
     *
     * @param declared the declared layers the provider draws; layer {@code i} is bit {@code 32 + i}
     * @throws IllegalArgumentException for more than 32 layers
     */
    public LayerSet(List<? extends DeclaredLayer<?>> declared) {
        this.declared = declared.toArray(DeclaredLayer<?>[]::new);
        if (this.declared.length > HALF) {
            throw new IllegalArgumentException("A layer set holds at most 32 declared layers, not " + this.declared.length);
        }
        for (var layer : this.declared) Objects.requireNonNull(layer);
    }

    public boolean has(BlockRenderLayer layer) {
        return (bits & bit(layer)) != 0;
    }

    /** By identity; false for a handle the provider does not know, such as a retired one. */
    public boolean has(DeclaredLayer<?> layer) {
        return (bits & bit(layer)) != 0;
    }

    /** Removes a layer; nothing happens if it is not in the set. */
    public void remove(BlockRenderLayer layer) {
        bits &= ~bit(layer);
    }

    /** Removes a layer; nothing happens if it is not in the set. */
    public void remove(DeclaredLayer<?> layer) {
        bits &= ~bit(layer);
    }

    private static long bit(BlockRenderLayer layer) {
        return 1L << layer.ordinal();
    }

    private long bit(DeclaredLayer<?> layer) {
        Objects.requireNonNull(layer);
        for (int i = 0; i < declared.length; i++) {
            if (declared[i] == layer) return 1L << (HALF + i);
        }
        return 0;
    }
}
