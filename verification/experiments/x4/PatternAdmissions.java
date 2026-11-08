package dev.orthlib.experiments.x4;

/** Preview exists only in this experiment. These methods are not production APIs. */
final class PatternAdmissions {
    private PatternAdmissions() {}

    static double coordinate(double value) {
        return switch (value) {
            case double v when Double.isFinite(v) -> v;
            default -> throw new IllegalArgumentException("Coordinates must be finite");
        };
    }

    static double fraction(double value) {
        return switch (value) {
            case double v when Double.isFinite(v) && v >= 0 && v <= 1 -> v == 0 ? 0 : v;
            default -> throw new IllegalArgumentException("Invalid hit fraction");
        };
    }

    static double interpolate(double value) {
        return switch (value) {
            case double v when Double.isFinite(v) && v >= 0 && v <= 1 ->
                v == 0 ? -0.0 : v == 1 ? 1 : Math.fma(v, 1, -0.0);
            default -> throw new IllegalArgumentException("Fraction must be in [0, 1]");
        };
    }

    static double difference(double left, double right) {
        return switch (left - right) {
            case double v when Double.isFinite(v) -> v;
            default -> throw new IllegalArgumentException("Coordinate difference overflows");
        };
    }

    static double reach(double value) {
        return switch (value) {
            case double v when Double.isFinite(v) && v > 0 -> v;
            default -> throw new IllegalArgumentException("Reach must be finite and positive");
        };
    }

    static int exactInt(double value) {
        if (value instanceof int result) return result;
        throw new IllegalArgumentException("Not an exact int");
    }

    static int boundedCount(double value) {
        if (value instanceof int result) {
            if (result >= 0 && result <= 65_536) return result;
            throw new IllegalArgumentException("Invalid shape budget");
        }
        throw new IllegalArgumentException("Not an exact int");
    }

    static float exactFloat(double value) {
        if (value instanceof float result) return result;
        throw new IllegalArgumentException("Not an exact float");
    }

    static float finiteFloat(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Not finite");
        return exactFloat(value);
    }

    static int exactInt(long value) {
        if (value instanceof int result) return result;
        throw new IllegalArgumentException("Not an exact int");
    }

    static float exactFloat(int value) {
        if (value instanceof float result) return result;
        throw new IllegalArgumentException("Not an exact float");
    }

    static double exactDouble(long value) {
        if (value instanceof double result) return result;
        throw new IllegalArgumentException("Not an exact double");
    }

    static boolean objectInt(Object value) { return value instanceof int; }
    static boolean numberInt(Number value) { return value instanceof int; }
}
