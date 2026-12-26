package dev.orthlib.api.ownership;

import java.util.Objects;
import java.util.UUID;

/** A logical key and one lifetime of its owner. Replacements must have a fresh incarnation. */
public record OwnerIdentity(String key, UUID incarnation) {

    public static final int MAX_KEY_LENGTH = 128;

    public OwnerIdentity {
        Objects.requireNonNull(key);
        Objects.requireNonNull(incarnation);
        if (key.length() > MAX_KEY_LENGTH || !key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            throw new IllegalArgumentException("Expected a bounded namespaced owner key");
        }
    }
}
