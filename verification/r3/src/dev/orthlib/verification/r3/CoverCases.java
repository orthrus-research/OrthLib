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

/** Independent consumer-policy fixtures; no Minecraft, native layer or cover owner is installed. */
public final class CoverCases {
    public static final int CASE_COUNT = 2304;
    public static final double FRONT_OFFSET = 0.001;
    private static final double EPSILON = 1e-12;
    private static final Bounds3 UNIT = Bounds3.of(0, 0, 0, 1, 1, 1);
    private static final List<Double> THICKNESSES = List.of(0.0, 1.0 / 64, 1.0 / 16);
    private static final List<Integer> PAINTS = List.of(0xff3a7cb1, 0xffb26319);

    private CoverCases() { }

    public enum Side {
        DOWN(BoxFace.MIN_Y), UP(BoxFace.MAX_Y), NORTH(BoxFace.MIN_Z),
        SOUTH(BoxFace.MAX_Z), WEST(BoxFace.MIN_X), EAST(BoxFace.MAX_X);

        private final BoxFace face;
        Side(BoxFace face) { this.face = face; }
        public BoxFace face() { return face; }
        public int axis() { return face.axis(); }
        public int sign() { return face.sign(); }
    }

    /** Names only: the fixture never binds native render-layer state. */
    public enum Layer { SOLID, CUTOUT_MIPPED, CUTOUT, TRANSLUCENT }

    public record Input(Side side, double thickness, boolean present, Layer layer,
                        boolean layerAdmitted, boolean holderBacks, boolean coverBacks, int plateArgb) {
        public Input {
            Objects.requireNonNull(side);
            Objects.requireNonNull(layer);
            if (!Double.isFinite(thickness) || thickness < 0 || thickness > 1) {
                throw new IllegalArgumentException("Fixture thickness must lie in [0,1]");
            }
        }
    }

    public record Fixture(List<MeshQuad> plateQuads, Optional<MeshQuad> front, Optional<MeshQuad> back,
                          Optional<Bounds3> collisionBounds, Optional<MeshDefinition> mesh) {
        public Fixture {
            plateQuads = List.copyOf(plateQuads);
            Objects.requireNonNull(front);
            Objects.requireNonNull(back);
            Objects.requireNonNull(collisionBounds);
            Objects.requireNonNull(mesh);
        }
    }

    public record Case(String id, Input input, Fixture fixture, int expectedPlateQuads,
                       int expectedFrontQuads, int expectedBackQuads, boolean expectedCollision) { }

    /** Oracle extent may be a plane; it is deliberately not the positive-volume Bounds3 contract. */
    public record Extent(Point3 minimum, Point3 maximum) { }

    /** Frozen reusable inputs for the standalone runner and a separately qualified native fixture. */
    public static List<Case> cases() {
        var result = new ArrayList<Case>(CASE_COUNT);
        int[] expectedPlateByPresenceLayerZero = {0, 0, 0, 0, 0, 0, 6, 0};
        int[] expectedFrontByPresenceLayerZero = {0, 0, 0, 0, 0, 0, 1, 1};
        for (Side side : Side.values()) for (double thickness : THICKNESSES)
            for (boolean present : List.of(false, true)) for (Layer layer : Layer.values())
                for (boolean admitted : List.of(false, true)) for (boolean holderBacks : List.of(false, true))
                    for (boolean coverBacks : List.of(false, true)) for (int paint : PAINTS) {
                        Input input = new Input(side, thickness, present, layer, admitted, holderBacks, coverBacks, paint);
                        int key = (present ? 4 : 0) | (admitted ? 2 : 0) | (thickness == 0 ? 1 : 0);
                        int expectedBack = key == 7 && holderBacks && coverBacks ? 1 : 0;
                        String id = "cover_case_" + result.size();
                        result.add(new Case(id, input, build(input), expectedPlateByPresenceLayerZero[key],
                            expectedFrontByPresenceLayerZero[key], expectedBack, present && thickness > 0));
                    }
        return List.copyOf(result);
    }

    /** Consumer composition only; absence is represented before invoking the nonempty mesh API. */
    public static Fixture build(Input input) {
        Objects.requireNonNull(input);
        Optional<Bounds3> collision = input.present() && input.thickness() > 0
            ? Optional.of(plateBounds(input.side(), input.thickness())) : Optional.empty();
        if (!input.present() || !input.layerAdmitted()) {
            return new Fixture(List.of(), Optional.empty(), Optional.empty(), collision, Optional.empty());
        }
        var plates = new ArrayList<MeshQuad>(6);
        if (input.thickness() > 0) {
            Bounds3 bounds = collision.orElseThrow();
            for (BoxFace face : BoxFace.values()) plates.add(MeshQuad.cuboidFace(bounds, face, 0, false));
        }
        Side side = input.side();
        MeshQuad surface = MeshQuad.cuboidFace(UNIT, side.face(), 1, false);
        double[] offset = new double[3];
        offset[side.axis()] = side.sign() * FRONT_OFFSET;
        MeshQuad front = surface.transformed(Affine3.translation(offset[0], offset[1], offset[2]));
        Optional<MeshQuad> back = Optional.empty();
        if (input.thickness() == 0 && input.holderBacks() && input.coverBacks()) {
            double nx = side.axis() == 0 ? side.sign() : 0;
            double ny = side.axis() == 1 ? side.sign() : 0;
            double nz = side.axis() == 2 ? side.sign() : 0;
            // Exact half-turn about the block center, after translation inward by one side vector.
            Affine3 reverse = side.axis() == 1
                ? Affine3.of(1, 0, 0, 0, 0, -1, 0, 1 + ny, 0, 0, -1, 1)
                : Affine3.of(-1, 0, 0, 1 + nx, 0, 1, 0, 0, 0, 0, -1, 1 + nz);
            back = Optional.of(surface.transformed(reverse));
        }
        var quads = new ArrayList<MeshQuad>(plates);
        quads.add(front);
        back.ifPresent(quads::add);
        var materials = List.of(new MeshMaterial("orthlib:verification/cover-plate", input.plateArgb(), -1, true),
            new MeshMaterial("orthlib:verification/cover-front", 0xffffffff, -1, true));
        return new Fixture(plates, Optional.of(front), back, collision,
            Optional.of(MeshDefinition.of(quads, materials)));
    }

    private static Bounds3 plateBounds(Side side, double thickness) {
        double[] low = {0, 0, 0}, high = {1, 1, 1};
        if (side.sign() < 0) high[side.axis()] = thickness;
        else low[side.axis()] = 1 - thickness;
        return Bounds3.of(low[0], low[1], low[2], high[0], high[1], high[2]);
    }

    /** Independent explicit six-side table, including a legal flat extent for zero thickness. */
    public static Extent expectedPlateExtent(Side side, double thickness) {
        return switch (side) {
            case DOWN -> extent(0, 0, 0, 1, thickness, 1);
            case UP -> extent(0, 1 - thickness, 0, 1, 1, 1);
            case NORTH -> extent(0, 0, 0, 1, 1, thickness);
            case SOUTH -> extent(0, 0, 1 - thickness, 1, 1, 1);
            case WEST -> extent(0, 0, 0, thickness, 1, 1);
            case EAST -> extent(1 - thickness, 0, 0, 1, 1, 1);
        };
    }

    public static Extent expectedFrontExtent(Side side) {
        return switch (side) {
            case DOWN -> extent(0, -0.001, 0, 1, -0.001, 1);
            case UP -> extent(0, 1.001, 0, 1, 1.001, 1);
            case NORTH -> extent(0, 0, -0.001, 1, 1, -0.001);
            case SOUTH -> extent(0, 0, 1.001, 1, 1, 1.001);
            case WEST -> extent(-0.001, 0, 0, -0.001, 1, 1);
            case EAST -> extent(1.001, 0, 0, 1.001, 1, 1);
        };
    }

    public static Extent expectedBackExtent(Side side) {
        return switch (side) {
            case DOWN -> extent(0, 0, 0, 1, 0, 1);
            case UP -> extent(0, 1, 0, 1, 1, 1);
            case NORTH -> extent(0, 0, 0, 1, 1, 0);
            case SOUTH -> extent(0, 0, 1, 1, 1, 1);
            case WEST -> extent(0, 0, 0, 0, 1, 1);
            case EAST -> extent(1, 0, 0, 1, 1, 1);
        };
    }

    public static void run(Checks checks) {
        List<Case> cases = cases();
        int drawables = 0, plateCount = 0, frontCount = 0, backCount = 0, collisions = 0;
        for (Case example : cases) {
            String id = example.id();
            Input input = example.input();
            Fixture fixture = example.fixture();
            checks.check(id + "_plate_count", fixture.plateQuads().size() == example.expectedPlateQuads());
            checks.check(id + "_front_count", fixture.front().isPresent() == (example.expectedFrontQuads() == 1));
            checks.check(id + "_back_count", fixture.back().isPresent() == (example.expectedBackQuads() == 1));
            checks.check(id + "_collision", fixture.collisionBounds().isPresent() == example.expectedCollision());
            checks.check(id + "_drawable", fixture.mesh().isPresent() == (example.expectedFrontQuads() == 1));
            plateCount += fixture.plateQuads().size();
            frontCount += fixture.front().isPresent() ? 1 : 0;
            backCount += fixture.back().isPresent() ? 1 : 0;
            if (fixture.collisionBounds().isPresent()) {
                collisions++;
                Bounds3 actual = fixture.collisionBounds().orElseThrow();
                Extent expected = expectedPlateExtent(input.side(), input.thickness());
                point(checks, id + "_collision_min", actual.minimum(), expected.minimum());
                point(checks, id + "_collision_max", actual.maximum(), expected.maximum());
            }
            if (fixture.mesh().isEmpty()) continue;
            drawables++;
            MeshDefinition mesh = fixture.mesh().orElseThrow();
            checks.check(id + "_mesh_count", mesh.quadCount() == example.expectedPlateQuads()
                + example.expectedFrontQuads() + example.expectedBackQuads());
            checks.check(id + "_palette", mesh.materialCount() == 2
                && mesh.materials().get(0).argb() == input.plateArgb()
                && mesh.materials().get(1).argb() == 0xffffffff
                && mesh.materials().stream().allMatch(material -> material.tintIndex() == -1 && material.diffuse()));
            checks.check(id + "_order", mesh.quads().subList(0, fixture.plateQuads().size()).equals(fixture.plateQuads())
                && mesh.quads().get(fixture.plateQuads().size()) == fixture.front().orElseThrow()
                && (fixture.back().isEmpty() || mesh.quads().getLast() == fixture.back().orElseThrow()));
            Extent plate = expectedPlateExtent(input.side(), input.thickness());
            for (int i = 0; i < fixture.plateQuads().size(); i++) {
                BoxFace face = BoxFace.values()[i];
                MeshQuad quad = fixture.plateQuads().get(i);
                checkQuad(checks, id + "_plate_" + i, quad, facePlane(plate, face), face, 0, input.side(), 0);
            }
            checkQuad(checks, id + "_front", fixture.front().orElseThrow(), expectedFrontExtent(input.side()),
                input.side().face(), 1, input.side(), 1);
            if (fixture.back().isPresent()) {
                checkQuad(checks, id + "_back", fixture.back().orElseThrow(), expectedBackExtent(input.side()),
                    opposite(input.side().face()), 1, input.side(), 2);
            }
        }
        checks.check("cover_total_cases", cases.size() == CASE_COUNT);
        checks.check("cover_total_drawables", drawables == 576);
        checks.check("cover_total_plates", plateCount == 2304);
        checks.check("cover_total_fronts", frontCount == 576);
        checks.check("cover_total_backs", backCount == 48);
        checks.check("cover_total_collision_bounds", collisions == 768);
        checks.check("cover_total_combined_quads", plateCount + frontCount + backCount == 2928);
    }

    private static void checkQuad(Checks checks, String id, MeshQuad quad, Extent expected, BoxFace normal,
                                  int material, Side attachedSide, int operation) {
        checks.check(id + "_material_cull", quad.material() == material && quad.cullFace().isEmpty());
        checks.check(id + "_light_face", quad.lightFace() == normal);
        for (int axis = 0; axis < 3; axis++) {
            checks.near(id + "_normal_" + axis, coordinate(quad.normal(), axis),
                axis == normal.axis() ? normal.sign() : 0, EPSILON);
        }
        int cornerMask = 0;
        double[] vectorArea = new double[3];
        for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
            MeshVertex vertex = quad.vertices().get(vertexIndex);
            Point3 p = vertex.position(), next = quad.vertices().get((vertexIndex + 1) & 3).position();
            int corner = 0, cornerAxis = 0;
            for (int axis = 0; axis < 3; axis++) {
                double actual = coordinate(p, axis), low = coordinate(expected.minimum(), axis);
                double high = coordinate(expected.maximum(), axis);
                boolean upper = Math.abs(actual - high) <= EPSILON;
                checks.check(id + "_vertex_" + vertexIndex + "_axis_" + axis,
                    upper || Math.abs(actual - low) <= EPSILON);
                if (axis != normal.axis()) {
                    if (upper) corner |= 1 << cornerAxis;
                    cornerAxis++;
                }
            }
            cornerMask |= 1 << corner;
            Point3 original = operation == 0 ? p : operation == 1 ? frontLocal(attachedSide, p) : backLocal(attachedSide, p);
            int uvAxis = operation == 0 ? normal.axis() : attachedSide.axis();
            // The source face's U runs left to right as seen from outside, as the game's does: reversed on north and east.
            BoxFace source = operation == 0 ? normal : attachedSide.face();
            double u = uvAxis == 0 ? original.z() : original.x();
            if (source == BoxFace.MIN_Z || source == BoxFace.MAX_X) u = 1 - u;
            checks.near(id + "_u_" + vertexIndex, vertex.u(), u, EPSILON);
            checks.near(id + "_v_" + vertexIndex, vertex.v(), uvAxis == 1 ? original.z() : 1 - original.y(), EPSILON);
            vectorArea[0] += (p.y() - next.y()) * (p.z() + next.z());
            vectorArea[1] += (p.z() - next.z()) * (p.x() + next.x());
            vectorArea[2] += (p.x() - next.x()) * (p.y() + next.y());
        }
        checks.check(id + "_four_corners", cornerMask == 15);
        double expectedArea = 1;
        for (int axis = 0; axis < 3; axis++) if (axis != normal.axis()) {
            expectedArea *= coordinate(expected.maximum(), axis) - coordinate(expected.minimum(), axis);
        }
        checks.near(id + "_oriented_area", vectorArea[normal.axis()] * normal.sign() / 2, expectedArea, EPSILON);
    }

    private static Point3 frontLocal(Side side, Point3 p) {
        return switch (side) {
            case DOWN -> new Point3(p.x(), p.y() + 0.001, p.z());
            case UP -> new Point3(p.x(), p.y() - 0.001, p.z());
            case NORTH -> new Point3(p.x(), p.y(), p.z() + 0.001);
            case SOUTH -> new Point3(p.x(), p.y(), p.z() - 0.001);
            case WEST -> new Point3(p.x() + 0.001, p.y(), p.z());
            case EAST -> new Point3(p.x() - 0.001, p.y(), p.z());
        };
    }

    private static Point3 backLocal(Side side, Point3 p) {
        return switch (side) {
            case DOWN -> new Point3(p.x(), -p.y(), 1 - p.z());
            case UP -> new Point3(p.x(), 2 - p.y(), 1 - p.z());
            case NORTH -> new Point3(1 - p.x(), p.y(), -p.z());
            case SOUTH -> new Point3(1 - p.x(), p.y(), 2 - p.z());
            case WEST -> new Point3(-p.x(), p.y(), 1 - p.z());
            case EAST -> new Point3(2 - p.x(), p.y(), 1 - p.z());
        };
    }

    private static Extent facePlane(Extent bounds, BoxFace face) {
        double[] low = {bounds.minimum().x(), bounds.minimum().y(), bounds.minimum().z()};
        double[] high = {bounds.maximum().x(), bounds.maximum().y(), bounds.maximum().z()};
        if (face.sign() < 0) high[face.axis()] = low[face.axis()];
        else low[face.axis()] = high[face.axis()];
        return extent(low[0], low[1], low[2], high[0], high[1], high[2]);
    }

    private static BoxFace opposite(BoxFace face) {
        return switch (face) {
            case MIN_X -> BoxFace.MAX_X;
            case MAX_X -> BoxFace.MIN_X;
            case MIN_Y -> BoxFace.MAX_Y;
            case MAX_Y -> BoxFace.MIN_Y;
            case MIN_Z -> BoxFace.MAX_Z;
            case MAX_Z -> BoxFace.MIN_Z;
        };
    }

    private static Extent extent(double x0, double y0, double z0, double x1, double y1, double z1) {
        return new Extent(new Point3(x0, y0, z0), new Point3(x1, y1, z1));
    }

    private static double coordinate(Point3 p, int axis) {
        return switch (axis) { case 0 -> p.x(); case 1 -> p.y(); case 2 -> p.z(); default -> throw new AssertionError(axis); };
    }

    private static void point(Checks checks, String id, Point3 actual, Point3 expected) {
        for (int axis = 0; axis < 3; axis++) checks.near(id + "_" + axis,
            coordinate(actual, axis), coordinate(expected, axis), EPSILON);
    }
}
