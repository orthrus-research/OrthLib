package dev.orthlib.verification.r3;

import dev.orthlib.api.geometry.Bounds3;
import dev.orthlib.api.geometry.BoxFace;
import dev.orthlib.api.geometry.Point3;
import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.api.mesh.MeshMaterial;
import dev.orthlib.api.mesh.MeshQuad;
import dev.orthlib.api.mesh.MeshVertex;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/**
 * Independently authored consumer fixtures, not a pipe-network API or a copy of
 * an owner renderer. Native policy references and numeric bounds are frozen in
 * pipe-inputs.json. No Minecraft, loader, GL or donor class is loaded here.
 */
public final class PipeCases {
    private static final int ALL = 63;
    private static final double EPSILON = 1e-12;
    private static final List<MeshMaterial> MATERIALS = List.of(
        new MeshMaterial("orthlib:verification/pipe_open", 0xffe09040, -1, true),
        new MeshMaterial("orthlib:verification/pipe_side", 0xff4070b0, -1, true));
    private static final Bounds3 FRAME = Bounds3.of(.001, .001, .001, .999, .999, .999);

    /* Exact owner float inputs and precomputed float-operation results. The
       geometry constructor below computes its own bounds; these are its oracle. */
    private static final Width[] WIDTHS = {
        new Width(0x3e000000, 0x3ee00000, 0x3f100000),
        new Width(0x3e800000, 0x3ec00000, 0x3f200000),
        new Width(0x3ec00000, 0x3ea00000, 0x3f300000),
        new Width(0x3f000000, 0x3e800000, 0x3f400000),
        new Width(0x3f400000, 0x3e000000, 0x3f600000),
        new Width(0x3f600000, 0x3d800000, 0x3f700000),
        new Width(0x3f733333, 0x3cccccd0, 0x3f79999a),
        new Width(0x3f800000, 0x00000000, 0x3f800000)
    };

    /* Frozen owner table, independently checked against the vector-basis
       selector. Entries are TOP, BOTTOM, LEFT, RIGHT in native direction order. */
    private static final int[][] BORDER_ORACLE = {
        {2, 3, 4, 5}, {2, 3, 4, 5}, {1, 0, 5, 4},
        {1, 0, 4, 5}, {1, 0, 2, 3}, {1, 0, 3, 2}
    };

    private PipeCases() { }

    public enum Direction {
        DOWN(BoxFace.MIN_Y), UP(BoxFace.MAX_Y), NORTH(BoxFace.MIN_Z),
        SOUTH(BoxFace.MAX_Z), WEST(BoxFace.MIN_X), EAST(BoxFace.MAX_X);

        private final BoxFace face;
        Direction(BoxFace face) { this.face = face; }
        public BoxFace face() { return face; }
        public int bit() { return 1 << ordinal(); }
        public int axis() { return face.axis(); }
        public int sign() { return face.sign(); }
        public Direction opposite() { return values()[ordinal() ^ 1]; }
        public Point3 normal() {
            return new Point3(axis() == 0 ? sign() : 0,
                axis() == 1 ? sign() : 0, axis() == 2 ? sign() : 0);
        }
    }

    public enum Role { OPEN, SIDE }

    /** Masks are separate six-bit inputs, not the owner's combined eighteen-bit word. */
    public record PipeInput(String id, float thickness, int connected, int smaller, int covered) {
        public PipeInput {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("A fixture id is required");
            width(thickness);
            mask(connected); mask(smaller); mask(covered);
        }
    }

    /** Connection is empty for a central body face; otherwise identifies its arm. */
    public record SurfaceTag(Direction face, Optional<Direction> connection, Role role) { }

    public record PipeFixture(MeshDefinition definition, List<SurfaceTag> surfaces, int omittedZeroAreaFaces) {
        public PipeFixture { surfaces = List.copyOf(surfaces); }
    }

    public record ExpectedCounts(int quads, int openFaces, int sideFaces, int omittedZeroAreaFaces) { }

    /** Minimum/maximum are a planar rectangle, intentionally not a positive-volume Bounds3. */
    public record ExpectedRectangle(Point3 minimum, Point3 maximum, Point3 normal, double area) { }

    public record BorderCase(String id, Direction face, int desiredBorders,
                             int connected, int blocked) { }

    public static List<Float> thicknesses() {
        var result = new ArrayList<Float>(WIDTHS.length);
        for (Width width : WIDTHS) result.add(width.thickness());
        return List.copyOf(result);
    }

    /** 512 full connection-mask cases plus 768 directed terminal-flag cases. */
    public static List<PipeInput> inputs() {
        var result = new ArrayList<PipeInput>(1280);
        for (int w = 0; w < WIDTHS.length; w++) {
            float thickness = WIDTHS[w].thickness();
            for (int connected = 0; connected <= ALL; connected++) {
                result.add(new PipeInput("base_t" + w + "_m" + connected, thickness, connected, 0, 0));
            }
            for (Direction direction : Direction.values()) {
                int bit = direction.bit();
                int[] connectionClasses = {0, bit, ALL ^ bit, ALL};
                for (int kind = 0; kind < connectionClasses.length; kind++) {
                    for (int flags = 0; flags < 4; flags++) {
                        result.add(new PipeInput("terminal_t" + w + "_d" + direction.ordinal()
                            + "_c" + kind + "_f" + flags, thickness, connectionClasses[kind],
                            (flags & 1) == 0 ? 0 : bit, (flags & 2) == 0 ? 0 : bit));
                    }
                }
            }
        }
        return List.copyOf(result);
    }

    /**
     * Composes central exposed faces and each connected arm as independent
     * surfaces. Full-width zero-area lateral faces are omitted explicitly;
     * valid terminal faces are described independently of a degenerate box.
     * The deterministic order is fixture-owned, not donor vertex-order parity.
     */
    public static PipeFixture fixture(PipeInput input) {
        float t = input.thickness();
        float lo = (1.0f - t) / 2.0f;
        float hi = lo + t;
        Bounds3 body = Bounds3.of(lo, lo, lo, hi, hi, hi);
        var quads = new ArrayList<MeshQuad>();
        var tags = new ArrayList<SurfaceTag>();
        for (Direction direction : Direction.values()) {
            if ((input.connected() & direction.bit()) == 0) {
                Role role = input.connected() == 0 || input.connected() == direction.opposite().bit()
                    ? Role.OPEN : Role.SIDE;
                append(quads, tags, body, direction, Optional.empty(), role);
            }
        }
        int omitted = 0;
        for (Direction connection : Direction.values()) {
            if ((input.connected() & connection.bit()) == 0) continue;
            if (t < 1) {
                double[] minimum = {lo, lo, lo}, maximum = {hi, hi, hi};
                if (connection.sign() < 0) {
                    minimum[connection.axis()] = 0; maximum[connection.axis()] = lo;
                } else {
                    minimum[connection.axis()] = hi; maximum[connection.axis()] = 1;
                }
                Bounds3 arm = bounds(minimum, maximum);
                for (Direction side : Direction.values()) {
                    if (side.axis() != connection.axis()) {
                        append(quads, tags, arm, side, Optional.of(connection), Role.SIDE);
                    }
                }
            } else {
                omitted += 4;
            }
            boolean closed = (input.smaller() & connection.bit()) != 0;
            boolean shifted = !closed && (input.covered() & connection.bit()) != 0;
            double plane = connection.sign() < 0 ? (shifted ? .001 : 0) : (shifted ? .999 : 1);
            double[] minimum = {lo, lo, lo}, maximum = {hi, hi, hi};
            if (connection.sign() < 0) minimum[connection.axis()] = plane;
            else maximum[connection.axis()] = plane;
            append(quads, tags, bounds(minimum, maximum), connection,
                Optional.of(connection), closed ? Role.SIDE : Role.OPEN);
        }
        return new PipeFixture(MeshDefinition.of(quads, MATERIALS), tags, omitted);
    }

    public static ExpectedCounts expectedCounts(PipeInput input) {
        int connected = Integer.bitCount(input.connected());
        int count = input.thickness() == 1 ? 6 : 6 + 4 * connected;
        int open = connected == 0 ? 6 : connected - Integer.bitCount(input.connected() & input.smaller())
            + (connected == 1 ? 1 : 0);
        return new ExpectedCounts(count, open, count - open, input.thickness() == 1 ? 4 * connected : 0);
    }

    /** Frozen endpoint oracle, independent of constructor float arithmetic and vertex ordering. */
    public static ExpectedRectangle expectedRectangle(PipeInput input, SurfaceTag tag) {
        Width width = width(input.thickness());
        double lo = width.minimum(), hi = width.maximum();
        double[] minimum = {lo, lo, lo}, maximum = {hi, hi, hi};
        if (tag.connection().isPresent()) {
            Direction connection = tag.connection().get();
            if (tag.face() == connection) {
                boolean closed = (input.connected() & input.smaller() & connection.bit()) != 0;
                boolean covered = !closed && (input.connected() & input.covered() & connection.bit()) != 0;
                double outer = connection.sign() < 0 ? (covered ? .001 : 0) : (covered ? .999 : 1);
                minimum[connection.axis()] = outer; maximum[connection.axis()] = outer;
            } else {
                minimum[connection.axis()] = connection.sign() < 0 ? 0 : hi;
                maximum[connection.axis()] = connection.sign() < 0 ? lo : 1;
            }
        }
        int axis = tag.face().axis();
        double plane = tag.face().sign() < 0 ? minimum[axis] : maximum[axis];
        minimum[axis] = plane; maximum[axis] = plane;
        double area = 1;
        for (int component = 0; component < 3; component++) {
            if (component != axis) area *= maximum[component] - minimum[component];
        }
        return new ExpectedRectangle(point(minimum), point(maximum), tag.face().normal(), area);
    }

    /** A vector-basis policy implementation, checked against the independently frozen table. */
    public static int restrictorBorders(Direction face, int connected, int blocked) {
        mask(connected); mask(blocked);
        Point3 top = face.axis() == 1 ? Direction.NORTH.normal() : Direction.UP.normal();
        Point3 right = face.axis() == 1 ? Direction.EAST.normal() : cross(Direction.UP.normal(), face.normal());
        int result = 0;
        for (Direction direction : Direction.values()) {
            if ((connected & blocked & direction.bit()) == 0) continue;
            double vertical = dot(direction.normal(), top), horizontal = dot(direction.normal(), right);
            if (vertical == 1) result |= 1;
            if (vertical == -1) result |= 2;
            if (horizontal == -1) result |= 4;
            if (horizontal == 1) result |= 8;
        }
        return result;
    }

    /** Ninety-six exact face-relative border inputs, with normal-axis noise included. */
    public static List<BorderCase> borderCases() {
        var result = new ArrayList<BorderCase>(96);
        for (Direction face : Direction.values()) {
            for (int selected = 0; selected < 16; selected++) {
                int world = 0;
                for (int border = 0; border < 4; border++) {
                    if ((selected & (1 << border)) != 0) world |= 1 << BORDER_ORACLE[face.ordinal()][border];
                }
                result.add(new BorderCase("face" + face.ordinal() + "_b" + selected, face, selected,
                    world | face.bit() | face.opposite().bit(), ALL));
            }
        }
        return List.copyOf(result);
    }

    public static List<Integer> frameInputs() {
        var result = new ArrayList<Integer>(64);
        for (int covered = 0; covered <= ALL; covered++) result.add(covered);
        return List.copyOf(result);
    }

    /** Independent mask fixture; the owner only sets visual cover bits on connected sides. */
    public static List<MeshQuad> frameFaces(int covered) {
        mask(covered);
        var result = new ArrayList<MeshQuad>(6);
        for (Direction direction : Direction.values()) {
            if ((covered & direction.bit()) == 0) {
                result.add(MeshQuad.cuboidFace(FRAME, direction.face(), Role.SIDE.ordinal(), false));
            }
        }
        return List.copyOf(result);
    }

    public static Optional<MeshDefinition> frameDefinition(int covered) {
        List<MeshQuad> faces = frameFaces(covered);
        return faces.isEmpty() ? Optional.empty() : Optional.of(MeshDefinition.of(faces, MATERIALS));
    }

    public static void run(Checks checks) {
        checks.check("pipe_thickness_count", thicknesses().size() == 8);
        for (int index = 0; index < WIDTHS.length; index++) {
            Width width = WIDTHS[index];
            float t = width.thickness(), minimum = (1.0f - t) / 2.0f, maximum = minimum + t;
            checks.check("pipe_float_bounds_" + index, Float.floatToRawIntBits(minimum) == width.minimumBits()
                && Float.floatToRawIntBits(maximum) == width.maximumBits());
        }
        List<PipeInput> inputs = inputs();
        checks.check("pipe_input_count", inputs.size() == 1280);
        checks.check("pipe_input_unique_ids", inputs.stream().map(PipeInput::id).distinct().count() == inputs.size());
        PipeFixture first = fixture(inputs.getFirst());
        checks.check("pipe_immutable_inputs", immutable(() -> inputs.add(inputs.getFirst())));
        checks.check("pipe_immutable_surfaces", immutable(() -> first.surfaces().add(first.surfaces().getFirst())));
        checks.check("pipe_immutable_mesh", immutable(() -> first.definition().quads().add(first.definition().quads().getFirst())));
        for (PipeInput input : inputs) verifyPipe(checks, input);
        List<BorderCase> borders = borderCases();
        checks.check("pipe_border_case_count", borders.size() == 96);
        for (BorderCase test : borders) {
            checks.check("pipe_border_" + test.id(), restrictorBorders(test.face(), test.connected(), test.blocked())
                == test.desiredBorders());
            checks.check("pipe_border_disconnected_" + test.id(), restrictorBorders(test.face(), 0, test.connected()) == 0);
            checks.check("pipe_border_unblocked_" + test.id(), restrictorBorders(test.face(), ALL, test.connected())
                == test.desiredBorders());
        }
        List<Integer> frames = frameInputs();
        checks.check("pipe_frame_case_count", frames.size() == 64);
        for (int covered : frames) {
            String id = "pipe_frame_" + covered;
            List<MeshQuad> faces = frameFaces(covered);
            checks.check(id + "_count", faces.size() == 6 - Integer.bitCount(covered));
            int seen = 0;
            for (MeshQuad quad : faces) {
                Direction direction = direction(quad.lightFace());
                checks.check(id + "_face_" + direction.ordinal(), (covered & direction.bit()) == 0
                    && (seen & direction.bit()) == 0 && quad.material() == Role.SIDE.ordinal());
                seen |= direction.bit();
                double[] min = {.001, .001, .001}, max = {.999, .999, .999};
                min[direction.axis()] = max[direction.axis()] = direction.sign() < 0 ? .001 : .999;
                verifyRectangle(checks, id + "_rectangle_" + direction.ordinal(), quad,
                    new ExpectedRectangle(point(min), point(max), direction.normal(), .998 * .998));
            }
            checks.check(id + "_mask", seen == (ALL ^ covered));
            Optional<MeshDefinition> definition = frameDefinition(covered);
            checks.check(id + "_optional", definition.isPresent() == (covered != ALL));
            checks.check(id + "_vertices", definition.map(value -> value.vertexCount() == faces.size() * 4).orElse(true));
        }
    }

    private static void verifyPipe(Checks checks, PipeInput input) {
        String id = "pipe_" + input.id();
        PipeFixture fixture = fixture(input);
        ExpectedCounts expected = expectedCounts(input);
        List<MeshQuad> quads = fixture.definition().quads();
        checks.check(id + "_counts", quads.size() == expected.quads()
            && fixture.surfaces().size() == expected.quads()
            && fixture.definition().vertexCount() == expected.quads() * 4
            && fixture.definition().materialCount() == 2
            && fixture.omittedZeroAreaFaces() == expected.omittedZeroAreaFaces());
        int open = 0;
        var surfaces = new HashSet<SurfaceTag>();
        for (int index = 0; index < quads.size(); index++) {
            MeshQuad quad = quads.get(index);
            SurfaceTag tag = fixture.surfaces().get(index);
            if (tag.role() == Role.OPEN) open++;
            Role expectedRole;
            if (tag.connection().isPresent()) {
                Direction connection = tag.connection().get();
                expectedRole = tag.face() != connection || (input.smaller() & connection.bit()) != 0
                    ? Role.SIDE : Role.OPEN;
            } else {
                expectedRole = Integer.bitCount(input.connected()) == 0
                    || (Integer.bitCount(input.connected()) == 1 && (input.connected() & tag.face().opposite().bit()) != 0)
                    ? Role.OPEN : Role.SIDE;
            }
            checks.check(id + "_role_" + index, tag.role() == expectedRole
                && quad.material() == expectedRole.ordinal() && surfaces.add(tag) && quad.cullFace().isEmpty());
            verifyRectangle(checks, id + "_rectangle_" + index, quad, expectedRectangle(input, tag));
        }
        checks.check(id + "_materials", open == expected.openFaces() && quads.size() - open == expected.sideFaces());
        boolean membership = true;
        for (Direction face : Direction.values()) {
            boolean bodyPresent = (input.connected() & face.bit()) == 0;
            long bodyCount = surfaces.stream().filter(tag -> tag.face() == face && tag.connection().isEmpty()).count();
            membership &= bodyCount == (bodyPresent ? 1 : 0);
            for (Direction connection : Direction.values()) {
                boolean connected = (input.connected() & connection.bit()) != 0;
                boolean present = connected && (face == connection
                    || (input.thickness() < 1 && face.axis() != connection.axis()));
                long count = surfaces.stream().filter(tag -> tag.face() == face
                    && tag.connection().equals(Optional.of(connection))).count();
                membership &= count == (present ? 1 : 0);
            }
        }
        checks.check(id + "_surface_membership", membership);
    }

    private static void verifyRectangle(Checks checks, String id, MeshQuad quad, ExpectedRectangle expected) {
        Point3 min = expected.minimum(), max = expected.maximum();
        var unique = new HashSet<Point3>();
        double[] observedMin = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] observedMax = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        boolean corners = quad.vertices().size() == 4, uv = true;
        for (MeshVertex vertex : quad.vertices()) {
            Point3 point = vertex.position(); unique.add(point);
            for (int axis = 0; axis < 3; axis++) {
                double value = component(point, axis);
                corners &= value == component(min, axis) || value == component(max, axis);
                observedMin[axis] = Math.min(observedMin[axis], value);
                observedMax[axis] = Math.max(observedMax[axis], value);
            }
            double expectedU = expected.normal().x() == 0 ? point.x() : point.z();
            // The game's U runs left to right as seen from outside: reversed on north (-Z) and east (+X).
            if (expected.normal().z() < 0 || expected.normal().x() > 0) expectedU = 1 - expectedU;
            double expectedV = expected.normal().y() == 0 ? 1 - point.y() : point.z();
            uv &= Math.abs(vertex.u() - expectedU) <= EPSILON && Math.abs(vertex.v() - expectedV) <= EPSILON;
        }
        corners &= unique.size() == 4;
        for (int axis = 0; axis < 3; axis++) {
            corners &= observedMin[axis] == component(min, axis) && observedMax[axis] == component(max, axis);
        }
        checks.check(id + "_corners", corners);
        checks.check(id + "_uv", uv);
        checks.check(id + "_normal", Math.abs(quad.normal().x() - expected.normal().x()) <= EPSILON
            && Math.abs(quad.normal().y() - expected.normal().y()) <= EPSILON
            && Math.abs(quad.normal().z() - expected.normal().z()) <= EPSILON);
        double signedArea = 0;
        for (int i = 0; i < 4; i++) {
            Point3 a = quad.vertices().get(i).position(), b = quad.vertices().get((i + 1) % 4).position();
            signedArea += dot(cross(a, b), expected.normal()) / 2;
        }
        checks.near(id + "_area", signedArea, expected.area(), EPSILON);
        checks.check(id + "_positive", signedArea > 0 && expected.area() > 0);
    }

    private static void append(List<MeshQuad> quads, List<SurfaceTag> tags, Bounds3 bounds,
                               Direction face, Optional<Direction> connection, Role role) {
        quads.add(MeshQuad.cuboidFace(bounds, face.face(), role.ordinal(), false));
        tags.add(new SurfaceTag(face, connection, role));
    }
    private static Width width(float thickness) {
        for (Width width : WIDTHS) if (Float.floatToRawIntBits(thickness) == width.thicknessBits()) return width;
        throw new IllegalArgumentException("Thickness is outside the frozen fixture catalog");
    }
    private static void mask(int mask) {
        if ((mask & ~ALL) != 0) throw new IllegalArgumentException("A six-bit fixture mask is required");
    }
    private static Bounds3 bounds(double[] minimum, double[] maximum) {
        return new Bounds3(point(minimum), point(maximum));
    }
    private static Point3 point(double[] components) { return new Point3(components[0], components[1], components[2]); }
    private static double component(Point3 point, int axis) {
        return switch (axis) { case 0 -> point.x(); case 1 -> point.y(); case 2 -> point.z();
            default -> throw new IllegalArgumentException("Axis"); };
    }
    private static Direction direction(BoxFace face) {
        for (Direction direction : Direction.values()) if (direction.face() == face) return direction;
        throw new IllegalArgumentException("Face");
    }
    private static Point3 cross(Point3 a, Point3 b) {
        return new Point3(a.y() * b.z() - a.z() * b.y(), a.z() * b.x() - a.x() * b.z(), a.x() * b.y() - a.y() * b.x());
    }
    private static double dot(Point3 a, Point3 b) { return a.x() * b.x() + a.y() * b.y() + a.z() * b.z(); }
    private static boolean immutable(Runnable mutation) {
        try { mutation.run(); return false; }
        catch (UnsupportedOperationException expected) { return true; }
    }
    private record Width(int thicknessBits, int minimumBits, int maximumBits) {
        float thickness() { return Float.intBitsToFloat(thicknessBits); }
        double minimum() { return Float.intBitsToFloat(minimumBits); }
        double maximum() { return Float.intBitsToFloat(maximumBits); }
    }
}
