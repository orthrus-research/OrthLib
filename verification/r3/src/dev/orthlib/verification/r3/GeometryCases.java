package dev.orthlib.verification.r3;

import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Independent, bounded R3-01 numeric cases; contains no Minecraft or rendering code. */
public final class GeometryCases {
    private static final double NORMAL_TOLERANCE = 2e-12;
    private static final Bounds3 NONUNIT = Bounds3.of(-0.25, 0.125, -0.5, 0.75, 0.875, 0.25);
    private static final MeshMaterial STONE = new MeshMaterial("minecraft:blocks/stone", 0xffffffff, -1, true);

    private GeometryCases() {}

    /** Expected vertices form an unordered position/UV set, not a replacement emission order. */
    public record Sample(String id, MeshDefinition definition, List<MeshVertex> expectedVertices,
            Point3 expectedNormal, BoxFace expectedLightFace) {
        public Sample {
            Objects.requireNonNull(id);
            Objects.requireNonNull(definition);
            expectedVertices = List.copyOf(expectedVertices);
            Objects.requireNonNull(expectedNormal);
            Objects.requireNonNull(expectedLightFace);
        }
    }

    /** Shared registered inputs for separate native format, culling and framebuffer qualification. */
    public static List<Sample> samples() {
        var result = new ArrayList<Sample>(12);
        CaseMap compound = compoundMap();
        for (BoxFace face : BoxFace.values()) {
            MeshQuad base = MeshQuad.cuboidFace(NONUNIT, face, 0, true);
            List<MeshVertex> corners = corners(NONUNIT, face, true);
            result.add(new Sample("geometry_nonunit_" + face.name().toLowerCase(java.util.Locale.ROOT),
                MeshDefinition.of(List.of(base), List.of(STONE)), corners, axisNormal(face), face));
            Point3 normal = compound.normal(face);
            result.add(new Sample("geometry_compound_" + face.name().toLowerCase(java.util.Locale.ROOT),
                MeshDefinition.of(List.of(base.transformed(compound.affine())), List.of(STONE)),
                mapped(corners, compound), normal, dominant(normal)));
        }
        return List.copyOf(result);
    }

    public static void run(Checks c) {
        List<Bounds3> bounds = List.of(Bounds3.of(0, 0, 0, 1, 1, 1), NONUNIT,
            Bounds3.of(-3, -2, -1, 2, 1, 3));
        int baseCases = 0;
        for (int b = 0; b < bounds.size(); b++) for (BoxFace face : BoxFace.values()) {
            for (boolean mirror : new boolean[] {false, true}) {
                String id = "geometry_face_" + b + "_" + face.name().toLowerCase(java.util.Locale.ROOT) + "_" + mirror;
                MeshQuad quad = MeshQuad.cuboidFace(bounds.get(b), face, 1, mirror);
                verifyVertices(c, id, quad, corners(bounds.get(b), face, mirror));
                normal(c, id, quad.normal(), axisNormal(face));
                c.check(id + "_light_face", quad.lightFace() == face);
                c.check(id + "_cull_absent", quad.cullFace().isEmpty());
                c.check(id + "_material", quad.material() == 1);
                c.check(id + "_outward_area", projectedArea(quad, face.axis()) * face.sign() > 0);
                baseCases++;
            }
        }
        c.check("geometry_face_case_count", baseCases == 36);

        List<CaseMap> maps = maps();
        c.check("geometry_map_count", maps.size() == 56);
        int transformedCases = 0;
        for (CaseMap map : maps) for (BoxFace face : BoxFace.values()) {
            String id = "geometry_transform_" + map.id() + "_" + face.name().toLowerCase(java.util.Locale.ROOT);
            MeshQuad base = MeshQuad.cuboidFace(NONUNIT, face, 1, true);
            MeshQuad source = MeshQuad.of(base.vertices(), 1, Optional.of(face));
            MeshQuad result = source.transformed(map.affine());
            Point3 expectedNormal = map.normal(face);
            verifyVertices(c, id, result, mapped(corners(NONUNIT, face, true), map));
            normal(c, id, result.normal(), expectedNormal);
            normal(c, id + "_affine", map.affine().normal(face), expectedNormal);
            c.check(id + "_material", result.material() == 1);
            c.check(id + "_cull_cleared", result.cullFace().isEmpty());
            c.check(id + "_source_cull_preserved", source.cullFace().equals(Optional.of(face)));
            c.check(id + "_light_face", result.lightFace() == dominant(expectedNormal));
            for (int axis = 0; axis < 3; axis++) if (axis != face.axis()) {
                Point3 tangent = map.tangent(axis);
                c.near(id + "_orthogonal_" + axis,
                    result.normal().x() * tangent.x() + result.normal().y() * tangent.y()
                        + result.normal().z() * tangent.z(), 0, NORMAL_TOLERANCE);
            }
            transformedCases++;
        }
        c.check("geometry_transform_case_count", transformedCases == 336);
        admission(c);
        localCoordinates(c);
        c.check("geometry_reusable_sample_count", samples().size() == 12);
    }

    private static void verifyVertices(Checks c, String id, MeshQuad quad, List<MeshVertex> expected) {
        c.check(id + "_vertex_count", quad.vertices().size() == 4);
        boolean[] seen = new boolean[4];
        for (int v = 0; v < quad.vertices().size(); v++) {
            MeshVertex actual = quad.vertices().get(v);
            int match = -1;
            for (int e = 0; e < expected.size(); e++) if (samePosition(actual.position(), expected.get(e).position())) {
                match = e;
                break;
            }
            c.check(id + "_corner_" + v, match >= 0 && !seen[match]);
            if (match >= 0) {
                seen[match] = true;
                c.near(id + "_u_" + v, actual.u(), expected.get(match).u(), 0);
                c.near(id + "_v_" + v, actual.v(), expected.get(match).v(), 0);
            }
        }
        c.check(id + "_all_corners", seen[0] && seen[1] && seen[2] && seen[3]);
    }

    /** Enumerates a rectangular parameter domain; does not encode production's winding table. */
    private static List<MeshVertex> corners(Bounds3 bounds, BoxFace face, boolean mirror) {
        double[] low = components(bounds.minimum()), high = components(bounds.maximum());
        int first = (face.axis() + 1) % 3, second = (face.axis() + 2) % 3;
        var result = new ArrayList<MeshVertex>(4);
        for (int mask = 0; mask < 4; mask++) {
            double[] xyz = low.clone();
            xyz[face.axis()] = face.sign() < 0 ? low[face.axis()] : high[face.axis()];
            xyz[first] = (mask & 1) == 0 ? low[first] : high[first];
            xyz[second] = (mask & 2) == 0 ? low[second] : high[second];
            double u = face.axis() == 0 ? xyz[2] : xyz[0];
            // U runs left to right as seen from outside, as the game's does: reversed on north and east.
            if (face == BoxFace.MIN_Z || face == BoxFace.MAX_X) u = 1 - u;
            double v = face.axis() == 1 ? xyz[2] : 1 - xyz[1];
            if (face == BoxFace.MIN_Y && mirror) v = low[2] + high[2] - v;
            result.add(new MeshVertex(point(xyz), u, v));
        }
        return List.copyOf(result);
    }

    private static double projectedArea(MeshQuad quad, int normalAxis) {
        int first = (normalAxis + 1) % 3, second = (normalAxis + 2) % 3;
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            double[] a = components(quad.vertices().get(i).position());
            double[] b = components(quad.vertices().get((i + 1) % 4).position());
            sum += a[first] * b[second] - b[first] * a[second];
        }
        return sum;
    }

    private static List<MeshVertex> mapped(List<MeshVertex> vertices, CaseMap map) {
        return vertices.stream().map(v -> new MeshVertex(map.point(v.position()), v.u(), v.v())).toList();
    }

    private static List<CaseMap> maps() {
        var result = new ArrayList<CaseMap>(56);
        int proper = 0, improper = 0;
        for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) if (a != b) {
            int third = 3 - a - b;
            int[] permutation = {a, b, third};
            for (int signs = 0; signs < 8; signs++) {
                double[] m = new double[12];
                for (int row = 0; row < 3; row++) m[row * 4 + permutation[row]] = (signs & (1 << row)) == 0 ? 1 : -1;
                CaseMap candidate = new CaseMap("axis_" + a + b + third + "_" + signs, m);
                if (candidate.determinant() > 0) proper++; else improper++;
                result.add(candidate);
            }
        }
        if (proper != 24 || improper != 24) throw new AssertionError("Incorrect signed-axis enumeration");
        result.add(new CaseMap("scale", new double[] {2,0,0,0, 0,0.5,0,0, 0,0,1.5,0}));
        result.add(new CaseMap("reflected_scale", new double[] {-2,0,0,0, 0,0.5,0,0, 0,0,1.5,0}));
        result.add(new CaseMap("shear_x", new double[] {1,0.5,0,0, 0,1,0,0, 0,0,1,0}));
        result.add(new CaseMap("shear_y", new double[] {1,0,0,0, 0,1,-0.25,0, 0,0,1,0}));
        result.add(new CaseMap("shear_z", new double[] {1,0,0,0, 0,1,0,0, 0.5,0,1,0}));
        result.add(new CaseMap("shear_two", new double[] {1,0.5,0.25,0, 0,1,0.5,0, 0,0,1,0}));
        result.add(new CaseMap("translation", new double[] {1,0,0,-8.125, 0,1,0,4.25, 0,0,1,-2.5}));
        result.add(compoundMap());
        return List.copyOf(result);
    }

    private static CaseMap compoundMap() {
        return new CaseMap("compound", new double[] {-2,0.5,0,1.25, 0,0.5,0.25,-0.125, 0,0,1.5,0.5});
    }

    private record CaseMap(String id, double[] m) {
        Affine3 affine() { return Affine3.of(m); }
        Point3 point(Point3 p) {
            double[] v = components(p), output = new double[3];
            for (int row = 0; row < 3; row++) {
                output[row] = m[row * 4] * v[0] + m[row * 4 + 1] * v[1]
                    + m[row * 4 + 2] * v[2] + m[row * 4 + 3];
            }
            return GeometryCases.point(output);
        }
        Point3 tangent(int axis) { return new Point3(m[axis], m[4 + axis], m[8 + axis]); }
        double[][] cofactors() {
            double a=m[0], b=m[1], c=m[2], d=m[4], e=m[5], f=m[6], g=m[8], h=m[9], i=m[10];
            return new double[][] {{e*i-f*h, f*g-d*i, d*h-e*g},
                {c*h-b*i, a*i-c*g, b*g-a*h}, {b*f-c*e, c*d-a*f, a*e-b*d}};
        }
        double determinant() {
            double[][] cofactor = cofactors();
            return m[0] * cofactor[0][0] + m[1] * cofactor[0][1] + m[2] * cofactor[0][2];
        }
        Point3 normal(BoxFace face) {
            double[][] cofactor = cofactors();
            double factor = face.sign() / determinant();
            double x=cofactor[0][face.axis()]*factor, y=cofactor[1][face.axis()]*factor, z=cofactor[2][face.axis()]*factor;
            double length = Math.sqrt(x*x + y*y + z*z);
            return new Point3(x/length, y/length, z/length);
        }
    }

    private static void admission(Checks c) {
        c.check("geometry_local_bound_policy", MeshVertex.MAX_ABSOLUTE_COMPONENT == 4096);
        for (int axis = 0; axis < 3; axis++) for (int sign : new int[] {-1, 1}) {
            String signId = sign < 0 ? "negative" : "positive";
            double[] edge = {0,0,0}; edge[axis] = sign * 4096;
            MeshVertex accepted = new MeshVertex(point(edge), 0, 0);
            c.check("geometry_bound_accept_" + axis + "_" + signId, samePosition(accepted.position(), point(edge)));
            double[] outside = edge.clone(); outside[axis] = sign * Math.nextUp(4096.0);
            rejects(c, "geometry_bound_reject_" + axis + "_" + signId,
                () -> new MeshVertex(point(outside), 0, 0));
        }
        for (int axis = 0; axis < 2; axis++) for (int sign : new int[] {-1, 1}) {
            String signId = sign < 0 ? "negative" : "positive";
            double[] uv = {0,0}; uv[axis] = sign * 4096;
            MeshVertex accepted = new MeshVertex(new Point3(0,0,0), uv[0], uv[1]);
            c.check("geometry_uv_bound_accept_" + axis + "_" + signId, accepted.u() == uv[0] && accepted.v() == uv[1]);
            double[] outside = uv.clone(); outside[axis] = sign * Math.nextUp(4096.0);
            rejects(c, "geometry_uv_bound_reject_" + axis + "_" + signId,
                () -> new MeshVertex(new Point3(0,0,0), outside[0], outside[1]));
        }
        double[] nonfinite = {Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY};
        for (int n = 0; n < nonfinite.length; n++) {
            double value = nonfinite[n];
            for (int axis = 0; axis < 3; axis++) {
                double[] p = {0,0,0}; p[axis] = value;
                rejects(c, "geometry_coordinate_nonfinite_" + n + "_" + axis,
                    () -> new MeshVertex(point(p), 0, 0));
            }
            rejects(c, "geometry_u_nonfinite_" + n, () -> vertex(0,0,0,value,0));
            rejects(c, "geometry_v_nonfinite_" + n, () -> vertex(0,0,0,0,value));
            rejects(c, "geometry_map_nonfinite_" + n, () -> Affine3.translation(value,0,0));
        }

        List<MeshVertex> square = List.of(vertex(0,0,0,0,0), vertex(1,0,0,1,0),
            vertex(1,1,0,1,1), vertex(0,1,0,0,1));
        rejects(c, "geometry_duplicate", () -> quad(List.of(square.get(0),square.get(1),square.get(1),square.get(3))));
        rejects(c, "geometry_collinear", () -> quad(List.of(square.get(0),square.get(1),vertex(2,0,0,2,0),square.get(3))));
        rejects(c, "geometry_concave", () -> quad(List.of(square.get(0),square.get(1),vertex(0.25,0.25,0,1,1),square.get(3))));
        rejects(c, "geometry_bowtie", () -> quad(List.of(square.get(0),square.get(2),square.get(1),square.get(3))));
        rejects(c, "geometry_nonplanar", () -> quad(List.of(square.get(0),square.get(1),square.get(2),vertex(0,1,1e-8,0,1))));
        MeshQuad residual = quad(List.of(square.get(0),square.get(1),square.get(2),vertex(0,1,1e-12,0,1)));
        c.check("geometry_planar_residual_admitted", residual.vertices().size() == 4);
        rejects(c, "geometry_three_vertices", () -> quad(square.subList(0,3)));
        rejects(c, "geometry_five_vertices", () -> quad(List.of(square.get(0),square.get(1),square.get(2),square.get(3),square.get(0))));
        rejects(c, "geometry_negative_material", () -> MeshQuad.of(square,-1,Optional.empty()));
        rejects(c, "geometry_absent_material", () -> MeshDefinition.of(List.of(MeshQuad.of(square,1,Optional.empty())),List.of(STONE)));
        rejects(c, "geometry_empty_materials", () -> MeshDefinition.of(List.of(quad(square)),List.of()));
        rejects(c, "geometry_empty_mesh", () -> MeshDefinition.of(List.of(),List.of(STONE)));
        rejects(c, "geometry_singular_map", () -> Affine3.scale(1,0,1));
        rejects(c, "geometry_singular_shear", () -> Affine3.of(1,1,0,0, 1,1,0,0, 0,0,1,0));
        rejects(c, "geometry_transformed_bound", () -> quad(square).transformed(Affine3.translation(4096,0,0)));
        MeshQuad tiny = MeshQuad.cuboidFace(Bounds3.of(0,0,0,Math.scalb(1.0,-55),1,1),BoxFace.MIN_Y,0,false);
        rejects(c, "geometry_double_translation_collapse", () -> tiny.transformed(Affine3.translation(16,0,0)));

        var mutable = new ArrayList<>(square);
        MeshQuad detached = quad(mutable);
        mutable.clear();
        c.check("geometry_quad_defensive_copy", detached.vertices().equals(square));
        unsupported(c, "geometry_quad_unmodifiable", () -> detached.vertices().clear());
        var meshes = new ArrayList<>(List.of(detached));
        var materials = new ArrayList<>(List.of(STONE));
        MeshDefinition definition = MeshDefinition.of(meshes,materials);
        meshes.clear(); materials.clear();
        c.check("geometry_definition_defensive_copy", definition.quadCount()==1 && definition.materialCount()==1
            && definition.vertexCount()==4 && definition.quads().getFirst()==detached && definition.materials().getFirst()==STONE);
        unsupported(c, "geometry_definition_quads_unmodifiable", () -> definition.quads().clear());
        unsupported(c, "geometry_definition_materials_unmodifiable", () -> definition.materials().clear());

        MeshVertex zeros = vertex(-0.0,0,-0.0,-0.0,0.0);
        c.check("geometry_signed_zero_input", Double.doubleToRawLongBits(zeros.position().x())==Long.MIN_VALUE
            && Double.doubleToRawLongBits(zeros.u())==Long.MIN_VALUE && Double.doubleToRawLongBits(zeros.v())==0);
        MeshQuad signed = quad(List.of(zeros,square.get(1),square.get(2),square.get(3))).transformed(Affine3.scale(-1,1,1));
        MeshVertex signedOrigin = signed.vertices().stream().filter(v -> v.position().x()==0 && v.position().y()==0).findFirst().orElseThrow();
        c.check("geometry_signed_zero_uv_transform", Double.doubleToRawLongBits(signedOrigin.u())==Long.MIN_VALUE
            && Double.doubleToRawLongBits(signedOrigin.v())==0);

        MeshQuad narrow = MeshQuad.cuboidFace(Bounds3.of(1,0,0,1+Math.scalb(1.0,-30),1,1),BoxFace.MAX_Y,0,false);
        c.check("geometry_double_admits_float_collapsing_edge", narrow.vertices().stream().map(v -> v.position().x()).distinct().count()==2
            && narrow.vertices().stream().map(v -> (float)v.position().x()).distinct().count()==1);
    }

    private static void localCoordinates(Checks c) {
        long[] positions = {Integer.MIN_VALUE,-30_000_001,-17,-16,-1,0,15,16,1_073_741_824,Integer.MAX_VALUE};
        int lossyFloatFirst = 0;
        for (int index = 0; index < positions.length; index++) {
            long world = positions[index], origin = Math.floorDiv(world,16L)*16L;
            long offset = Math.subtractExact(world,origin);
            double local = offset + 0.125;
            MeshVertex vertex = vertex(local,0.25,0.5,0,0);
            c.check("geometry_local_integer_" + index, offset>=0 && offset<16 && world==Math.addExact(origin,offset));
            c.near("geometry_local_float_" + index, (double)(float)vertex.position().x(), local,0);
            float narrowedFirst = (float)(world+0.125)-(float)origin;
            if ((double)narrowedFirst != local) lossyFloatFirst++;
        }
        c.check("geometry_world_first_narrowing_loss_observed", lossyFloatFirst>0);
    }

    private static MeshQuad quad(List<MeshVertex> vertices) { return MeshQuad.of(vertices,0,Optional.empty()); }
    private static MeshVertex vertex(double x,double y,double z,double u,double v) { return new MeshVertex(new Point3(x,y,z),u,v); }
    private static double[] components(Point3 p) { return new double[] {p.x(),p.y(),p.z()}; }
    private static Point3 point(double[] p) { return new Point3(p[0],p[1],p[2]); }
    private static boolean samePosition(Point3 a,Point3 b) { return a.x()==b.x() && a.y()==b.y() && a.z()==b.z(); }
    private static Point3 axisNormal(BoxFace face) {
        double[] p = new double[3]; p[face.axis()]=face.sign(); return point(p);
    }
    private static BoxFace dominant(Point3 p) {
        double[] v=components(p); int axis=0;
        for (int i=1;i<3;i++) if (Math.abs(v[i])>Math.abs(v[axis])) axis=i;
        return BoxFace.values()[axis*2+(v[axis]<0 ? 0 : 1)];
    }
    private static void normal(Checks c,String id,Point3 actual,Point3 expected) {
        c.near(id+"_normal_x",actual.x(),expected.x(),NORMAL_TOLERANCE);
        c.near(id+"_normal_y",actual.y(),expected.y(),NORMAL_TOLERANCE);
        c.near(id+"_normal_z",actual.z(),expected.z(),NORMAL_TOLERANCE);
    }
    private static void rejects(Checks c,String id,Runnable action) { exception(c,id,action,IllegalArgumentException.class); }
    private static void unsupported(Checks c,String id,Runnable action) { exception(c,id,action,UnsupportedOperationException.class); }
    private static void exception(Checks c,String id,Runnable action,Class<? extends RuntimeException> expected) {
        boolean rejected=false;
        try { action.run(); } catch (RuntimeException failure) { rejected=expected.isInstance(failure); }
        c.check(id,rejected);
    }
}
