package dev.orthlib.minecraft.nbt;

import dev.orthlib.api.validation.DecodeLimits;

import java.util.Objects;

/**
 * Text charges include keys and string values in UTF-16 units. Encoded bytes count the uncompressed
 * named-root compound envelope containing the input at key {@code value}; retention uses that format.
 * Zero retained bytes disables retention. Arrays count their elements, independently of byte limits.
 */
public record NbtLimits(DecodeLimits tree, long maxEncodedBytes, int maxArrayLength, int maxRetainedBytes) {

    public static final NbtLimits DEFAULT = new NbtLimits(
        new DecodeLimits(64, 65536, 1_048_576, 16384, 128), 2_097_152, 262144, 0);

    public NbtLimits {
        Objects.requireNonNull(tree);
        if (maxEncodedBytes < 0 || maxArrayLength < 0 || maxRetainedBytes < 0) {
            throw new IllegalArgumentException("Negative NBT limit");
        }
    }
}
