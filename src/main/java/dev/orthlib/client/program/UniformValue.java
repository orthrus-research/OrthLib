package dev.orthlib.client.program;

import java.util.List;

/** Immutable values for the deliberately bounded scalar/vector/matrix program interface. */
public sealed interface UniformValue {
    Type type();

    enum Type { FLOAT, VEC2, VEC3, VEC4, INT, BOOL, MAT4, SAMPLER_2D }

    record Float1(float x) implements UniformValue {
        public Float1 { finite(x); }
        @Override public Type type() { return Type.FLOAT; }
    }
    record Float2(float x, float y) implements UniformValue {
        public Float2 { finite(x, y); }
        @Override public Type type() { return Type.VEC2; }
    }
    record Float3(float x, float y, float z) implements UniformValue {
        public Float3 { finite(x, y, z); }
        @Override public Type type() { return Type.VEC3; }
    }
    record Float4(float x, float y, float z, float w) implements UniformValue {
        public Float4 { finite(x, y, z, w); }
        @Override public Type type() { return Type.VEC4; }
    }
    record Int1(int value) implements UniformValue {
        @Override public Type type() { return Type.INT; }
    }
    record Bool(boolean value) implements UniformValue {
        @Override public Type type() { return Type.BOOL; }
    }
    /** Texture-unit index only; textures and active-unit state remain host-owned. */
    record Sampler2D(int unit) implements UniformValue {
        public Sampler2D { if (unit < 0) throw new IllegalArgumentException("Negative texture unit"); }
        @Override public Type type() { return Type.SAMPLER_2D; }
    }
    /** Column-major, nontransposed matrix. The list is defensively copied. */
    record Matrix4(List<Float> elements) implements UniformValue {
        public Matrix4 {
            if (elements.size() != 16) throw new IllegalArgumentException("Expected 16 matrix elements");
            elements = List.copyOf(elements);
            for (float element : elements) finite(element);
        }
        @Override public Type type() { return Type.MAT4; }
    }

    private static void finite(float... values) {
        for (float value : values) if (!Float.isFinite(value)) throw new IllegalArgumentException("Nonfinite uniform");
    }
}
