package dev.orthlib.client.program;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Caller-owned immutable CPU preparation. No compilation, GL work or resource lookup occurs here. */
public record ProgramDefinition(String label, String vertexSource, String fragmentSource,
                                List<UniformSpec> uniforms) {
    private static final int MAX_SOURCE_BYTES = 16 * 1_048_576;
    private static final int MAX_UNIFORMS = 4096;
    public ProgramDefinition {
        Objects.requireNonNull(label);
        Objects.requireNonNull(vertexSource);
        Objects.requireNonNull(fragmentSource);
        if (Objects.requireNonNull(uniforms).size() > MAX_UNIFORMS) throw new IllegalArgumentException("Too many declared uniforms");
        checkSourceBytes(vertexSource, fragmentSource, MAX_SOURCE_BYTES);
        uniforms = List.copyOf(uniforms);
        if (label.isBlank() || label.length() > 128) throw new IllegalArgumentException("Invalid program label");
        if (vertexSource.isBlank() || fragmentSource.isBlank()
                || vertexSource.indexOf('\0') >= 0 || fragmentSource.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Empty or NUL-containing shader source");
        }
        var names = new HashSet<String>();
        for (var uniform : uniforms) if (!names.add(uniform.name())) throw new IllegalArgumentException("Duplicate uniform");
    }

    void validate(ProgramContext.Limits limits) {
        if (uniforms.size() > limits.maxUniforms()) throw new IllegalArgumentException("Too many declared uniforms");
        checkSourceBytes(vertexSource, fragmentSource, limits.maxSourceBytes());
    }

    private static void checkSourceBytes(String vertex, String fragment, int maximum) {
        if ((long) vertex.length() + fragment.length() > maximum
                || utf8Bytes(vertex) + utf8Bytes(fragment) > maximum) {
            throw new IllegalArgumentException("Shader source exceeds byte budget");
        }
    }

    /** Counts without constructing an encoded copy and rejects malformed UTF-16. */
    private static long utf8Bytes(String source) {
        long bytes = 0;
        for (int index = 0; index < source.length(); index++) {
            char value = source.charAt(index);
            if (value < 0x80) bytes++;
            else if (value < 0x800) bytes += 2;
            else if (Character.isHighSurrogate(value)) {
                if (++index == source.length() || !Character.isLowSurrogate(source.charAt(index))) {
                    throw new IllegalArgumentException("Malformed shader Unicode");
                }
                bytes += 4;
            } else {
                if (Character.isLowSurrogate(value)) throw new IllegalArgumentException("Malformed shader Unicode");
                bytes += 3;
            }
        }
        return bytes;
    }
}
