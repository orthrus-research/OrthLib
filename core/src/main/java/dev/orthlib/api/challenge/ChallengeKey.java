package dev.orthlib.api.challenge;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The namespaced name of a challenge, such as {@code orthlib:air} or {@code somemod:radiation}: a lowercase namespace
 * and path, at most 128 characters. A challenge has one unit for good, which whoever introduces the key states. Sources
 * and answers have names of their own, apart from the challenges they concern.
 */
public record ChallengeKey(String key) implements Comparable<ChallengeKey> {

    private static final int MAX_KEY_LENGTH = 128;

    private static final Pattern FORM = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * @throws IllegalArgumentException if the key is longer than 128 characters or is not {@code namespace:path} in
     *     lowercase letters, digits and {@code _ . -} (and {@code /} in the path)
     */
    public ChallengeKey {
        Objects.requireNonNull(key);
        if (key.length() > MAX_KEY_LENGTH || !FORM.matcher(key).matches()) {
            throw new IllegalArgumentException("Expected a bounded namespaced challenge key (namespace:path): " + key);
        }
    }

    @Override
    public int compareTo(ChallengeKey other) {
        return key.compareTo(other.key);
    }
}
