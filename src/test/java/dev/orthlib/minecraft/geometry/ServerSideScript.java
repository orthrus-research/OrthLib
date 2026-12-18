package dev.orthlib.minecraft.geometry;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.IndexedShape;
import dev.orthlib.api.geometry.ShapeSet;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;

/** What a server does with piece N6, run by {@link CommonSideTest} under a loader without client classes. */
final class ServerSideScript {
    private ServerSideScript() {}

    static String run() {
        var shapes = ShapeSet.of(List.of(
                new IndexedShape<>("middle", Bounds3.of(0.3125, 0.3125, 0.3125, 0.6875, 0.6875, 0.6875)),
                new IndexedShape<>("east arm", Bounds3.of(0.6875, 0.3125, 0.3125, 1, 0.6875, 0.6875))), 2);
        var pos = new BlockPos(0, 63, 0);
        RayTraceResult hit = GamePicking.trace(shapes, pos, new Vec3d(3, 63.5, 0.5), new Vec3d(-2, 63.5, 0.5));
        if (!"east arm".equals(GamePicking.shapeHit(hit, String.class).value())) throw new AssertionError(hit);
        var boxes = new ArrayList<AxisAlignedBB>();
        GameBoxes.addCollisionBoxes(shapes, pos, new AxisAlignedBB(pos), boxes);
        if (boxes.size() != 2 || GameBoxes.collisionBoxes(shapes).size() != 2) throw new AssertionError(boxes);
        return hit.sideHit.name() + " " + hit.subHit + " " + hit.hitVec.x + " " + hit.hitVec.y + " " + hit.hitVec.z
                + " " + GamePicking.crosshairReach(5.0, false);
    }
}
