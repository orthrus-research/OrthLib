package dev.orthlib.api.geometry;

import java.util.Arrays;
import java.util.Objects;

/**
 * Immutable, numerically admitted local-to-query affine map. Coefficients are
 * row-major 3x4; no general matrix algebra or native vector ownership is implied.
 * Singular maps and maps whose computed inverse fails an absolute 1e-10 identity
 * residual are rejected. Individual overflowing/collapsed conversions also reject.
 */
public final class Affine3 {
    private static final Affine3 IDENTITY = new Affine3(new double[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0});
    private final double[] forward;
    private final double[] inverse;

    private Affine3(double[] coefficients) {
        forward = coefficients;
        inverse = invert(coefficients);
    }

    public static Affine3 identity() { return IDENTITY; }

    public static Affine3 of(double... coefficients) {
        Objects.requireNonNull(coefficients);
        if (coefficients.length != 12) throw new IllegalArgumentException("Expected 12 row-major coefficients");
        double[] copy = coefficients.clone();
        for (double value : copy) if (!Double.isFinite(value)) throw new IllegalArgumentException("Map must be finite");
        return new Affine3(copy);
    }

    public static Affine3 translation(double x, double y, double z) {
        return of(1, 0, 0, x, 0, 1, 0, y, 0, 0, 1, z);
    }

    public static Affine3 scale(double x, double y, double z) {
        return of(x, 0, 0, 0, 0, y, 0, 0, 0, 0, z, 0);
    }

    /** Returns a defensive copy; no backing array is published. */
    public double[] coefficients() { return forward.clone(); }

    public Point3 toQuery(Point3 local) {
        Objects.requireNonNull(local);
        return new Point3(row(forward, 0, local.x(), local.y(), local.z()) + forward[3],
            row(forward, 4, local.x(), local.y(), local.z()) + forward[7],
            row(forward, 8, local.x(), local.y(), local.z()) + forward[11]);
    }

    /** Subtracts translation before applying the inverse linear map to retain local precision. */
    public Point3 toLocal(Point3 query) {
        Objects.requireNonNull(query);
        double x = Segment3.difference(query.x(), forward[3]);
        double y = Segment3.difference(query.y(), forward[7]);
        double z = Segment3.difference(query.z(), forward[11]);
        return new Point3(row(inverse, 0, x, y, z), row(inverse, 3, x, y, z), row(inverse, 6, x, y, z));
    }

    /** Preserves the query segment parameter, including under nonuniform scaling. */
    public Segment3 toLocal(Segment3 query) {
        Objects.requireNonNull(query);
        if (this == IDENTITY) return query;
        return new Segment3(toLocal(query.start()), toLocal(query.end()));
    }

    /** Returns the outward unit query-space normal, including reflections and shear. */
    public Point3 normal(BoxFace localFace) {
        Objects.requireNonNull(localFace);
        int offset = localFace.axis() * 3;
        double x = inverse[offset] * localFace.sign();
        double y = inverse[offset + 1] * localFace.sign();
        double z = inverse[offset + 2] * localFace.sign();
        double scale = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
        x /= scale;
        y /= scale;
        z /= scale;
        double length = Math.hypot(Math.hypot(x, y), z);
        return new Point3(x / length, y / length, z / length);
    }

    private static double row(double[] matrix, int offset, double x, double y, double z) {
        return Math.fma(matrix[offset], x, Math.fma(matrix[offset + 1], y, matrix[offset + 2] * z));
    }

    private static double[] invert(double[] matrix) {
        double[][] work = new double[3][6];
        for (int r = 0; r < 3; r++) {
            double scale = Math.max(Math.abs(matrix[r * 4]), Math.max(Math.abs(matrix[r * 4 + 1]), Math.abs(matrix[r * 4 + 2])));
            if (scale == 0) throw new IllegalArgumentException("Singular map");
            for (int c = 0; c < 3; c++) work[r][c] = matrix[r * 4 + c] / scale;
            work[r][r + 3] = 1 / scale;
        }
        for (int column = 0; column < 3; column++) {
            int pivot = column;
            for (int r = column + 1; r < 3; r++) if (Math.abs(work[r][column]) > Math.abs(work[pivot][column])) pivot = r;
            if (work[pivot][column] == 0) throw new IllegalArgumentException("Singular map");
            double[] swap = work[pivot];
            work[pivot] = work[column];
            work[column] = swap;
            double divisor = work[column][column];
            for (int c = 0; c < 6; c++) work[column][c] /= divisor;
            for (int r = 0; r < 3; r++) if (r != column) {
                double factor = work[r][column];
                for (int c = 0; c < 6; c++) work[r][c] = Math.fma(-factor, work[column][c], work[r][c]);
            }
        }
        double[] result = new double[9];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
            double value = work[r][c + 3];
            if (!Double.isFinite(value)) throw new IllegalArgumentException("Map inverse is not finite");
            result[r * 3 + c] = value;
        }
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
            double value = Math.fma(matrix[r * 4], result[c], Math.fma(matrix[r * 4 + 1], result[3 + c], matrix[r * 4 + 2] * result[6 + c]));
            if (!Double.isFinite(value) || Math.abs(value - (r == c ? 1 : 0)) > 1e-10) {
                throw new IllegalArgumentException("Map inverse is numerically unstable");
            }
        }
        return result;
    }

    @Override public boolean equals(Object other) { return other instanceof Affine3 map && Arrays.equals(forward, map.forward); }
    @Override public int hashCode() { return Arrays.hashCode(forward); }
}
