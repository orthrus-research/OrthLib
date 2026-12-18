import dev.orthlib.api.geometry.Affine3;
import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** External pure consumer, independently compiled against core and embedded-core MCP exports. */
public final class MeshConsumerProbe {
    private static final LinkedHashSet<String> CHECKS = new LinkedHashSet<>();

    public static void main(String[] args) {
        check("java26", Runtime.version().feature() == 26);
        var material = new MeshMaterial("consumer:machine/body", 0x7f1265ab, -1, true);
        var overlayMaterial = new MeshMaterial("consumer:machine/overlay", 0xaaff8800, 65535, false);
        check("material_channels_policy", material.argb() == 0x7f1265ab && material.tintIndex() == -1
            && material.diffuse() && overlayMaterial.tintIndex() == 65535 && !overlayMaterial.diffuse());

        Bounds3 bounds = new Bounds3(new Point3(-2, -3, -4), new Point3(3, 5, 6));
        var faces = new ArrayList<MeshQuad>();
        boolean oriented = true;
        for (BoxFace face : BoxFace.values()) {
            MeshQuad quad = MeshQuad.cuboidFace(bounds, face, 0, false);
            faces.add(quad);
            Point3 expected = switch (face) {
                case MIN_X -> new Point3(-1, 0, 0);
                case MAX_X -> new Point3(1, 0, 0);
                case MIN_Y -> new Point3(0, -1, 0);
                case MAX_Y -> new Point3(0, 1, 0);
                case MIN_Z -> new Point3(0, 0, -1);
                case MAX_Z -> new Point3(0, 0, 1);
            };
            oriented &= close(quad.normal(), expected) && quad.lightFace() == face
                && quad.cullFace().isEmpty() && windingAgrees(quad, expected);
        }
        check("six_face_winding_normals", oriented && faces.size() == 6);
        MeshQuad down = MeshQuad.cuboidFace(bounds, BoxFace.MIN_Y, 0, true);
        MeshQuad plainDown = faces.get(2);
        boolean mirrored = true;
        for (int index = 0; index < 4; index++) {
            MeshVertex a = down.vertices().get(index), b = plainDown.vertices().get(index);
            mirrored &= a.position().equals(b.position()) && a.u() == b.u() && a.v() == 2 - b.v();
        }
        check("nonunit_down_uv_mirror", mirrored && down.vertices().getFirst().v() == 6);

        MeshQuad explicitCull = MeshQuad.of(faces.getFirst().vertices(), 0, Optional.of(BoxFace.MAX_Z));
        check("explicit_cull_policy", explicitCull.cullFace().orElseThrow() == BoxFace.MAX_Z
            && explicitCull.lightFace() == BoxFace.MIN_X);
        check("transform_clears_cull", explicitCull.transformed(Affine3.identity()).cullFace().isEmpty());
        MeshQuad east = faces.get(1);
        Affine3 reflection = Affine3.scale(-2, 3, 0.5);
        MeshQuad reflected = east.transformed(reflection);
        boolean reflectedUvs = true;
        for (int index = 0; index < 4; index++) {
            MeshVertex source = east.vertices().get(index == 0 ? 0 : 4 - index);
            MeshVertex actual = reflected.vertices().get(index);
            reflectedUvs &= actual.position().equals(reflection.toQuery(source.position()))
                && actual.u() == source.u() && actual.v() == source.v();
        }
        check("reflection_winding_uv_attachment", reflectedUvs && close(reflected.normal(), new Point3(-1, 0, 0))
            && windingAgrees(reflected, new Point3(-1, 0, 0)));
        MeshQuad sheared = east.transformed(Affine3.of(2, 0.5, 0, -2, 0, 3, 0, 1, 0, 0, 0.5, -1));
        check("nonuniform_shear_normal", close(sheared.normal(), new Point3(6 / Math.sqrt(37), -1 / Math.sqrt(37), 0)));

        var vertexInput = new ArrayList<>(down.vertices());
        MeshQuad copiedQuad = MeshQuad.of(vertexInput, 1, Optional.empty());
        vertexInput.clear();
        check("quad_defensive_copy", copiedQuad.vertices().size() == 4 && copiedQuad.material() == 1);
        check("quad_vertices_immutable", rejects(UnsupportedOperationException.class, () -> copiedQuad.vertices().clear()));
        var quadInput = new ArrayList<>(List.of(east, copiedQuad));
        var materialInput = new ArrayList<>(List.of(material, overlayMaterial));
        MeshDefinition machine = MeshDefinition.of(quadInput, materialInput);
        quadInput.clear(); materialInput.clear();
        check("definition_order_and_counts", machine.quadCount() == 2 && machine.vertexCount() == 8
            && machine.materialCount() == 2 && machine.quads().get(0) == east && machine.quads().get(1) == copiedQuad);
        check("definition_defensive_copy", machine.materials().get(0).equals(material)
            && machine.materials().get(1).equals(overlayMaterial));
        check("definition_lists_immutable", rejects(UnsupportedOperationException.class, () -> machine.quads().clear())
            && rejects(UnsupportedOperationException.class, () -> machine.materials().clear()));

        MeshVertex boundary = new MeshVertex(new Point3(-4096, 4096, 0), -4096, 4096);
        check("inclusive_local_numeric_bounds", boundary.u() == -4096 && boundary.position().y() == 4096);
        MeshVertex signedZero = new MeshVertex(new Point3(0, 0, 0), -0.0, 0.0);
        check("signed_zero_uv_preserved", Double.doubleToRawLongBits(signedZero.u()) == Long.MIN_VALUE);
        check("reject_nonfinite_uv", rejects(IllegalArgumentException.class,
            () -> new MeshVertex(new Point3(0, 0, 0), Double.NaN, 0))
            && rejects(IllegalArgumentException.class, () -> new MeshVertex(new Point3(0, 0, 0), 0, Double.POSITIVE_INFINITY)));
        check("reject_excess_coordinates_uv", rejects(IllegalArgumentException.class,
            () -> new MeshVertex(new Point3(Math.nextUp(4096.0), 0, 0), 0, 0))
            && rejects(IllegalArgumentException.class, () -> new MeshVertex(new Point3(0, 0, 0), Math.nextDown(-4096.0), 0)));
        check("reject_invalid_material_id", rejects(IllegalArgumentException.class,
            () -> new MeshMaterial("Consumer:bad", 0, -1, false))
            && rejects(IllegalArgumentException.class, () -> new MeshMaterial("consumer:" + "a".repeat(256), 0, -1, false)));
        check("reject_tint_range", rejects(IllegalArgumentException.class,
            () -> new MeshMaterial("consumer:a", 0, -2, false))
            && rejects(IllegalArgumentException.class, () -> new MeshMaterial("consumer:a", 0, 65536, false)));
        check("reject_wrong_vertex_count", rejects(IllegalArgumentException.class,
            () -> MeshQuad.of(down.vertices().subList(0, 3), 0, Optional.empty()))
            && rejects(IllegalArgumentException.class, () -> MeshQuad.of(Collections.nCopies(5, down.vertices().getFirst()), 0, Optional.empty())));
        check("reject_negative_material", rejects(IllegalArgumentException.class,
            () -> MeshQuad.of(down.vertices(), -1, Optional.empty())));
        check("reject_missing_material", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(List.of(copiedQuad), List.of(material))));
        check("reject_nonplanar", rejects(IllegalArgumentException.class,
            () -> quad(vertex(0, 0, 0), vertex(1, 0, 0), vertex(1, 1, 0), vertex(0, 1, 0.01))));
        check("reject_duplicate", rejects(IllegalArgumentException.class,
            () -> quad(vertex(0, 0, 0), vertex(1, 0, 0), vertex(1, 1, 0), vertex(0, 0, 0))));
        check("reject_collinear", rejects(IllegalArgumentException.class,
            () -> quad(vertex(0, 0, 0), vertex(1, 0, 0), vertex(2, 0, 0), vertex(0, 1, 0))));
        check("reject_bowtie", rejects(IllegalArgumentException.class,
            () -> quad(vertex(0, 0, 0), vertex(1, 1, 0), vertex(0, 1, 0), vertex(1, 0, 0))));
        check("reject_concave", rejects(IllegalArgumentException.class,
            () -> quad(vertex(0, 0, 0), vertex(2, 0, 0), vertex(0.5, 0.5, 0), vertex(0, 2, 0))));
        check("reject_transform_outside_bound", rejects(IllegalArgumentException.class,
            () -> east.transformed(Affine3.translation(4096, 0, 0))));
        double small = Math.nextUp(1000.0);
        MeshQuad fine = quad(vertex(1000, 1000, 0), vertex(small, 1000, 0), vertex(small, small, 0), vertex(1000, small, 0));
        check("double_geometry_native_precision_separate", fine.lightFace() == BoxFace.MAX_Z
            && (float) small == (float) 1000.0);

        check("reject_empty_definition", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(List.of(), List.of(material)))
            && rejects(IllegalArgumentException.class, () -> MeshDefinition.of(List.of(east), List.of())));
        MeshDefinition maximum = MeshDefinition.of(Collections.nCopies(16384, east), Collections.nCopies(16384, material));
        check("maximum_definition_budget", maximum.quadCount() == 16384 && maximum.materialCount() == 16384
            && maximum.vertexCount() == 65536);
        check("oversize_quad_list_before_traversal", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(sizeOnly(16385), List.of(material))));
        AtomicInteger quadReads = new AtomicInteger();
        List<MeshQuad> observedQuads = new AbstractList<>() {
            @Override public int size() { return 1; }
            @Override public MeshQuad get(int index) { quadReads.incrementAndGet(); return east; }
        };
        check("oversize_material_before_quad_traversal", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(observedQuads, sizeOnly(16385))) && quadReads.get() == 0);
        check("reject_missing_iterator_element", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(miscounted(List.of()), List.of(material))));
        check("reject_extra_iterator_element", rejects(IllegalArgumentException.class,
            () -> MeshDefinition.of(miscounted(List.of(east, east)), List.of(material))));
        var nullQuad = new ArrayList<MeshQuad>(); nullQuad.add(null);
        check("reject_null_elements", rejects(NullPointerException.class,
            () -> MeshDefinition.of(nullQuad, List.of(material))));
        System.out.println("{\"checks\":[\"" + String.join("\",\"", CHECKS)
            + "\"],\"javaRuntimeVersion\":\"" + System.getProperty("java.runtime.version")
            + "\",\"artifactCodeSource\":\"" + MeshDefinition.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeExecuted\":false}");
    }

    private static MeshVertex vertex(double x, double y, double z) {
        return new MeshVertex(new Point3(x, y, z), x, y);
    }
    private static MeshQuad quad(MeshVertex... vertices) {
        return MeshQuad.of(List.of(vertices), 0, Optional.empty());
    }
    private static boolean close(Point3 a, Point3 b) {
        return Math.abs(a.x() - b.x()) <= 1e-12 && Math.abs(a.y() - b.y()) <= 1e-12 && Math.abs(a.z() - b.z()) <= 1e-12;
    }
    private static boolean windingAgrees(MeshQuad quad, Point3 normal) {
        for (int i = 0; i < 4; i++) {
            Point3 a = quad.vertices().get(i).position(), b = quad.vertices().get((i + 1) % 4).position();
            Point3 c = quad.vertices().get((i + 2) % 4).position();
            double x1 = b.x() - a.x(), y1 = b.y() - a.y(), z1 = b.z() - a.z();
            double x2 = c.x() - b.x(), y2 = c.y() - b.y(), z2 = c.z() - b.z();
            if (!((y1 * z2 - z1 * y2) * normal.x() + (z1 * x2 - x1 * z2) * normal.y()
                + (x1 * y2 - y1 * x2) * normal.z() > 0)) return false;
        }
        return true;
    }
    private static <T> List<T> sizeOnly(int count) {
        return new AbstractList<>() {
            @Override public int size() { return count; }
            @Override public T get(int index) { throw new AssertionError("Rejected count was traversed"); }
        };
    }
    private static <T> List<T> miscounted(List<T> actual) {
        return new AbstractList<>() {
            @Override public int size() { return 1; }
            @Override public T get(int index) { throw new AssertionError("Fixture requires bounded iterator copying"); }
            @Override public Iterator<T> iterator() { return actual.iterator(); }
        };
    }
    private static boolean rejects(Class<? extends Throwable> expected, Runnable action) {
        try { action.run(); return false; }
        catch (RuntimeException failure) { if (expected.isInstance(failure)) return true; throw failure; }
    }
    private static void check(String name, boolean condition) {
        if (!condition || !CHECKS.add(name)) throw new AssertionError("Exported mesh consumer check failed: " + name);
    }
}
