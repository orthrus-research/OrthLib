package dev.orthlib.api.mesh;

/**
 * The least light a surface is drawn with, as two of the game's light levels:
 * block light and sky light, each 0 to 15. A native lighter that honours it
 * keeps, per channel, the larger of the light it computes and this floor, so a
 * floor of 15 on both channels keeps a face bright in the dark. A floor of 0 on
 * both channels is no floor.
 */
public record LightFloor(int block, int sky) {
    public static final int MAX_LEVEL = 15;
    private static final LightFloor NONE = new LightFloor(0, 0);
    private static final LightFloor FULL = new LightFloor(MAX_LEVEL, MAX_LEVEL);

    public LightFloor {
        if (block < 0 || block > MAX_LEVEL || sky < 0 || sky > MAX_LEVEL) {
            throw new IllegalArgumentException("Light levels must be in [0,15]");
        }
    }

    public static LightFloor of(int block, int sky) {
        if (block == 0 && sky == 0) return NONE;
        if (block == MAX_LEVEL && sky == MAX_LEVEL) return FULL;
        return new LightFloor(block, sky);
    }

    /** No floor: the lighter's own light. */
    public static LightFloor none() { return NONE; }

    /** Full brightness on both channels, as for an emissive face. */
    public static LightFloor full() { return FULL; }

    public boolean isNone() { return block == 0 && sky == 0; }
}
