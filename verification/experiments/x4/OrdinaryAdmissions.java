package dev.orthlib.experiments.x4;

import java.math.BigDecimal;

/** Ordinary conversion oracles, deliberately separate from actual G1 callsites. */
final class OrdinaryAdmissions {
    private OrdinaryAdmissions() {}

    static int exactInt(double value) {
        if (!Double.isFinite(value) || Double.doubleToRawLongBits(value) == Long.MIN_VALUE
                || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE || value != Math.rint(value)) {
            throw new IllegalArgumentException("Not an exact int");
        }
        return (int) value;
    }

    static int boundedCount(double value) {
        int count = exactInt(value);
        if (count < 0 || count > 65_536) throw new IllegalArgumentException("Invalid shape budget");
        return count;
    }

    static float exactFloat(double value) {
        float result = (float) value;
        if (Double.isNaN(value) || Double.compare(value, result) == 0) return result;
        throw new IllegalArgumentException("Not an exact float");
    }

    static float finiteFloat(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Not finite");
        return exactFloat(value);
    }

    static int exactInt(long value) {
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Not an exact int");
        }
        return (int) value;
    }

    static float exactFloat(int value) {
        float result = (float) value;
        // Promote to double: an int round-trip would wrongly admit Integer.MAX_VALUE.
        if ((double) value != (double) result) throw new IllegalArgumentException("Not an exact float");
        return result;
    }

    static double exactDouble(long value) {
        double result = (double) value;
        // BigDecimal(double), not valueOf(double), preserves the represented binary value.
        if (new BigDecimal(value).compareTo(new BigDecimal(result)) != 0) {
            throw new IllegalArgumentException("Not an exact double");
        }
        return result;
    }
}
