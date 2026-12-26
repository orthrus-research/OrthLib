package dev.orthlib.api.presentation;

import java.util.Objects;
import java.util.Set;

/**
 * Typed presentation value. FACE values are logical names explicitly approved by the consumer,
 * not font paths to load. A token never grants drawing, resource-loading or input authority.
 */
public record StyleToken(String id, Kind kind, Set<String> allowedFaces) {

    /** Color tokens need no face policy. FACE tokens require the explicit three-argument constructor. */
    public StyleToken(String id, Kind kind) {
        this(id, kind, Set.of());
    }

    public StyleToken {
        VisualSlot.requireId(id);
        Objects.requireNonNull(kind);
        allowedFaces = Set.copyOf(allowedFaces);
        if (kind == Kind.COLOR && !allowedFaces.isEmpty()) {
            throw new IllegalArgumentException("Color tokens cannot authorize font faces");
        }
        if (kind == Kind.FACE && allowedFaces.isEmpty()) {
            throw new IllegalArgumentException("FACE tokens require explicitly approved faces");
        }
        for (String face : allowedFaces) {
            if (!face.equals("native")) {
                VisualSlot.requireId(face);
            }
        }
    }

    /** Explicit RGB or ARGB; six digits imply opaque. */
    public static int color(String value) {
        if (value == null || !value.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) {
            throw new IllegalArgumentException("RGB/ARGB color required: " + value);
        }
        long bits = Long.parseLong(value.substring(1), 16);
        return (int) (value.length() == 7 ? 0xFF000000L | bits : bits);
    }

    public String validate(String value) {
        Objects.requireNonNull(value);
        if (kind == Kind.COLOR) {
            color(value);
        } else if (!allowedFaces.contains(value)) {
            throw new IllegalArgumentException("Unapproved font face: " + value);
        }
        return value;
    }

    public enum Kind {

        COLOR,
        FACE

    }

}
