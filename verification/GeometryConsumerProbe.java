import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.PickResult;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.Segment3;
import dev.orthlib.api.geometry.ShapeHit;
import dev.orthlib.api.geometry.ShapeSet;

import java.util.List;

/** Standalone exported-core consumer. No Minecraft, GL, loader or donor classes are used. */
public final class GeometryConsumerProbe {
    enum Meaning { COVER, BODY }

    public static void main(String[] args) {
        int checks = 0;
        var box = Bounds3.of(0, 0, 0, 1, 1, 1);
        var shapes = ShapeSet.of(List.of(new IndexedShape<>(Meaning.COVER, box), new IndexedShape<>(Meaning.BODY, box)), 2);
        var picked = hit(shapes.pick(new Segment3(new Point3(-1, .5, .5), new Point3(2, .5, .5))));
        require(picked.value() == Meaning.COVER && picked.shapeIndex() == 0 && picked.localFace() == BoxFace.MIN_X); checks++;
        require(picked.fraction() == 1.0 / 3); checks++;
        var inside = hit(shapes.pick(new Segment3(new Point3(.5, .5, .5), new Point3(2, .5, .5))));
        require(inside.localFace() == BoxFace.MAX_X); checks++;
        require(shapes.pick(new Segment3(new Point3(.25, .5, .5), new Point3(.75, .5, .5))) instanceof PickResult.Miss<?>); checks++;
        var translated = ShapeSet.of(List.of(new IndexedShape<>(Meaning.BODY, box, Affine3.translation(0x1p40, -0x1p40, 0))), 1);
        require(hit(translated.pick(new Segment3(new Point3(0x1p40 - 1, -0x1p40 + .5, .5),
            new Point3(0x1p40 + 1, -0x1p40 + .5, .5)))).fraction() == .5); checks++;
        var reflected = ShapeSet.of(List.of(new IndexedShape<>(Meaning.BODY, box, Affine3.scale(-2, 3, 1))), 1);
        require(hit(reflected.pick(new Segment3(new Point3(1, 1.5, .5), new Point3(-3, 1.5, .5)))).normal().x() == 1); checks++;
        try { Affine3.scale(1, 0, 1); throw new AssertionError("Singular map admitted"); }
        catch (IllegalArgumentException expected) { checks++; }
        try { ShapeSet.of(shapes.shapes(), 1); throw new AssertionError("Budget exceeded"); }
        catch (IllegalArgumentException expected) { checks++; }
        System.out.println("{\"checks\":" + checks + ",\"java\":\"" + System.getProperty("java.runtime.version") + "\"}");
    }

    private static <T> ShapeHit<T> hit(PickResult<T> result) {
        if (result instanceof PickResult.Hit<T> found) return found.hit();
        throw new AssertionError("Expected hit");
    }
    private static void require(boolean condition) { if (!condition) throw new AssertionError("Consumer contract failed"); }
}
