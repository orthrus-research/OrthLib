package dev.orthlib.client.program;

import org.jspecify.annotations.Nullable;
import java.util.Objects;

/** Optionality concerns linked presence; each active uniform still needs a value on every bind. */
public record UniformSpec(String name, UniformValue.Type type, boolean optional,
                          @Nullable UniformValue defaultValue) {
    public UniformSpec {
        Objects.requireNonNull(name);
        Objects.requireNonNull(type);
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]{0,127}") || name.startsWith("gl_")) {
            throw new IllegalArgumentException("Invalid uniform name");
        }
        if (defaultValue != null && defaultValue.type() != type) throw new IllegalArgumentException("Wrong default type");
    }
}
