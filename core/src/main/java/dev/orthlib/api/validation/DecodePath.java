package dev.orthlib.api.validation;

import java.util.Objects;

/** An immutable diagnostic path. Rendering is bounded even for attacker-controlled keys. */
public final class DecodePath {

    public static final int MAX_CHARACTERS = 512;
    public static final DecodePath ROOT = new DecodePath("$");
    private final String display;

    private DecodePath(String display) {
        this.display = display;
    }

    public DecodePath field(String key) {
        Objects.requireNonNull(key);
        if (display.endsWith("...")) return this;
        StringBuilder next = new StringBuilder(display).append("['");
        for (int i = 0; i < key.length(); i++) {
            if (next.length() >= MAX_CHARACTERS - 8) return truncated(next);
            char c = key.charAt(i);
            if (c == '\\' || c == '\'') next.append('\\');
            next.append(Character.isISOControl(c) || Character.isSurrogate(c) ? '?' : c);
        }
        next.append("']");
        return next.length() > MAX_CHARACTERS ? truncated(next) : new DecodePath(next.toString());
    }

    public DecodePath index(int index) {
        if (index < 0) throw new IllegalArgumentException("Negative path index");
        if (display.endsWith("...")) return this;
        StringBuilder next = new StringBuilder(display).append('[').append(index).append(']');
        return next.length() > MAX_CHARACTERS ? truncated(next) : new DecodePath(next.toString());
    }

    private static DecodePath truncated(StringBuilder value) {
        value.setLength(Math.min(value.length(), MAX_CHARACTERS - 3));
        return new DecodePath(value.append("...").toString());
    }

    @Override
    public String toString() {
        return display;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DecodePath path && display.equals(path.display);
    }

    @Override
    public int hashCode() {
        return display.hashCode();
    }
}
