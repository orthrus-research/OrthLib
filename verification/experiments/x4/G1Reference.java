package dev.orthlib.api.geometry;

/** Experiment-only access to the unmodified, ordinary G1 implementation. */
public final class G1Reference {
    private G1Reference() {}
    private static final Point3 ZERO = new Point3(0, 0, 0);
    private static final Point3 NORMAL = new Point3(1, 0, 0);
    private static final Segment3 UNIT = new Segment3(new Point3(-0.0, 0, 0), NORMAL);

    public static double coordinate(double value) { return new Point3(value, 0, 0).x(); }
    public static double fraction(double value) {
        return new ShapeHit<>(0, "fixture", value, ZERO, NORMAL, BoxFace.MAX_X).fraction();
    }
    public static double interpolate(double value) { return UNIT.pointAt(value).x(); }
    public static double difference(double left, double right) { return Segment3.difference(left, right); }
    public static double reach(double value) { return Segment3.ray(ZERO, NORMAL, value).end().x(); }
}
