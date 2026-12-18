package dev.orthlib.minecraft.geometry;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.geometry.ShapeSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;

/**
 * Boxes between OrthLib's geometry and the game's {@link AxisAlignedBB}, and the
 * collision boxes of a {@link ShapeSet}. Common side: no client class or member is
 * used, so a dedicated server can call it.
 *
 * <p>A shape set given here is in the block's own coordinates, as the game's
 * collision and ray-trace hooks expect. The same set serves collision and
 * picking, so the two cannot drift apart.
 */
public final class GameBoxes {
    private GameBoxes() {}

    /** The game's box for a box, with the same corners. */
    public static AxisAlignedBB box(Bounds3 bounds) {
        Objects.requireNonNull(bounds);
        Point3 min = bounds.minimum(), max = bounds.maximum();
        return new AxisAlignedBB(min.x(), min.y(), min.z(), max.x(), max.y(), max.z());
    }

    /**
     * The box for a game box. A box with no extent on some axis is refused with
     * {@link IllegalArgumentException}, as {@link Bounds3} refuses it: a pipe arm
     * of no length is left out of the shapes, not admitted (Handbook R-209).
     */
    public static Bounds3 bounds(AxisAlignedBB box) {
        Objects.requireNonNull(box);
        return Bounds3.of(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    /**
     * Every shape of the set as a game box in the set's coordinates, in the set's
     * order. A shape's map must keep the axes: each row and column of its linear
     * part has exactly one nonzero coefficient (turns by quarter turns, mirrors,
     * scales and translations). Any other map is refused with
     * {@link IllegalArgumentException}, since its box would only enclose the shape.
     */
    public static List<AxisAlignedBB> collisionBoxes(ShapeSet<?> shapes) {
        Objects.requireNonNull(shapes);
        List<? extends IndexedShape<?>> all = shapes.shapes();
        var boxes = new ArrayList<AxisAlignedBB>(all.size());
        for (IndexedShape<?> shape : all) boxes.add(queryBox(shape));
        return List.copyOf(boxes);
    }

    /**
     * Adds the set's boxes, moved to {@code pos}, that meet {@code entityBox} to
     * {@code out}, in the set's order: the job of the game's
     * {@code Block.addCollisionBoxToList}. Shapes are admitted as by
     * {@link #collisionBoxes}.
     */
    public static void addCollisionBoxes(ShapeSet<?> shapes, BlockPos pos, AxisAlignedBB entityBox,
            List<AxisAlignedBB> out) {
        Objects.requireNonNull(shapes);
        Objects.requireNonNull(pos);
        Objects.requireNonNull(entityBox);
        Objects.requireNonNull(out);
        for (IndexedShape<?> shape : shapes.shapes()) {
            AxisAlignedBB box = queryBox(shape).offset(pos);
            if (box.intersects(entityBox)) out.add(box);
        }
    }

    private static AxisAlignedBB queryBox(IndexedShape<?> shape) {
        Affine3 map = shape.localToQuery();
        if (map.equals(Affine3.identity())) return box(shape.bounds());
        double[] m = map.coefficients();
        for (int row = 0; row < 3; row++) {
            int rowCount = 0, columnCount = 0;
            for (int column = 0; column < 3; column++) {
                if (m[row * 4 + column] != 0) rowCount++;
                if (m[column * 4 + row] != 0) columnCount++;
            }
            if (rowCount != 1 || columnCount != 1) {
                throw new IllegalArgumentException("Collision needs a shape map that keeps the axes");
            }
        }
        Point3 a = map.toQuery(shape.bounds().minimum());
        Point3 b = map.toQuery(shape.bounds().maximum());
        return new AxisAlignedBB(a.x(), a.y(), a.z(), b.x(), b.y(), b.z());
    }
}
