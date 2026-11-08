package dev.orthlib.experiment.x2;

import jdk.incubator.vector.DoubleVector;
import jdk.incubator.vector.VectorSpecies;

/** Internal experiment only: callers admit matching non-aliasing buffers before timing. */
final class TransformKernels {
    static final VectorSpecies<Double> SPECIES = DoubleVector.SPECIES_PREFERRED;

    private TransformKernels() {}

    static void scalar(double[] matrix, double[] x, double[] y, double[] z,
                       double[] outX, double[] outY, double[] outZ, int count) {
        // Hoist coefficients just as the vector path does. This avoids making
        // uncertain array-alias analysis part of the alleged SIMD advantage.
        double c0 = matrix[0], c1 = matrix[1], c2 = matrix[2], c3 = matrix[3];
        double c4 = matrix[4], c5 = matrix[5], c6 = matrix[6], c7 = matrix[7];
        double c8 = matrix[8], c9 = matrix[9], c10 = matrix[10], c11 = matrix[11];
        for (int index = 0; index < count; index++) {
            double px = x[index], py = y[index], pz = z[index];
            outX[index] = Math.fma(c0, px, Math.fma(c1, py, c2 * pz)) + c3;
            outY[index] = Math.fma(c4, px, Math.fma(c5, py, c6 * pz)) + c7;
            outZ[index] = Math.fma(c8, px, Math.fma(c9, py, c10 * pz)) + c11;
        }
    }

    static void vector(double[] matrix, double[] x, double[] y, double[] z,
                       double[] outX, double[] outY, double[] outZ, int count) {
        int limit = SPECIES.loopBound(count);
        int index = 0;
        if (limit != 0) {
            var c0 = DoubleVector.broadcast(SPECIES, matrix[0]);
            var c1 = DoubleVector.broadcast(SPECIES, matrix[1]);
            var c2 = DoubleVector.broadcast(SPECIES, matrix[2]);
            var c3 = DoubleVector.broadcast(SPECIES, matrix[3]);
            var c4 = DoubleVector.broadcast(SPECIES, matrix[4]);
            var c5 = DoubleVector.broadcast(SPECIES, matrix[5]);
            var c6 = DoubleVector.broadcast(SPECIES, matrix[6]);
            var c7 = DoubleVector.broadcast(SPECIES, matrix[7]);
            var c8 = DoubleVector.broadcast(SPECIES, matrix[8]);
            var c9 = DoubleVector.broadcast(SPECIES, matrix[9]);
            var c10 = DoubleVector.broadcast(SPECIES, matrix[10]);
            var c11 = DoubleVector.broadcast(SPECIES, matrix[11]);
            for (; index < limit; index += SPECIES.length()) {
                var vx = DoubleVector.fromArray(SPECIES, x, index);
                var vy = DoubleVector.fromArray(SPECIES, y, index);
                var vz = DoubleVector.fromArray(SPECIES, z, index);
                vx.fma(c0, vy.fma(c1, vz.mul(c2))).add(c3).intoArray(outX, index);
                vx.fma(c4, vy.fma(c5, vz.mul(c6))).add(c7).intoArray(outY, index);
                vx.fma(c8, vy.fma(c9, vz.mul(c10))).add(c11).intoArray(outZ, index);
            }
        }
        for (; index < count; index++) scalarPoint(matrix, x, y, z, outX, outY, outZ, index);
    }

    private static void scalarPoint(double[] matrix, double[] x, double[] y, double[] z,
                                    double[] outX, double[] outY, double[] outZ, int index) {
        double px = x[index], py = y[index], pz = z[index];
        outX[index] = Math.fma(matrix[0], px, Math.fma(matrix[1], py, matrix[2] * pz)) + matrix[3];
        outY[index] = Math.fma(matrix[4], px, Math.fma(matrix[5], py, matrix[6] * pz)) + matrix[7];
        outZ[index] = Math.fma(matrix[8], px, Math.fma(matrix[9], py, matrix[10] * pz)) + matrix[11];
    }
}
