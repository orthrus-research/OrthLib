package dev.orthlib.api.presentation;

import java.util.List;
import java.util.Objects;

/** A bridge's independently declared visual slots; contains no optional mod classes. */
public record VisualModule(String id,
    String description,
    String nativeContract,
    List<VisualSlot> slots,
    List<StyleToken> styles
) {

    /** Retains the initial image-only API constructor. */
    public VisualModule(String id, String description, String nativeContract, List<VisualSlot> slots) {
        this(id, description, nativeContract, slots, List.of());
    }

    public VisualModule {
        VisualSlot.requireId(id);
        Objects.requireNonNull(description);
        Objects.requireNonNull(nativeContract);
        if (description.isBlank() || nativeContract.isBlank()) {
            throw new IllegalArgumentException("Module contract description required");
        }
        slots = List.copyOf(slots);
        styles = List.copyOf(styles);
        if (slots.isEmpty() && styles.isEmpty()) {
            throw new IllegalArgumentException("Empty visual module: " + id);
        }
    }

}
