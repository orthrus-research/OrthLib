package dev.orthlib.api.render;

import java.util.Objects;
import java.util.Set;

/**
 * What a provider states about itself: a name for diagnostics, the interface version it was built against and its
 * capabilities. The capability set is copied into an unmodifiable set.
 *
 * @param name not blank, at most 64 characters
 */
public record ProviderInfo(String name, InterfaceVersion version, Set<RenderCapability> capabilities) {

    private static final int MAX_NAME_LENGTH = 64;

    /**
     * @throws IllegalArgumentException if the name is blank or longer than 64 characters
     * @throws NullPointerException if a component or a capability is null
     */
    public ProviderInfo {
        Objects.requireNonNull(name);
        Objects.requireNonNull(version);
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("A provider name is not blank and at most " + MAX_NAME_LENGTH + " characters");
        }
        capabilities = Set.copyOf(capabilities);
    }
}
