package dev.orthlib.api.mesh;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable material description, independent of a native texture object.
 * {@code argb} uses 0xAARRGGBB. A tint index of -1 disables native tint lookup;
 * other admitted indices request consumer/native tint policy. Diffuse controls
 * native face shading, not ambient occlusion or light emission. The light floor
 * is the least light the material's quads are drawn with; see {@link LightFloor}.
 */
public record MeshMaterial(String spriteId, int argb, int tintIndex, boolean diffuse, LightFloor lightFloor) {
    public static final int MAX_SPRITE_ID_LENGTH = 256;
    public static final int MAX_TINT_INDEX = 65_535;
    private static final Pattern SPRITE_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");

    /** A material with no light floor. */
    public MeshMaterial(String spriteId, int argb, int tintIndex, boolean diffuse) {
        this(spriteId, argb, tintIndex, diffuse, LightFloor.none());
    }

    public MeshMaterial {
        Objects.requireNonNull(spriteId);
        Objects.requireNonNull(lightFloor);
        if (spriteId.length() > MAX_SPRITE_ID_LENGTH || !SPRITE_ID.matcher(spriteId).matches()) {
            throw new IllegalArgumentException("A bounded lowercase namespaced sprite identifier is required");
        }
        if (tintIndex < -1 || tintIndex > MAX_TINT_INDEX) {
            throw new IllegalArgumentException("Tint index must be -1 or in [0,65535]");
        }
    }
}
