package dev.orthlib.verification.coverage.geometry;

import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;
import net.minecraft.util.EnumFacing;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A consumer's four-strip border geometry, with explicit orientation for every native face. */
final class BorderMeshes {
    private BorderMeshes() { }
    static Optional<MeshDefinition> definition(EnumFacing face, int borders) {
        if (borders == 0) return Optional.empty();
        Point3 n = direction(face);
        Point3 top = face.getAxis() == EnumFacing.Axis.Y ? direction(EnumFacing.NORTH) : direction(EnumFacing.UP);
        Point3 right = face.getAxis() == EnumFacing.Axis.Y ? direction(EnumFacing.EAST) : cross(top, n);
        var quads = new ArrayList<MeshQuad>();
        for (int border = 0; border < 4; border++) if ((borders & (1 << border)) != 0) {
            double minU = border == 3 ? .38 : -.49, maxU = border == 2 ? -.38 : .49;
            double minV = border == 0 ? .38 : -.49, maxV = border == 1 ? -.38 : .49;
            List<MeshVertex> vertices = new ArrayList<>(List.of(vertex(n,right,top,minU,minV,0,1),
                vertex(n,right,top,maxU,minV,1,1), vertex(n,right,top,maxU,maxV,1,0), vertex(n,right,top,minU,maxV,0,0)));
            Point3 winding = cross(right, top);
            if (winding.x()*n.x()+winding.y()*n.y()+winding.z()*n.z()<0) java.util.Collections.reverse(vertices);
            quads.add(MeshQuad.of(vertices, border, Optional.empty()));
        }
        return Optional.of(MeshDefinition.of(quads, List.of(
            new MeshMaterial("minecraft:blocks/stone", 0xffff4040, -1, false),
            new MeshMaterial("minecraft:blocks/stone", 0xff40ff40, -1, false),
            new MeshMaterial("minecraft:blocks/stone", 0xff4040ff, -1, false),
            new MeshMaterial("minecraft:blocks/stone", 0xffffff40, -1, false))));
    }
    private static MeshVertex vertex(Point3 n,Point3 right,Point3 top,double u,double v,double s,double t) {
        return new MeshVertex(new Point3(.5+n.x()*.501+right.x()*u+top.x()*v,
            .5+n.y()*.501+right.y()*u+top.y()*v,.5+n.z()*.501+right.z()*u+top.z()*v),s,t);
    }
    private static Point3 direction(EnumFacing face) { return new Point3(face.getXOffset(),face.getYOffset(),face.getZOffset()); }
    private static Point3 cross(Point3 a,Point3 b) { return new Point3(a.y()*b.z()-a.z()*b.y(),a.z()*b.x()-a.x()*b.z(),a.x()*b.y()-a.y()*b.x()); }
}
