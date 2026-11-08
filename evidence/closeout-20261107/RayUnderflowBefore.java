import dev.orthlib.api.geometry.*;
import java.util.List;

public final class RayUnderflowBefore {
    public static void main(String[] args) {
        var start = new Point3(-Double.MIN_VALUE, 0, 0);
        var ray = Segment3.ray(start, new Point3(Double.MIN_VALUE, 0x1p1022, 0), 0x1p1023);
        var expected = new Segment3(start, new Point3(Double.MIN_VALUE, 0x1p1023, 0));
        var shapes = ShapeSet.of(List.of(new IndexedShape<>("crossing",
            Bounds3.of(0, 0x1p1022, -1, 1, 0x1.8p1022, 1))), 1);
        boolean falseMiss = shapes.pick(ray) instanceof PickResult.Miss<?>;
        boolean expectedHit = shapes.pick(expected) instanceof PickResult.Hit<?> hit
            && hit.hit().fraction() == 0.5;
        if (!falseMiss || !expectedHit) throw new AssertionError("Original defect not reproduced");
        System.out.println("{\"bugConfirmed\":true,\"rayFalseMiss\":true,\"explicitSegmentHit\":0.5,"
            + "\"javaRuntimeVersion\":\"" + System.getProperty("java.runtime.version") + "\"}");
    }
}
