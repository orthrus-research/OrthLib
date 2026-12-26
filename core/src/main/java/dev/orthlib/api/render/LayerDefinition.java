package dev.orthlib.api.render;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A declared layer: its key, its role, the game layer it falls back to, and, for an emissive layer only, the key of
 * the bloom kind its glow belongs to. That kind must be live when the layer is declared, and cannot be retired while
 * the layer is live.
 *
 * @param bloomKind the bloom kind's key: present exactly when {@code role} is {@link LayerRole#EMISSIVE}
 */
public record LayerDefinition(RenderKey key, LayerRole role, GameLayer fallback, @Nullable RenderKey bloomKind) {

    /** @throws IllegalArgumentException if an emissive layer names no bloom kind or a plain layer names one */
    public LayerDefinition {
        Objects.requireNonNull(key);
        Objects.requireNonNull(role);
        Objects.requireNonNull(fallback);
        if (role == LayerRole.EMISSIVE && bloomKind == null) {
            throw new IllegalArgumentException("An emissive layer names its bloom kind: " + key.key());
        }
        if (role != LayerRole.EMISSIVE && bloomKind != null) {
            throw new IllegalArgumentException("Only an emissive layer names a bloom kind: " + key.key());
        }
    }
}
