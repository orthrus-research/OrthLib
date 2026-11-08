package dev.orthlib.experiment.x2;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Point3;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.TimeUnit;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TransformBench {
    @Param({"1", "7", "64", "257", "4096", "65536"}) public int count;
    @Param({"ordinary", "adverse"}) public String distribution;
    double[] matrix, x, y, z, outX, outY, outZ;

    @Setup public void setup() {
        matrix = distribution.equals("ordinary")
            ? new double[] {1.25, .5, -.125, 30_000_000, -.25, 2, .25, -30_000_000, .125, .5, 1.5, 64}
            : new double[] {1, -1, 1e-200, 0, 1, 1, 1e-200, 0, 1e-200, 0, 1, 0};
        x = new double[count]; y = new double[count]; z = new double[count];
        outX = new double[count]; outY = new double[count]; outZ = new double[count];
        var random = new Random(0x26af71L + count);
        for (int index = 0; index < count; index++) {
            if (distribution.equals("ordinary")) {
                x[index] = random.nextDouble(-1, 1);
                y[index] = random.nextDouble(-1, 1);
                z[index] = random.nextDouble(-1, 1);
            } else switch (index % 5) {
                case 0 -> { x[index] = 1e150; y[index] = Math.nextDown(1e150); z[index] = 1e100; }
                case 1 -> { x[index] = Double.MIN_NORMAL; y[index] = Math.nextDown(Double.MIN_NORMAL); z[index] = Double.MIN_VALUE; }
                case 2 -> { x[index] = -0.0; y[index] = 0.0; z[index] = -0.0; }
                case 3 -> { x[index] = -1e150; y[index] = Math.nextUp(-1e150); z[index] = -1e100; }
                default -> { x[index] = random.nextDouble(-1, 1); y[index] = Math.nextUp(x[index]); z[index] = 1e-100; }
            }
        }
        verify();
    }

    private void verify() {
        double[] scalarX = new double[count], scalarY = new double[count], scalarZ = new double[count];
        TransformKernels.scalar(matrix, x, y, z, scalarX, scalarY, scalarZ, count);
        TransformKernels.vector(matrix, x, y, z, outX, outY, outZ, count);
        var admitted = Affine3.of(matrix);
        for (int index = 0; index < count; index++) {
            Point3 expected = admitted.toQuery(new Point3(x[index], y[index], z[index]));
            Parity.requireBits(expected.x(), scalarX[index]); Parity.requireBits(expected.y(), scalarY[index]); Parity.requireBits(expected.z(), scalarZ[index]);
            Parity.requireBits(scalarX[index], outX[index]); Parity.requireBits(scalarY[index], outY[index]); Parity.requireBits(scalarZ[index], outZ[index]);
        }
        Arrays.fill(outX, 0); Arrays.fill(outY, 0); Arrays.fill(outZ, 0);
    }

    @Benchmark public void scalar(Blackhole sink) {
        TransformKernels.scalar(matrix, x, y, z, outX, outY, outZ, count);
        sink.consume(outX); sink.consume(outY); sink.consume(outZ);
    }

    @Benchmark public void vector(Blackhole sink) {
        TransformKernels.vector(matrix, x, y, z, outX, outY, outZ, count);
        sink.consume(outX); sink.consume(outY); sink.consume(outZ);
    }
}
