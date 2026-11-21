package dev.orthlib.api.render;

import java.util.Objects;

/**
 * How a contribution's vertices are laid out, what they form and how they blend. The provider begins a buffer in
 * this layout and primitive before the contribution's source writes into it.
 */
public record ContributionShape(VertexLayout layout, Primitive primitive, Blend blend) {

    public ContributionShape {
        Objects.requireNonNull(layout);
        Objects.requireNonNull(primitive);
        Objects.requireNonNull(blend);
    }
}
