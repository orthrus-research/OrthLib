package dev.orthlib.api.render;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The namespaced name of a declared layer, a bloom kind or a rule, such as {@code gregtech:bloom}: a lowercase
 * namespace and path, at most 128 characters. Keys order every snapshot, so registration order never changes one.
 * Layers, bloom kinds and rules are named separately; entries of different sorts may share a key.
 */
public record RenderKey(String key) implements Comparable<RenderKey> {

    private static final int MAX_KEY_LENGTH = 128;

    private static final Pattern FORM = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * @throws IllegalArgumentException if the key is longer than 128 characters or is not {@code namespace:path} in
     *     lowercase letters, digits and {@code _ . -} (and {@code /} in the path)
     */
    public RenderKey {
        Objects.requireNonNull(key);
        if (key.length() > MAX_KEY_LENGTH) {
            throw new IllegalArgumentException("A render key is at most " + MAX_KEY_LENGTH + " characters");
        }
        if (!FORM.matcher(key).matches()) {
            throw new IllegalArgumentException("Expected a namespaced render key (namespace:path): " + key);
        }
    }

    @Override
    public int compareTo(RenderKey other) {
        return key.compareTo(other.key);
    }
}
