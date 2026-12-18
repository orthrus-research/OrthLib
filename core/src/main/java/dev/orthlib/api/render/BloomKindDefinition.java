package dev.orthlib.api.render;

import java.util.Objects;

/**
 * A group of emissive geometry whose glow the provider computes together, with a consumer's settings for it. The
 * provider owns the technique; these parameters carry settings, not a method.
 *
 * @param key the kind's name, unique among live kinds
 * @param strength the glow's strength, at least 0
 * @param base a base brightness, at least 0
 * @param lowLimit the lower of the brightness limits the glow is weighed between, from 0 to {@code highLimit}
 * @param highLimit the upper of those limits, from {@code lowLimit} to 1
 * @param radius a multiplier of the provider's glow radius, above 0 and at most 4
 */
public record BloomKindDefinition(RenderKey key, float strength, float base, float lowLimit, float highLimit,
        float radius) {

    private static final float MAX_RADIUS = 4;

    /** @throws IllegalArgumentException if a parameter is not finite or lies outside its range */
    public BloomKindDefinition {
        Objects.requireNonNull(key);
        if (!Float.isFinite(strength) || !Float.isFinite(base) || !Float.isFinite(lowLimit) || !Float.isFinite(highLimit)
                || !Float.isFinite(radius)) {
            throw new IllegalArgumentException("Bloom kind parameters are finite: " + key.key());
        }
        if (strength < 0 || base < 0) {
            throw new IllegalArgumentException("A bloom kind's strength and base are at least 0: " + key.key());
        }
        if (lowLimit < 0 || lowLimit > highLimit || highLimit > 1) {
            throw new IllegalArgumentException("A bloom kind's limits satisfy 0 <= low <= high <= 1: " + key.key());
        }
        if (radius <= 0 || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("A bloom kind's radius lies in (0, " + MAX_RADIUS + "]: " + key.key());
        }
    }
}
