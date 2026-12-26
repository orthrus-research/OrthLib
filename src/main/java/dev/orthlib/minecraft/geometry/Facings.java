package dev.orthlib.minecraft.geometry;

import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import java.util.Objects;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Rotation;

/**
 * Converts between {@link BoxFace} and the game's {@link EnumFacing}, and from
 * the game's horizontal {@link Rotation} to an {@link Orientation}. The game's
 * axes are OrthLib's: west is {@code MIN_X}, down {@code MIN_Y} and north
 * {@code MIN_Z}.
 */
public final class Facings {
    private static final EnumFacing[] FACINGS = new EnumFacing[6];
    private static final BoxFace[] FACES = new BoxFace[6];

    static {
        for (BoxFace face : BoxFace.values()) {
            EnumFacing facing = EnumFacing.getFacingFromAxis(
                    face.sign() < 0 ? EnumFacing.AxisDirection.NEGATIVE : EnumFacing.AxisDirection.POSITIVE,
                    EnumFacing.Axis.values()[face.axis()]);
            FACINGS[face.ordinal()] = facing;
            FACES[facing.ordinal()] = face;
        }
    }

    private Facings() {}

    /** The game's facing for a face. */
    public static EnumFacing facing(BoxFace face) {
        return FACINGS[Objects.requireNonNull(face).ordinal()];
    }

    /** The face for a game facing. */
    public static BoxFace face(EnumFacing facing) {
        return FACES[Objects.requireNonNull(facing).ordinal()];
    }

    /**
     * The orientation that turns faces as the game's {@code rotation} turns
     * facings: a clockwise turn as seen from above is a negative quarter turn
     * about {@code MAX_Y}.
     */
    public static Orientation orientation(Rotation rotation) {
        Objects.requireNonNull(rotation);
        int clockwise = switch (rotation) {
            case NONE -> 0;
            case CLOCKWISE_90 -> 1;
            case CLOCKWISE_180 -> 2;
            case COUNTERCLOCKWISE_90 -> 3;
        };
        return Orientation.quarterTurn(BoxFace.MAX_Y, -clockwise);
    }
}
