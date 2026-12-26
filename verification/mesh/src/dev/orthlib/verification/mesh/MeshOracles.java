package dev.orthlib.verification.mesh;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static dev.orthlib.verification.mesh.MeshKernel.*;

/** Independent semantic checks for the private CPU experiment; not native rendering proof. */
public final class MeshOracles {
    private static final int SENTINEL = 0x6badcafe;
    private static final BigDecimal CHANNEL_MAX = BigDecimal.valueOf(255);
    private static final List<String> CHECKS = new ArrayList<>();
    private static long assertions;

    private MeshOracles() { }

    public static void main(String[] args) throws Exception {
        check("six_face_winding", MeshOracles::winding);
        check("face_plane_extents_and_uv", MeshOracles::planesAndUvs);
        check("nonunit_down_mirror", MeshOracles::downMirror);
        check("named_vertex_words", MeshOracles::namedWords);
        check("exhaustive_color_rounding", MeshOracles::colorRounding);
        check("all_strategy_all_word_parity", MeshOracles::allWords);
        check("exact_benchmark_inputs_all_word_parity", MeshOracles::benchmarkInputs);
        check("full_integer_origin_difference", MeshOracles::largeOrigins);
        check("admission_leaves_output_untouched", MeshOracles::admission);
        check("invalid_inputs", MeshOracles::invalidInputs);
        check("bounded_hostile_collection_admission", MeshOracles::hostileCollections);
        check("source_and_instance_immutability", MeshOracles::immutability);
        sharedPlans();
        CHECKS.add("four_workers_distinct_sinks");
        System.out.println("{\"status\":\"passed\",\"checks\":[\"" + String.join("\",\"", CHECKS)
                + "\"],\"checkCount\":" + CHECKS.size() + ",\"assertions\":" + assertions
                + ",\"scope\":\"private CPU semantics; native rendering and benchmark acceptance remain separate\"}");
    }

    private static void check(String name, Runnable action) {
        action.run();
        CHECKS.add(name);
    }

    private static void require(boolean condition, String detail) {
        assertions++;
        if (!condition) throw new AssertionError(detail);
    }

    private static void equal(int expected, int actual, String detail) {
        require(expected == actual, detail + ": expected 0x" + Integer.toHexString(expected)
                + ", got 0x" + Integer.toHexString(actual));
    }

    private static void sameWords(int[] expected, int[] actual, String detail) {
        require(expected.length == actual.length, detail + " length");
        for (int i = 0; i < expected.length; i++) equal(expected[i], actual[i], detail + " word " + i);
    }

    private static void rejects(Runnable action, String detail) {
        assertions++;
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException | NullPointerException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid input: " + detail);
    }

    private static void winding() {
        Box box = new Box(-0.25, 0.125, 0.375, 0.75, 0.875, 1.25);
        double[][] outward = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        int side = 0;
        for (Direction direction : Direction.values()) {
            Face face = cuboidFace(box, direction, 0, true);
            for (int[] triangle : new int[][] {{0, 1, 2}, {0, 2, 3}}) {
                Vertex a = face.vertices().get(triangle[0]);
                Vertex b = face.vertices().get(triangle[1]);
                Vertex c = face.vertices().get(triangle[2]);
                double abX = b.x() - a.x(), abY = b.y() - a.y(), abZ = b.z() - a.z();
                double acX = c.x() - a.x(), acY = c.y() - a.y(), acZ = c.z() - a.z();
                double[] normal = {abY * acZ - abZ * acY, abZ * acX - abX * acZ, abX * acY - abY * acX};
                for (int axis = 0; axis < 3; axis++) {
                    require(outward[side][axis] == 0 ? normal[axis] == 0 : normal[axis] * outward[side][axis] > 0,
                            direction + " triangle has an outward axis normal");
                }
            }
            side++;
        }
    }

    private static void downMirror() {
        Box box = new Box(0.125, 0.25, 0.375, 0.875, 0.75, 0.625);
        Face plain = cuboidFace(box, Direction.DOWN, 0, false);
        Face mirrored = cuboidFace(box, Direction.DOWN, 0, true);
        double[] expectedV = {0.625, 0.625, 0.375, 0.375};
        for (int i = 0; i < 4; i++) {
            Vertex before = plain.vertices().get(i), after = mirrored.vertices().get(i);
            require(after.v() == expectedV[i], "DOWN mirror maps the admitted nonunit Z bounds");
            require(after.x() == before.x() && after.y() == before.y() && after.z() == before.z()
                    && after.u() == before.u(), "DOWN mirror changes only V");
        }
        for (Direction side : Direction.values()) {
            if (side != Direction.DOWN) require(cuboidFace(box, side, 0, false).equals(cuboidFace(box, side, 0, true)),
                    "DOWN mirror does not change " + side);
        }
    }

    private static void planesAndUvs() {
        double[] low = {-0.375, 0.125, 0.25};
        double[] high = {0.875, 0.75, 0.625};
        Box box = new Box(low[0], low[1], low[2], high[0], high[1], high[2]);
        int[] normalAxes = {1, 1, 2, 2, 0, 0};
        for (Direction direction : Direction.values()) for (boolean mirror : new boolean[] {false, true}) {
            int axis = normalAxes[direction.ordinal()];
            double plane = (direction.ordinal() & 1) == 0 ? low[axis] : high[axis];
            int firstTangent = (axis + 1) % 3, secondTangent = (axis + 2) % 3;
            Face face = cuboidFace(box, direction, 3, mirror);
            require(face.direction() == direction && face.material() == 3, "Face preserves its declared direction and material");
            int cornersSeen = 0;
            for (Vertex vertex : face.vertices()) {
                double[] position = {vertex.x(), vertex.y(), vertex.z()};
                require(position[axis] == plane, direction + " lies on its named bounding plane");
                require(position[firstTangent] == low[firstTangent] || position[firstTangent] == high[firstTangent],
                        direction + " first tangent reaches an admitted bound");
                require(position[secondTangent] == low[secondTangent] || position[secondTangent] == high[secondTangent],
                        direction + " second tangent reaches an admitted bound");
                int corner = (position[firstTangent] == high[firstTangent] ? 1 : 0)
                        | (position[secondTangent] == high[secondTangent] ? 2 : 0);
                require((cornersSeen & (1 << corner)) == 0, direction + " has no duplicate corner");
                cornersSeen |= 1 << corner;
                // Semantic planar projection, independent of the kernel's explicit vertex order. U runs
                // left to right as seen from outside, as the game's default face UVs do: reversed on NORTH and EAST.
                double expectedU = axis == 0 ? position[2] : position[0];
                if (direction == Direction.NORTH || direction == Direction.EAST) expectedU = 1 - expectedU;
                double expectedV = axis == 1 ? position[2] : 1 - position[1];
                if (direction == Direction.DOWN && mirror) expectedV = low[2] + high[2] - position[2];
                require(vertex.u() == expectedU && vertex.v() == expectedV,
                        direction + " uses the registered planar UV projection");
            }
            equal(15, cornersSeen, direction + " covers all four face corners");
        }
    }

    private static void namedWords() {
        Face face = new Face(Direction.SOUTH, List.of(new Vertex(1, 2, 3, 0.25, 0.75),
                new Vertex(2, 2, 3, 0.5, 0.75), new Vertex(2, 3, 3, 0.5, 1),
                new Vertex(1, 3, 3, 0.25, 1)), 0);
        Source source = new Source(List.of(face), List.of(new Material(0.125, 0.25, 0.625, 0.75, 0x80963317)));
        float[] ao = {0.5f, 0.5f, 0.5f, 0.5f};
        int[] lights = {0x00f00050, 0x001000a0, 0x002000b0, 0x003000c0};
        Instance instance = new Instance(7, 27, 17, 10, 20, 30, 0xc8a04de1, ao, lights);
        int[] firstVertex = {bits(-2), bits(9), bits(-10), 0x640a082f, bits(0.25), bits(0.625), 0x00f00050};
        Object generation = new Object();
        for (Strategy strategy : Strategy.values()) {
            int[] output = new int[source.outputWords() + 3];
            Arrays.fill(output, SENTINEL);
            require(emit(prepare(source, strategy, generation), instance, generation, output) == output,
                    "Emission returns its borrowed sink");
            for (int word = 0; word < firstVertex.length; word++) equal(firstVertex[word], output[word], strategy + " named vertex");
            for (int vertex = 0; vertex < 4; vertex++) equal(lights[vertex], output[vertex * 7 + 6], "Distinct lightmap halves survive");
            for (int i = source.outputWords(); i < output.length; i++) equal(SENTINEL, output[i], "Sink tail remains borrowed");
        }
    }

    private static int roundedProduct(int left, int right) {
        return BigDecimal.valueOf(left).multiply(BigDecimal.valueOf(right)).divide(CHANNEL_MAX, 0, RoundingMode.HALF_UP).intValueExact();
    }

    private static int roundedAo(int channel, float ao) {
        // The contract first rounds the 8-bit product, then applies binary32 AO, then rounds to a channel.
        float binary32Product = new BigDecimal((double) ao).multiply(BigDecimal.valueOf(channel)).floatValue();
        return new BigDecimal((double) binary32Product).setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    private static int colorOracle(int material, int tint, float ao) {
        byte[] rgba = new byte[4];
        for (int channel = 0; channel < 4; channel++) {
            int shift = channel == 3 ? 24 : 16 - channel * 8;
            int value = roundedProduct((material >>> shift) & 255, (tint >>> shift) & 255);
            rgba[channel] = (byte) (channel == 3 ? value : roundedAo(value, ao));
        }
        return java.nio.ByteBuffer.wrap(rgba).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static void colorRounding() {
        float[] aos = {0, 0.25f, 0.5f, 0.75f, 1, Math.nextDown(1.0f)};
        for (int left = 0; left <= 255; left++) {
            for (int right = 0; right <= 255; right++) {
                int material = left * 0x01010101;
                int tint = right * 0x01010101;
                int product = roundedProduct(left, right);
                for (float ao : aos) {
                    int rgb = roundedAo(product, ao);
                    int expected = product << 24 | rgb * 0x00010101;
                    equal(expected, MeshKernel.color(material, tint, ao), "Independent exhaustive channel rounding");
                }
            }
        }
        equal(0x640a082f, MeshKernel.color(0x80963317, 0xc8a04de1, 0.5f), "Distinct ARGB to little-endian RGBA channels");
    }

    private record Fixture(Source source, Instance instance, int[] expected) { }

    private static Fixture fixture(int faceCount, int materialCount, boolean adverse) {
        List<Material> materials = new ArrayList<>();
        for (int i = 0; i < materialCount; i++) {
            int col = i % 8, row = i / 8;
            materials.add(new Material(col / 8.0, row / 8.0, (col + 1) / 8.0, (row + 1) / 8.0,
                    0x80000000 | ((i * 97 + 11) & 255) << 16 | ((i * 29 + 53) & 255) << 8 | ((i * 17 + 101) & 255)));
        }
        List<Face> faces = new ArrayList<>();
        for (int i = 0; i < faceCount; i++) {
            double offset = adverse ? -2 + (i % 17) / 16.0 : (i % 8) / 16.0;
            Box box = new Box(offset, 0.125, 0.25, offset + 0.5, 0.875, 0.75);
            faces.add(cuboidFace(box, Direction.values()[i % 6], i % materialCount, true));
        }
        Source source = new Source(faces, materials);
        float[] aos = new float[source.vertices()];
        int[] lights = new int[aos.length];
        float[] admittedAo = {0, 0.25f, 0.5f, 0.75f, 1};
        for (int i = 0; i < aos.length; i++) {
            aos[i] = adverse ? admittedAo[i % admittedAo.length] : 1;
            lights[i] = ((i % 16) * 16) << 16 | ((i * 7 % 16) * 16);
        }
        int originX = adverse ? Integer.MIN_VALUE + 100 : -32;
        int originY = adverse ? Integer.MAX_VALUE - 100 : 16;
        int originZ = adverse ? -30_000_000 : 48;
        int dx = adverse ? -31 : 3, dy = adverse ? 63 : 7, dz = adverse ? -47 : 11;
        int tint = adverse ? 0x9be35d17 : 0xffeac9a7;
        Instance instance = new Instance(originX + dx, originY + dy, originZ + dz,
                originX, originY, originZ, tint, aos, lights);
        int[] expected = new int[source.outputWords()];
        int cursor = 0, vertexIndex = 0;
        for (Face face : source.faces()) {
            Material material = materials.get(face.material());
            for (Vertex vertex : face.vertices()) {
                expected[cursor++] = bits(vertex.x() + dx);
                expected[cursor++] = bits(vertex.y() + dy);
                expected[cursor++] = bits(vertex.z() + dz);
                expected[cursor++] = colorOracle(material.argb(), tint, aos[vertexIndex]);
                expected[cursor++] = mappedOracle(material.minU(), material.maxU(), vertex.u());
                expected[cursor++] = mappedOracle(material.minV(), material.maxV(), vertex.v());
                expected[cursor++] = lights[vertexIndex++];
            }
        }
        return new Fixture(source, instance, expected);
    }

    private static int mappedOracle(double low, double high, double fraction) {
        BigDecimal result = new BigDecimal(low).multiply(BigDecimal.ONE.subtract(new BigDecimal(fraction)))
                .add(new BigDecimal(high).multiply(new BigDecimal(fraction)));
        return Float.floatToRawIntBits(result.floatValue());
    }

    private static void allWords() {
        for (int faces : new int[] {1, 6, 64, 4096}) for (int materials : new int[] {1, 32}) {
            for (boolean adverse : new boolean[] {false, true}) {
                Fixture fixture = fixture(faces, materials, adverse);
                Object generation = new Object();
                for (Strategy strategy : Strategy.values()) {
                    Prepared plan = prepare(fixture.source(), strategy, generation);
                    require(plan.primitivePayloadBytes() <= MAX_PLAN_BYTES, "Plan obeys registered primitive retention budget");
                    int[] result = emit(plan, fixture.instance(), generation, new int[fixture.expected().length]);
                    sameWords(fixture.expected(), result, strategy + " faces=" + faces + " materials=" + materials + " adverse=" + adverse);
                }
            }
        }
    }

    private static void largeOrigins() {
        Fixture fixture = fixture(6, 1, false);
        float[] ao = new float[fixture.source().vertices()];
        Arrays.fill(ao, 1);
        int[] light = new int[ao.length];
        Instance small = new Instance(-17, 31, -63, 0, 0, 0, -1, ao, light);
        Instance large = new Instance(Integer.MIN_VALUE + 15, Integer.MAX_VALUE - 1, -30_000_063,
                Integer.MIN_VALUE + 32, Integer.MAX_VALUE - 32, -30_000_000, -1, ao, light);
        Object generation = new Object();
        for (Strategy strategy : Strategy.values()) {
            Prepared plan = prepare(fixture.source(), strategy, generation);
            sameWords(emit(plan, small, generation, new int[fixture.source().outputWords()]),
                    emit(plan, large, generation, new int[fixture.source().outputWords()]), "Integer origins preserve local identity");
        }
        rejects(() -> new Instance(Integer.MAX_VALUE, 0, 0, Integer.MIN_VALUE, 0, 0, -1, ao, light), "Wide subtraction cannot wrap");
    }

    private static void benchmarkInputs() {
        // Independent named/arithmetic oracles above define the semantics. This separate check
        // prevents the measured, non-binary inset/UV inputs from escaping strategy parity checks.
        for (int faces : new int[] {1, 6, 64, 4096}) for (int materials : new int[] {1, 32}) {
            for (boolean alternateSource : new boolean[] {false, true}) {
                Source source = MeshData.source(faces, materials, alternateSource);
                Object generation = new Object();
                Prepared reference = prepare(source, Strategy.DIRECT, generation);
                for (boolean alternateInstance : new boolean[] {false, true}) {
                    Instance instance = MeshData.instance(source.vertices(), alternateInstance);
                    int[] expected = emit(reference, instance, generation, new int[source.outputWords()]);
                    for (Strategy strategy : Strategy.values()) {
                        Prepared plan = prepare(source, strategy, generation);
                        int[] output = new int[source.outputWords()];
                        Arrays.fill(output, SENTINEL);
                        sameWords(expected, emit(plan, instance, generation, output),
                                "Measured inputs " + strategy + " faces=" + faces + " materials=" + materials
                                        + " source=" + alternateSource + " instance=" + alternateInstance);
                    }
                }
            }
        }
    }

    private static void admission() {
        Fixture fixture = fixture(6, 1, false);
        Object generation = new String("same-value");
        for (Strategy strategy : Strategy.values()) {
            Prepared plan = prepare(fixture.source(), strategy, generation);
            int[] output = new int[fixture.source().outputWords()];
            Arrays.fill(output, SENTINEL);
            int[] preserved = output.clone();
            rejects(() -> emit(plan, fixture.instance(), new String("same-value"), output), "Equal value is not generation identity");
            sameWords(preserved, output, "Stale rejection writes nothing");
            int[] shortOutput = new int[output.length - 1];
            Arrays.fill(shortOutput, SENTINEL);
            int[] shortPreserved = shortOutput.clone();
            rejects(() -> emit(plan, fixture.instance(), generation, shortOutput), "Insufficient sink capacity");
            sameWords(shortPreserved, shortOutput, "Capacity rejection writes nothing");
            Instance wrongCount = new Instance(0, 0, 0, 0, 0, 0, -1, new float[4], new int[4]);
            rejects(() -> emit(plan, wrongCount, generation, output), "Instance count mismatch");
            sameWords(preserved, output, "Instance rejection writes nothing");
        }
    }

    private static void invalidInputs() {
        Vertex vertex = new Vertex(0, 0, 0, 0, 0);
        Face face = new Face(Direction.UP, Collections.nCopies(4, vertex), 0);
        Material material = new Material(0, 0, 1, 1, -1);
        for (double invalid : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            rejects(() -> new Vertex(invalid, 0, 0, 0, 0), "Nonfinite coordinate");
            rejects(() -> new Vertex(0, 0, 0, invalid, 0), "Nonfinite UV");
            rejects(() -> new Box(0, 0, 0, invalid, 1, 1), "Nonfinite box");
            rejects(() -> new Material(0, 0, invalid, 1, -1), "Nonfinite sprite interval");
        }
        rejects(() -> new Vertex(4097, 0, 0, 0, 0), "Local geometry bound");
        rejects(() -> new Vertex(0, 0, 0, 4097, 0), "Local U bound");
        rejects(() -> new Vertex(0, 0, 0, 0, -4097), "Local V bound");
        rejects(() -> new Vertex(0, 0, 0, Double.MAX_VALUE, 0), "Finite U cannot overflow packed float");
        rejects(() -> new Vertex(0, 0, 0, 4097, 0), "Local UV bound");
        rejects(() -> new Vertex(0, 0, 0, Double.MAX_VALUE, 0), "Finite UV must not overflow native float conversion");
        rejects(() -> new Box(0, 0, 0, 0, 1, 1), "Zero-volume box");
        rejects(() -> new Box(1, 0, 0, 0, 1, 1), "Reversed box");
        rejects(() -> new Face(Direction.UP, List.of(vertex), 0), "Incomplete quad");
        rejects(() -> new Face(Direction.UP, Collections.nCopies(4, vertex), -1), "Negative material");
        rejects(() -> new Material(-0.01, 0, 1, 1, -1), "Sprite outside atlas");
        rejects(() -> new Material(0.5, 0, 0.5, 1, -1), "Empty sprite interval");
        rejects(() -> new Source(List.of(), List.of(material)), "Empty mesh");
        rejects(() -> new Source(List.of(face), List.of()), "Empty materials");
        rejects(() -> new Source(Collections.nCopies(MAX_FACES + 1, face), List.of(material)), "Excess faces");
        rejects(() -> new Source(List.of(face), Collections.nCopies(MAX_FACES + 1, material)), "Excess materials");
        rejects(() -> new Source(List.of(new Face(Direction.UP, face.vertices(), 1)), List.of(material)), "Unknown material");
        for (float invalid : new float[] {Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, -0.001f, 1.001f}) {
            rejects(() -> new Instance(0, 0, 0, 0, 0, 0, -1, new float[] {invalid}, new int[1]), "AO admission");
        }
        rejects(() -> new Instance(0, 0, 0, 0, 0, 0, -1, new float[0], new int[0]), "Empty dynamics");
        rejects(() -> new Instance(0, 0, 0, 0, 0, 0, -1, new float[1], new int[2]), "Unequal dynamics");
        rejects(() -> new Instance(0, 0, 0, 0, 0, 0, -1, new float[MAX_FACES * 4 + 1], new int[MAX_FACES * 4 + 1]), "Excess dynamics");
        Source source = new Source(List.of(face), List.of(material));
        rejects(() -> prepare(source, Strategy.DIRECT, null), "Missing generation");
        rejects(() -> prepare(source, null, new Object()), "Missing strategy");
    }

    private static void immutability() {
        List<Vertex> vertices = new ArrayList<>(List.of(new Vertex(0, 0, 0, 0, 0), new Vertex(1, 0, 0, 1, 0),
                new Vertex(1, 1, 0, 1, 1), new Vertex(0, 1, 0, 0, 1)));
        Face face = new Face(Direction.NORTH, vertices, 0);
        List<Face> faces = new ArrayList<>(List.of(face));
        List<Material> materials = new ArrayList<>(List.of(new Material(0, 0, 1, 1, -1)));
        Source source = new Source(faces, materials);
        vertices.clear(); faces.clear(); materials.clear();
        require(source.faces().size() == 1 && source.faces().getFirst().vertices().size() == 4
                && source.materials().size() == 1, "Description snapshots caller collections");
        float[] ao = {1, 1, 1, 1};
        int[] light = {1, 2, 3, 4};
        Instance instance = new Instance(0, 0, 0, 0, 0, 0, -1, ao, light);
        Arrays.fill(ao, Float.NaN); Arrays.fill(light, SENTINEL);
        Object generation = new Object();
        for (Strategy strategy : Strategy.values()) {
            int[] output = emit(prepare(source, strategy, generation), instance, generation, new int[source.outputWords()]);
            for (int vertexIndex = 0; vertexIndex < 4; vertexIndex++) {
                equal(-1, output[vertexIndex * 7 + 3], "Dynamic AO copy survives caller mutation");
                equal(vertexIndex + 1, output[vertexIndex * 7 + 6], "Dynamic light copy survives caller mutation");
            }
        }
    }

    /** Caller-controlled lists must not control allocation size or force an unbounded traversal. */
    private static final class CountingList<E> extends AbstractList<E> {
        private final E element;
        private final int declaredCount;
        private final int availableCount;
        private final int maximumReads;
        private final boolean growsAfterRead;
        private final boolean endlessIterator;
        private int reads;

        CountingList(E element, int declaredCount, int availableCount, int maximumReads,
                     boolean growsAfterRead, boolean endlessIterator) {
            this.element = element;
            this.declaredCount = declaredCount;
            this.availableCount = availableCount;
            this.maximumReads = maximumReads;
            this.growsAfterRead = growsAfterRead;
            this.endlessIterator = endlessIterator;
        }

        @Override public int size() { return declaredCount + (growsAfterRead && reads > 0 ? 1 : 0); }

        private E readElement(int index) {
            if (index < 0 || index >= availableCount) throw new IndexOutOfBoundsException(index);
            if (++reads > maximumReads) throw new AssertionError("Admission exceeded its declared element-read bound");
            return element;
        }

        @Override public E get(int index) { return readElement(index); }

        @Override public Iterator<E> iterator() {
            return new Iterator<>() {
                private int index;
                @Override public boolean hasNext() { return endlessIterator || index < availableCount; }
                @Override public E next() {
                    if (!hasNext()) throw new NoSuchElementException();
                    return readElement(index++);
                }
            };
        }

        @Override public Object[] toArray() { throw new AssertionError("Admission delegated allocation to caller toArray"); }
        @Override public <T> T[] toArray(T[] destination) { throw new AssertionError("Admission delegated traversal to caller toArray"); }
    }

    private static void hostileCollections() {
        Vertex vertex = new Vertex(0, 0, 0, 0, 0);
        Face face = new Face(Direction.UP, Collections.nCopies(4, vertex), 0);
        Material material = new Material(0, 0, 1, 1, -1);

        CountingList<Vertex> stableVertices = new CountingList<>(vertex, 4, 4, 4, false, false);
        require(new Face(Direction.UP, stableVertices, 0).vertices().size() == 4,
                "Stable vertex admission does not call caller toArray");
        equal(4, stableVertices.reads, "Stable vertex admission visits exactly four elements");
        CountingList<Face> stableFaces = new CountingList<>(face, 1, 1, 1, false, false);
        CountingList<Material> stableMaterials = new CountingList<>(material, 1, 1, 1, false, false);
        require(new Source(stableFaces, stableMaterials).faces().size() == 1,
                "Stable source admission copies only admitted elements");
        equal(1, stableFaces.reads, "One admitted face read");
        equal(1, stableMaterials.reads, "One admitted material read");

        CountingList<Vertex> wrongQuadCount = new CountingList<>(vertex, 5, 5, 0, false, false);
        rejects(() -> new Face(Direction.UP, wrongQuadCount, 0), "Wrong quad count before traversal");
        equal(0, wrongQuadCount.reads, "Wrong quad count causes zero element reads");
        for (int invalidCount : new int[] {-1, 0, MAX_FACES + 1, Integer.MAX_VALUE}) {
            CountingList<Face> wrongFaces = new CountingList<>(face, invalidCount, Integer.MAX_VALUE, 0, false, true);
            rejects(() -> new Source(wrongFaces, List.of(material)), "Face count rejected before traversal");
            equal(0, wrongFaces.reads, "Rejected face count reads nothing");
            CountingList<Material> wrongMaterials = new CountingList<>(material, invalidCount, Integer.MAX_VALUE, 0, false, true);
            rejects(() -> new Source(List.of(face), wrongMaterials), "Material count rejected before traversal");
            equal(0, wrongMaterials.reads, "Rejected material count reads nothing");
        }

        CountingList<Vertex> growingVertices = new CountingList<>(vertex, 4, 4, 4, true, false);
        rejects(() -> new Face(Direction.UP, growingVertices, 0), "Growing vertex list");
        require(growingVertices.reads <= 4, "Growing vertex list cannot expand admitted traversal");
        CountingList<Face> growingFaces = new CountingList<>(face, 1, 1, 1, true, false);
        rejects(() -> new Source(growingFaces, List.of(material)), "Growing face list");
        require(growingFaces.reads <= 1, "Growing face list cannot expand admitted traversal");
        CountingList<Material> growingMaterials = new CountingList<>(material, 1, 1, 1, true, false);
        rejects(() -> new Source(List.of(face), growingMaterials), "Growing material list");
        require(growingMaterials.reads <= 1, "Growing material list cannot expand admitted traversal");

        CountingList<Vertex> endlessVertices = new CountingList<>(vertex, 4, Integer.MAX_VALUE, 4, false, true);
        rejects(() -> new Face(Direction.UP, endlessVertices, 0), "Iterator has more elements than its declared count");
        equal(4, endlessVertices.reads, "Endless iterator is stopped at admitted count");
        CountingList<Vertex> shortVertices = new CountingList<>(vertex, 4, 3, 4, false, false);
        rejects(() -> new Face(Direction.UP, shortVertices, 0), "Iterator has fewer elements than its declared count");
        require(shortVertices.reads <= 3, "Short iterator never reads a missing fourth element");
    }

    private static void sharedPlans() throws Exception {
        Fixture fixture = fixture(64, 32, true);
        Object generation = new Object();
        for (Strategy strategy : Strategy.values()) {
            Prepared plan = prepare(fixture.source(), strategy, generation);
            try (var executor = Executors.newFixedThreadPool(4)) {
                List<Callable<Boolean>> tasks = new ArrayList<>();
                for (int worker = 0; worker < 4; worker++) tasks.add(() -> {
                    int[] output = new int[fixture.expected().length];
                    for (int attempt = 0; attempt < 128; attempt++) {
                        Arrays.fill(output, SENTINEL);
                        emit(plan, fixture.instance(), generation, output);
                        if (!Arrays.equals(fixture.expected(), output)) throw new AssertionError("Shared plan changed on a distinct worker sink");
                    }
                    return true;
                });
                var futures = tasks.stream().map(executor::submit).toList();
                for (var future : futures) require(future.get(10, TimeUnit.SECONDS), "Shared plan deterministic on worker");
            }
        }
    }

    private static int bits(double value) { return Float.floatToRawIntBits((float) value); }
}
