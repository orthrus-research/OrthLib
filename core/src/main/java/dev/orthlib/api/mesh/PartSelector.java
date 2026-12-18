package dev.orthlib.api.mesh;

import org.jspecify.annotations.Nullable;

/**
 * Chooses the parts a look draws from a key, as a pure function: the same key always gives an equal selection, and
 * nothing but the key is read. It is called on any thread, concurrently, often on chunk-meshing threads, and must not
 * block. A model asks it on every request and keeps what it joins for each distinct selection. To keep requests free
 * of allocation, return selections made beforehand rather than new ones.
 *
 * @param <K> the key's type, as the consumer puts it in the block's extended state
 */
@FunctionalInterface
public interface PartSelector<K> {
    /**
     * @param key the key, or {@code null} where none is given: an item request, or a state without the key; the
     *     consumer's policy answers then
     * @return the parts to draw, never {@code null}
     */
    PartSelection select(@Nullable K key);
}
