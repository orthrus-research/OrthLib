import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.PickResult;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.Segment3;
import dev.orthlib.api.geometry.ShapeSet;

import java.util.List;

/** Exported-core regression for ray normalization admission; no native classes are used. */
public final class RayAdmissionProbe {
    public static void main(String[] args) {
        require(args.length == 0 && Runtime.version().feature() == 26, "Expected Java 26 and no arguments");
        int checks = 1, permutations = 0, crossings = 0, rejections = 0, admitted = 0;
        for (int smallAxis = 0; smallAxis < 3; smallAxis++) {
            for (int largeAxis = 0; largeAxis < 3; largeAxis++) {
                if (smallAxis == largeAxis) continue;
                for (int smallSign : new int[] {-1, 1}) for (int largeSign : new int[] {-1, 1}) {
                    double[] start = new double[3], end = new double[3];
                    start[smallAxis] = -smallSign * Double.MIN_VALUE;
                    end[smallAxis] = smallSign * Double.MIN_VALUE;
                    end[largeAxis] = largeSign * 0x1p1023;
                    double[] low = {-1, -1, -1}, high = {1, 1, 1};
                    low[smallAxis] = smallSign > 0 ? 0 : -1;
                    high[smallAxis] = smallSign > 0 ? 1 : 0;
                    low[largeAxis] = largeSign > 0 ? 0x1p1022 : -0x1.8p1022;
                    high[largeAxis] = largeSign > 0 ? 0x1.8p1022 : -0x1p1022;
                    var shapes = ShapeSet.of(List.of(new IndexedShape<>("crossing",
                        new Bounds3(point(low), point(high)))), 1);
                    var result = shapes.pick(new Segment3(point(start), point(end)));
                    require(result instanceof PickResult.Hit<String> found && found.hit().fraction() == .5
                        && coordinate(found.hit().position(), smallAxis) == 0
                        && coordinate(found.hit().position(), largeAxis) == largeSign * 0x1p1022,
                        "Explicit represented crossing was lost");
                    crossings++;
                    checks++;

                    double[] direction = new double[3];
                    direction[smallAxis] = smallSign * Double.MIN_VALUE;
                    direction[largeAxis] = largeSign * 0x1p1022;
                    try {
                        Segment3.ray(point(start), point(direction), 0x1p1023);
                        throw new AssertionError("Ray admitted a lost nonzero direction component");
                    } catch (IllegalArgumentException expected) {
                        rejections++;
                        checks++;
                    }

                    double[] control = {-0.0, -0.0, -0.0}, expected = new double[3];
                    control[smallAxis] = expected[smallAxis] = smallSign * Double.MIN_VALUE;
                    control[largeAxis] = expected[largeAxis] = largeSign;
                    require(Segment3.ray(new Point3(0, 0, 0), point(control), 1).end().equals(point(expected)),
                        "Representable subnormal direction was changed");
                    admitted++;
                    checks++;
                    permutations++;
                }
            }
        }
        require(permutations == 24 && crossings == 24 && rejections == 24 && admitted == 24 && checks == 73,
            "Unexpected regression inventory");
        System.out.println("{\"checks\":" + checks + ",\"permutations\":" + permutations
            + ",\"directCrossings\":" + crossings + ",\"rejectedRays\":" + rejections
            + ",\"acceptedSubnormalDirections\":" + admitted
            + ",\"javaRuntimeVersion\":\"" + System.getProperty("java.runtime.version")
            + "\",\"artifactCodeSource\":\"" + Segment3.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeExecuted\":false}");
    }

    private static Point3 point(double[] values) { return new Point3(values[0], values[1], values[2]); }
    private static double coordinate(Point3 point, int axis) {
        return switch (axis) { case 0 -> point.x(); case 1 -> point.y(); case 2 -> point.z();
            default -> throw new AssertionError("Invalid fixture axis"); };
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
