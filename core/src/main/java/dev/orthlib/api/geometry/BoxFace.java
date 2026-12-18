package dev.orthlib.api.geometry;

/** Local box faces in the deterministic order used for exact edge/corner ties. */
public enum BoxFace {
    MIN_X(0, -1), MAX_X(0, 1), MIN_Y(1, -1), MAX_Y(1, 1), MIN_Z(2, -1), MAX_Z(2, 1);

    private final int axis;
    private final int sign;

    BoxFace(int axis, int sign) {
        this.axis = axis;
        this.sign = sign;
    }

    public int axis() { return axis; }
    public int sign() { return sign; }

    static BoxFace lower(int axis) {
        return switch (axis) {
            case 0 -> MIN_X;
            case 1 -> MIN_Y;
            case 2 -> MIN_Z;
            default -> throw new IndexOutOfBoundsException(axis);
        };
    }
    static BoxFace upper(int axis) {
        return switch (axis) {
            case 0 -> MAX_X;
            case 1 -> MAX_Y;
            case 2 -> MAX_Z;
            default -> throw new IndexOutOfBoundsException(axis);
        };
    }
}
