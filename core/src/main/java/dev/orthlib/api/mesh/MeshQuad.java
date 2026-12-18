package dev.orthlib.api.mesh;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Orientation;
import dev.orthlib.api.geometry.Point3;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, convex, consistently wound local quad. The first three vertices
 * determine its outward unit normal. The fourth must lie within 1e-10 of that
 * plane after scaling the displacement by the largest absolute coordinate
 * displacement from the first vertex.
 * Collinear turns, duplicate vertices and numerically unresolved normals reject.
 * Admission retains double precision; a native baker must separately reject
 * geometry that collapses in its chosen vertex representation.
 */
public final class MeshQuad {
    public static final double MAX_RELATIVE_PLANE_RESIDUAL = 1e-10;

    private final List<MeshVertex> vertices;
    private final int material;
    private final Optional<BoxFace> cullFace;
    private final Point3 normal;
    private final BoxFace lightFace;

    private MeshQuad(List<MeshVertex> vertices, int material, Optional<BoxFace> cullFace) {
        this.vertices = vertices;
        this.material = material;
        this.cullFace = cullFace;
        normal = admitNormal(vertices);
        lightFace = dominantFace(normal);
    }

    /**
     * Copies exactly four vertices. Material is a nonnegative index checked
     * against the material catalog by {@link MeshDefinition}. Cull direction is
     * explicit consumer policy; it need not equal the geometric light direction.
     * The caller must keep its list stable during this bounded admission.
     */
    public static MeshQuad of(List<MeshVertex> vertices, int material, Optional<BoxFace> cullFace) {
        Objects.requireNonNull(cullFace);
        if (material < 0) throw new IllegalArgumentException("Material index must be nonnegative");
        int count = MeshInputs.count(vertices, 4, 4);
        return new MeshQuad(MeshInputs.copy(vertices, count), material, cullFace);
    }

    /**
     * Builds an outward-wound box face. UVs are in block units and run as the
     * game's default face UVs do, read as the face is seen from outside: on the
     * sides V is {@code 1 - y}, and U is {@code x} on MAX_Z, {@code 1 - x} on
     * MIN_Z, {@code z} on MIN_X and {@code 1 - z} on MAX_X; on MAX_Y U is
     * {@code x} and V is {@code z}. MIN_Y has U {@code x} and V {@code z}, and the
     * consumer can request the conventional downward V mirror about the supplied
     * Z bounds, which on a full block gives the game's {@code 1 - z}. Geometry
     * alone does not establish neighboring-block occlusion, so cull direction is
     * empty.
     */
    public static MeshQuad cuboidFace(Bounds3 bounds, BoxFace face, int material, boolean mirrorDownV) {
        Objects.requireNonNull(bounds);
        Objects.requireNonNull(face);
        double x0 = bounds.minimum().x(), y0 = bounds.minimum().y(), z0 = bounds.minimum().z();
        double x1 = bounds.maximum().x(), y1 = bounds.maximum().y(), z1 = bounds.maximum().z();
        List<MeshVertex> vertices = switch (face) {
            case MIN_Y -> List.of(vertex(x0, y0, z0, x0, z0), vertex(x1, y0, z0, x1, z0),
                    vertex(x1, y0, z1, x1, z1), vertex(x0, y0, z1, x0, z1));
            case MAX_Y -> List.of(vertex(x0, y1, z0, x0, z0), vertex(x0, y1, z1, x0, z1),
                    vertex(x1, y1, z1, x1, z1), vertex(x1, y1, z0, x1, z0));
            case MIN_Z -> List.of(vertex(x0, y0, z0, 1 - x0, 1 - y0), vertex(x0, y1, z0, 1 - x0, 1 - y1),
                    vertex(x1, y1, z0, 1 - x1, 1 - y1), vertex(x1, y0, z0, 1 - x1, 1 - y0));
            case MAX_Z -> List.of(vertex(x0, y0, z1, x0, 1 - y0), vertex(x1, y0, z1, x1, 1 - y0),
                    vertex(x1, y1, z1, x1, 1 - y1), vertex(x0, y1, z1, x0, 1 - y1));
            case MIN_X -> List.of(vertex(x0, y0, z0, z0, 1 - y0), vertex(x0, y0, z1, z1, 1 - y0),
                    vertex(x0, y1, z1, z1, 1 - y1), vertex(x0, y1, z0, z0, 1 - y1));
            case MAX_X -> List.of(vertex(x1, y0, z0, 1 - z0, 1 - y0), vertex(x1, y1, z0, 1 - z0, 1 - y1),
                    vertex(x1, y1, z1, 1 - z1, 1 - y1), vertex(x1, y0, z1, 1 - z1, 1 - y0));
        };
        if (face == BoxFace.MIN_Y && mirrorDownV) {
            var mirrored = new ArrayList<MeshVertex>(4);
            for (MeshVertex vertex : vertices) {
                mirrored.add(new MeshVertex(vertex.position(), vertex.u(), z0 + z1 - vertex.v()));
            }
            vertices = mirrored;
        }
        return of(vertices, material, Optional.empty());
    }

    /**
     * Transforms positions and preserves each vertex's UVs. A reflection reverses
     * the vertex order to preserve outward inverse-transpose orientation. Cull
     * direction is always cleared: the consumer must select occlusion policy for
     * the transformed geometry explicitly. Transformed vertices obey the same
     * local bounds and geometric admission as newly constructed quads.
     */
    public MeshQuad transformed(Affine3 transform) {
        Objects.requireNonNull(transform);
        boolean reflection = determinantSign(transform.coefficients()) < 0;
        var transformed = new ArrayList<MeshVertex>(4);
        for (int index = 0; index < 4; index++) {
            MeshVertex source = vertices.get(reflection && index != 0 ? 4 - index : index);
            transformed.add(new MeshVertex(transform.toQuery(source.position()), source.u(), source.v()));
        }
        return of(transformed, material, Optional.empty());
    }

    /**
     * Turns the quad about the centre of the unit block, (0.5, 0.5, 0.5), by an
     * exact orientation. The vertex order is kept, UVs are kept and the cull
     * direction is carried through the orientation, since a rotation of the
     * block moves the neighbor that occludes the face with it. Positions are
     * exact for dyadic coordinates. Unlike {@link #transformed(Affine3)}, which
     * takes any map and clears the cull direction, the result keeps that policy.
     */
    public MeshQuad oriented(Orientation orientation) {
        Objects.requireNonNull(orientation);
        if (orientation == Orientation.identity()) return this;
        Affine3 map = orientation.aboutBlockCentre();
        var turned = new ArrayList<MeshVertex>(4);
        for (MeshVertex source : vertices) {
            turned.add(new MeshVertex(map.toQuery(source.position()), source.u(), source.v()));
        }
        return of(turned, material, cullFace.map(orientation::apply));
    }

    /**
     * Turns the picture on the quad by moving its UVs around its corners, as
     * {@link UvTurn} describes. Positions, material and cull direction are kept.
     */
    public MeshQuad turnedUvs(UvTurn turn) {
        Objects.requireNonNull(turn);
        if (turn.equals(UvTurn.none())) return this;
        double minU = Double.POSITIVE_INFINITY, maxU = Double.NEGATIVE_INFINITY;
        for (MeshVertex vertex : vertices) {
            minU = Math.min(minU, vertex.u());
            maxU = Math.max(maxU, vertex.u());
        }
        var turned = new ArrayList<MeshVertex>(4);
        for (int index = 0; index < 4; index++) {
            MeshVertex source = vertices.get((index + turn.quarterTurns()) % 4);
            double u = turn.mirrored() ? mirrored(source.u(), minU, maxU) : source.u();
            turned.add(new MeshVertex(vertices.get(index).position(), u, source.v()));
        }
        return of(turned, material, cullFace);
    }

    private static double mirrored(double u, double min, double max) {
        if (u == min) return max;
        if (u == max) return min;
        return (min - u) + max;
    }

    public List<MeshVertex> vertices() { return vertices; }
    public int material() { return material; }
    public Optional<BoxFace> cullFace() { return cullFace; }
    public Point3 normal() { return normal; }

    /** Dominant normal axis; exact magnitude ties prefer X, then Y, then Z. */
    public BoxFace lightFace() { return lightFace; }

    private static MeshVertex vertex(double x, double y, double z, double u, double v) {
        return new MeshVertex(new Point3(x, y, z), u, v);
    }

    private static Point3 admitNormal(List<MeshVertex> vertices) {
        Point3 origin = vertices.getFirst().position();
        Point3 normal = crossUnit(difference(vertices.get(1).position(), origin),
                difference(vertices.get(2).position(), origin));
        double extent = 0;
        for (MeshVertex vertex : vertices) {
            Point3 delta = difference(vertex.position(), origin);
            extent = Math.max(extent, maxAbs(delta));
        }
        if (!(extent > 0)) throw new IllegalArgumentException("Quad has no extent");
        Point3 fourth = difference(vertices.get(3).position(), origin);
        double residual = Math.fma(normal.x(), fourth.x() / extent,
                Math.fma(normal.y(), fourth.y() / extent, normal.z() * (fourth.z() / extent)));
        if (!Double.isFinite(residual) || Math.abs(residual) > MAX_RELATIVE_PLANE_RESIDUAL) {
            throw new IllegalArgumentException("Quad is not planar within the admitted numeric residual");
        }
        for (int corner = 0; corner < 4; corner++) {
            Point3 a = vertices.get(corner).position();
            Point3 b = vertices.get((corner + 1) % 4).position();
            Point3 c = vertices.get((corner + 2) % 4).position();
            Point3 turn = crossUnit(difference(b, a), difference(c, b));
            double agreement = Math.fma(normal.x(), turn.x(), Math.fma(normal.y(), turn.y(), normal.z() * turn.z()));
            if (!(agreement > 0)) throw new IllegalArgumentException("Quad must have strictly convex coherent winding");
        }
        return normal;
    }

    private static Point3 difference(Point3 first, Point3 second) {
        return new Point3(first.x() - second.x(), first.y() - second.y(), first.z() - second.z());
    }

    private static double maxAbs(Point3 vector) {
        return Math.max(Math.abs(vector.x()), Math.max(Math.abs(vector.y()), Math.abs(vector.z())));
    }

    private static Point3 crossUnit(Point3 first, Point3 second) {
        double firstScale = maxAbs(first), secondScale = maxAbs(second);
        if (!(firstScale > 0) || !(secondScale > 0)) {
            throw new IllegalArgumentException("Quad edges must be nonzero");
        }
        double ax = first.x() / firstScale, ay = first.y() / firstScale, az = first.z() / firstScale;
        double bx = second.x() / secondScale, by = second.y() / secondScale, bz = second.z() / secondScale;
        double x = differenceOfProducts(ay, bz, az, by);
        double y = differenceOfProducts(az, bx, ax, bz);
        double z = differenceOfProducts(ax, by, ay, bx);
        double scale = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
        if (!(scale > 0)) throw new IllegalArgumentException("Quad turn is degenerate or numerically unresolved");
        x /= scale; y /= scale; z /= scale;
        double length = Math.hypot(Math.hypot(x, y), z);
        return new Point3(x / length, y / length, z / length);
    }

    private static double differenceOfProducts(double a, double b, double c, double d) {
        double product = c * d;
        double error = Math.fma(-c, d, product);
        return Math.fma(a, b, -product) + error;
    }

    private static BoxFace dominantFace(Point3 normal) {
        double x = Math.abs(normal.x()), y = Math.abs(normal.y()), z = Math.abs(normal.z());
        if (x >= y && x >= z) return normal.x() < 0 ? BoxFace.MIN_X : BoxFace.MAX_X;
        if (y >= z) return normal.y() < 0 ? BoxFace.MIN_Y : BoxFace.MAX_Y;
        return normal.z() < 0 ? BoxFace.MIN_Z : BoxFace.MAX_Z;
    }

    private static int determinantSign(double[] m) {
        // Descriptor transforms are cold operations. Exact sign avoids rejecting
        // admitted maps whose determinant magnitude underflows or overflows double.
        BigDecimal a = new BigDecimal(m[0]), b = new BigDecimal(m[1]), c = new BigDecimal(m[2]);
        BigDecimal d = new BigDecimal(m[4]), e = new BigDecimal(m[5]), f = new BigDecimal(m[6]);
        BigDecimal g = new BigDecimal(m[8]), h = new BigDecimal(m[9]), i = new BigDecimal(m[10]);
        int sign = a.multiply(e.multiply(i).subtract(f.multiply(h)))
                .subtract(b.multiply(d.multiply(i).subtract(f.multiply(g))))
                .add(c.multiply(d.multiply(h).subtract(e.multiply(g)))).signum();
        if (sign == 0) throw new IllegalArgumentException("Affine map has no resolved orientation");
        return sign;
    }
}
