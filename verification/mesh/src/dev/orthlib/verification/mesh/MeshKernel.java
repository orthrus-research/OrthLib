package dev.orthlib.verification.mesh;

import java.util.List;
import java.util.Objects;
import java.util.ArrayList;

/** Private CPU comparison, not an exported OrthLib API or a native vertex sink. */
public final class MeshKernel {
    public static final int MAX_FACES = 16_384;
    public static final int WORDS_PER_VERTEX = 7;
    public static final long MAX_PLAN_BYTES = 4L * 1024 * 1024;
    public static final long MAX_LOCAL_TRANSLATION = 16_384;

    private MeshKernel() { }

    public enum Strategy { DIRECT, INTERLEAVED, SPLIT }
    public enum Direction { DOWN, UP, NORTH, SOUTH, WEST, EAST }

    public record Vertex(double x, double y, double z, double u, double v) {
        public Vertex {
            finite(x); finite(y); finite(z); finite(u); finite(v);
            if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > 4096) {
                throw new IllegalArgumentException("Local geometry exceeds registered bounds");
            }
            if (Math.abs(u) > 4096 || Math.abs(v) > 4096) {
                throw new IllegalArgumentException("Local UV exceeds registered bounds");
            }
        }
    }

    public record Box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        public Box {
            finite(minX); finite(minY); finite(minZ); finite(maxX); finite(maxY); finite(maxZ);
            if (!(minX < maxX && minY < maxY && minZ < maxZ)) {
                throw new IllegalArgumentException("Positive-volume box required");
            }
        }
    }

    public record Face(Direction direction, List<Vertex> vertices, int material) {
        public Face {
            Objects.requireNonNull(direction);
            if (material < 0) throw new IllegalArgumentException("Negative material index");
            vertices = boundedCopy(vertices, 4, 4);
        }
    }

    public record Material(double minU, double minV, double maxU, double maxV, int argb) {
        public Material {
            finite(minU); finite(minV); finite(maxU); finite(maxV);
            if (minU < 0 || minV < 0 || maxU > 1 || maxV > 1 || minU >= maxU || minV >= maxV) {
                throw new IllegalArgumentException("Ordered normalized sprite bounds required");
            }
        }
    }

    public record Source(List<Face> faces, List<Material> materials) {
        public Source {
            int faceCount = checkedCount(faces, 1, MAX_FACES);
            int materialCount = checkedCount(materials, 1, MAX_FACES);
            faces = boundedCopy(faces, faceCount, faceCount);
            materials = boundedCopy(materials, materialCount, materialCount);
            for (Face face : faces) {
                if (face.material() >= materials.size()) throw new IllegalArgumentException("Unknown material");
            }
        }

        public int vertices() { return Math.multiplyExact(faces.size(), 4); }
        public int outputWords() { return Math.multiplyExact(vertices(), WORDS_PER_VERTEX); }
    }

    /** Immutable, already-admitted dynamic inputs; no native world light is captured here. */
    public static final class Instance {
        private final long x, y, z;
        private final int tint;
        private final float[] ao;
        private final int[] light;

        public Instance(int worldX, int worldY, int worldZ, int originX, int originY, int originZ,
                        int tint, float[] ao, int[] light) {
            x = local(worldX, originX); y = local(worldY, originY); z = local(worldZ, originZ);
            if (ao.length == 0 || ao.length > MAX_FACES * 4 || ao.length != light.length) {
                throw new IllegalArgumentException("Dynamic input count outside registered bounds");
            }
            this.ao = ao.clone();
            this.light = light.clone();
            for (float value : this.ao) {
                if (!Float.isFinite(value) || value < 0 || value > 1) throw new IllegalArgumentException("Invalid AO");
            }
            this.tint = tint;
        }

        private static long local(int coordinate, int origin) {
            long result = (long) coordinate - origin;
            if (Math.abs(result) > MAX_LOCAL_TRANSLATION) throw new IllegalArgumentException("Local translation too large");
            return result;
        }
    }

    public sealed interface Prepared permits Direct, Interleaved, Split {
        int vertices();
        long primitivePayloadBytes();
        Object generation();
    }

    private record Direct(Source source, Object generation) implements Prepared {
        @Override public int vertices() { return source.vertices(); }
        @Override public long primitivePayloadBytes() { return 0; }
    }

    private record Interleaved(double[] xyz, int[] staticWords, Object generation) implements Prepared {
        @Override public int vertices() { return xyz.length / 3; }
        @Override public long primitivePayloadBytes() { return (long) xyz.length * 8 + (long) staticWords.length * 4; }
    }

    private record Split(double[] x, double[] y, double[] z, int[] u, int[] v, int[] argb,
                         Object generation) implements Prepared {
        @Override public int vertices() { return x.length; }
        @Override public long primitivePayloadBytes() { return (long) x.length * (3 * 8 + 3 * 4); }
    }

    public static Prepared prepare(Source source, Strategy strategy, Object generation) {
        Objects.requireNonNull(source); Objects.requireNonNull(strategy); Objects.requireNonNull(generation);
        int vertices = source.vertices();
        long payload = Math.multiplyExact((long) vertices, 36L);
        if (payload > MAX_PLAN_BYTES) throw new IllegalArgumentException("Plan payload budget exceeded");
        if (strategy == Strategy.DIRECT) return new Direct(source, generation);
        if (strategy == Strategy.INTERLEAVED) {
            double[] xyz = new double[Math.multiplyExact(vertices, 3)];
            int[] words = new int[Math.multiplyExact(vertices, 3)];
            int index = 0;
            for (Face face : source.faces()) {
                Material material = source.materials().get(face.material());
                for (Vertex vertex : face.vertices()) {
                    int offset = index++ * 3;
                    xyz[offset] = vertex.x(); xyz[offset + 1] = vertex.y(); xyz[offset + 2] = vertex.z();
                    words[offset] = mappedU(vertex, material); words[offset + 1] = mappedV(vertex, material);
                    words[offset + 2] = material.argb();
                }
            }
            return new Interleaved(xyz, words, generation);
        }
        double[] x = new double[vertices], y = new double[vertices], z = new double[vertices];
        int[] u = new int[vertices], v = new int[vertices], argb = new int[vertices];
        int index = 0;
        for (Face face : source.faces()) {
            Material material = source.materials().get(face.material());
            for (Vertex vertex : face.vertices()) {
                x[index] = vertex.x(); y[index] = vertex.y(); z[index] = vertex.z();
                u[index] = mappedU(vertex, material); v[index] = mappedV(vertex, material);
                argb[index++] = material.argb();
            }
        }
        return new Split(x, y, z, u, v, argb, generation);
    }

    public static int[] emit(Prepared plan, Instance instance, Object currentGeneration, int[] output) {
        Objects.requireNonNull(plan); Objects.requireNonNull(instance); Objects.requireNonNull(output);
        if (plan.generation() != currentGeneration) throw new IllegalStateException("Stale atlas generation");
        int count = plan.vertices();
        if (instance.ao.length != count || output.length < count * WORDS_PER_VERTEX) {
            throw new IllegalArgumentException("Instance or sink capacity differs from admitted plan");
        }
        switch (plan) {
            case Direct direct -> {
                int index = 0;
                List<Face> faces = direct.source().faces();
                for (int faceIndex = 0; faceIndex < faces.size(); faceIndex++) {
                    Face face = faces.get(faceIndex);
                    Material material = direct.source().materials().get(face.material());
                    for (int corner = 0; corner < 4; corner++) {
                        Vertex vertex = face.vertices().get(corner);
                        write(output, index, vertex.x(), vertex.y(), vertex.z(), mappedU(vertex, material),
                                mappedV(vertex, material), material.argb(), instance);
                        index++;
                    }
                }
            }
            case Interleaved packed -> {
                for (int index = 0; index < count; index++) {
                    int offset = index * 3;
                    write(output, index, packed.xyz()[offset], packed.xyz()[offset + 1], packed.xyz()[offset + 2],
                            packed.staticWords()[offset], packed.staticWords()[offset + 1],
                            packed.staticWords()[offset + 2], instance);
                }
            }
            case Split split -> {
                for (int index = 0; index < count; index++) {
                    write(output, index, split.x()[index], split.y()[index], split.z()[index],
                            split.u()[index], split.v()[index], split.argb()[index], instance);
                }
            }
        }
        return output;
    }

    private static void write(int[] output, int vertex, double x, double y, double z,
                              int u, int v, int argb, Instance instance) {
        int offset = vertex * WORDS_PER_VERTEX;
        output[offset] = Float.floatToRawIntBits((float) (x + instance.x));
        output[offset + 1] = Float.floatToRawIntBits((float) (y + instance.y));
        output[offset + 2] = Float.floatToRawIntBits((float) (z + instance.z));
        output[offset + 3] = color(argb, instance.tint, instance.ao[vertex]);
        output[offset + 4] = u; output[offset + 5] = v; output[offset + 6] = instance.light[vertex];
    }

    /** ARGB inputs; logical little-endian RGBA output word. AO modulates RGB only. */
    static int color(int material, int tint, float ao) {
        int a = product(material >>> 24, tint >>> 24);
        int r = Math.round(product(material >>> 16 & 255, tint >>> 16 & 255) * ao);
        int g = Math.round(product(material >>> 8 & 255, tint >>> 8 & 255) * ao);
        int b = Math.round(product(material & 255, tint & 255) * ao);
        return a << 24 | b << 16 | g << 8 | r;
    }

    private static int product(int first, int second) { return (first * second + 127) / 255; }
    private static int mappedU(Vertex vertex, Material material) {
        return Float.floatToRawIntBits((float) (material.minU() + vertex.u() * (material.maxU() - material.minU())));
    }
    private static int mappedV(Vertex vertex, Material material) {
        return Float.floatToRawIntBits((float) (material.minV() + vertex.v() * (material.maxV() - material.minV())));
    }
    private static void finite(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Finite input required");
    }

    private static <T> List<T> boundedCopy(List<T> source, int minimum, int maximum) {
        int count = checkedCount(source, minimum, maximum);
        ArrayList<T> copy = new ArrayList<>(count);
        var iterator = source.iterator();
        for (int index = 0; index < count; index++) {
            if (!iterator.hasNext()) throw new IllegalArgumentException("Source count changed during admission");
            copy.add(Objects.requireNonNull(iterator.next()));
        }
        if (iterator.hasNext() || source.size() != count) throw new IllegalArgumentException("Source count changed during admission");
        return List.copyOf(copy);
    }

    private static int checkedCount(List<?> source, int minimum, int maximum) {
        int count = source.size();
        if (count < minimum || count > maximum) throw new IllegalArgumentException("Source count outside registered bounds");
        return count;
    }

    /** Independently expressed outward winding; caller explicitly chooses the DOWN V mirror. */
    public static Face cuboidFace(Box b, Direction direction, int material, boolean mirrorDownV) {
        double x0 = b.minX(), y0 = b.minY(), z0 = b.minZ(), x1 = b.maxX(), y1 = b.maxY(), z1 = b.maxZ();
        List<Vertex> vertices = switch (direction) {
            case DOWN -> List.of(new Vertex(x0, y0, z0, x0, z0), new Vertex(x1, y0, z0, x1, z0),
                    new Vertex(x1, y0, z1, x1, z1), new Vertex(x0, y0, z1, x0, z1));
            case UP -> List.of(new Vertex(x0, y1, z0, x0, z0), new Vertex(x0, y1, z1, x0, z1),
                    new Vertex(x1, y1, z1, x1, z1), new Vertex(x1, y1, z0, x1, z0));
            case NORTH -> List.of(new Vertex(x0, y0, z0, 1 - x0, 1 - y0), new Vertex(x0, y1, z0, 1 - x0, 1 - y1),
                    new Vertex(x1, y1, z0, 1 - x1, 1 - y1), new Vertex(x1, y0, z0, 1 - x1, 1 - y0));
            case SOUTH -> List.of(new Vertex(x0, y0, z1, x0, 1 - y0), new Vertex(x1, y0, z1, x1, 1 - y0),
                    new Vertex(x1, y1, z1, x1, 1 - y1), new Vertex(x0, y1, z1, x0, 1 - y1));
            case WEST -> List.of(new Vertex(x0, y0, z0, z0, 1 - y0), new Vertex(x0, y0, z1, z1, 1 - y0),
                    new Vertex(x0, y1, z1, z1, 1 - y1), new Vertex(x0, y1, z0, z0, 1 - y1));
            case EAST -> List.of(new Vertex(x1, y0, z0, 1 - z0, 1 - y0), new Vertex(x1, y1, z0, 1 - z0, 1 - y1),
                    new Vertex(x1, y1, z1, 1 - z1, 1 - y1), new Vertex(x1, y0, z1, 1 - z1, 1 - y0));
        };
        if (direction == Direction.DOWN && mirrorDownV) {
            vertices = vertices.stream().map(v -> new Vertex(v.x(), v.y(), v.z(), v.u(), z0 + z1 - v.v())).toList();
        }
        return new Face(direction, vertices, material);
    }
}
