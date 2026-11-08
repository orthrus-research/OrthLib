package dev.orthlib.experiment.x2;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Point3;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

public final class Parity {
    private Parity() {}

    public static void main(String[] arguments) {
        int width = TransformKernels.SPECIES.length();
        var sizes = new LinkedHashSet<>(List.of(0, 1, width - 1, width, width + 1, 2 * width - 1, 2 * width + 1, 64, 257, 4096, 65536));
        int cases = 0;
        long points = 0;
        for (String distribution : List.of("ordinary", "adverse")) for (int size : sizes) {
            var benchmark = new TransformBench();
            benchmark.count = size;
            benchmark.distribution = distribution;
            benchmark.setup();
            double[] ox = new double[size + 8], oy = new double[size + 8], oz = new double[size + 8];
            Arrays.fill(ox, 123.5); Arrays.fill(oy, 123.5); Arrays.fill(oz, 123.5);
            TransformKernels.vector(benchmark.matrix, benchmark.x, benchmark.y, benchmark.z, ox, oy, oz, size);
            for (int index = size; index < size + 8; index++) {
                requireBits(123.5, ox[index]); requireBits(123.5, oy[index]); requireBits(123.5, oz[index]);
            }
            cases++;
            points += size;
        }
        int rejected = 0;
        try { new Point3(Double.NaN, 0, 0); throw new AssertionError("NaN admitted"); }
        catch (IllegalArgumentException expected) { rejected++; }
        try { Affine3.scale(1, 0, 1); throw new AssertionError("Singular map admitted"); }
        catch (IllegalArgumentException expected) { rejected++; }
        try { Affine3.scale(2, 1, 1).toQuery(new Point3(Double.MAX_VALUE, 0, 0)); throw new AssertionError("Overflow admitted"); }
        catch (IllegalArgumentException expected) { rejected++; }
        System.out.println("{\"status\":\"passed\",\"cases\":" + cases + ",\"pointsCompared\":" + points
            + ",\"explicitRejections\":" + rejected + ",\"vectorBits\":" + TransformKernels.SPECIES.vectorBitSize()
            + ",\"vectorLanes\":" + width + ",\"java\":\"" + System.getProperty("java.runtime.version") + "\"}");
    }

    static void requireBits(double expected, double actual) {
        if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
            throw new AssertionError("Bitwise parity failure: " + Double.toHexString(expected) + " != " + Double.toHexString(actual));
        }
    }
}
