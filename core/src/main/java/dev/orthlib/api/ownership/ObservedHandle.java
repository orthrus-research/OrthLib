package dev.orthlib.api.ownership;

import java.util.Objects;

/** Immutable observation data, not a lease, permission token, or reference to a native object. */
public record ObservedHandle(OwnerIdentity owner, long revision) {

    public ObservedHandle {
        Objects.requireNonNull(owner);
        if (revision < 0) {
            throw new IllegalArgumentException("Negative observation revision");
        }
    }
}
