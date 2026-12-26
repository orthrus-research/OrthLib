package dev.orthlib.client.program;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.util.ArrayList;
import java.util.List;

/** Calls only the loader's current OpenGL context; the context owner guards every entry. */
final class LwjglProgramBackend implements ProgramBackend {
    private static final int MAX_UNIFORM_NAME_BYTES = 129;

    @Override
    public boolean supported() {
        try {
            return GL.getCapabilities().OpenGL20;
        } catch (IllegalStateException absentContext) {
            return false;
        }
    }

    @Override
    public int createShader(Stage stage) {
        return GL20.glCreateShader(switch (stage) {
            case VERTEX -> GL20.GL_VERTEX_SHADER;
            case FRAGMENT -> GL20.GL_FRAGMENT_SHADER;
        });
    }

    @Override public void source(int shader, String source) {
        var encoded = MemoryUtil.memUTF8(source, false);
        try (var stack = MemoryStack.stackPush()) {
            GL20.glShaderSource(shader, stack.pointers(MemoryUtil.memAddress(encoded)), stack.ints(encoded.remaining()));
        }
        finally { MemoryUtil.memFree(encoded); }
    }
    @Override public void compile(int shader) { GL20.glCompileShader(shader); }
    @Override public boolean compiled(int shader) { return GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != GL11.GL_FALSE; }
    @Override public String shaderLog(int shader, int maximum) { return GL20.glGetShaderInfoLog(shader, maximum); }
    @Override public int createProgram() { return GL20.glCreateProgram(); }
    @Override public void attach(int program, int shader) { GL20.glAttachShader(program, shader); }
    @Override public void detach(int program, int shader) { GL20.glDetachShader(program, shader); }
    @Override public void link(int program) { GL20.glLinkProgram(program); }
    @Override public boolean linked(int program) { return GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_FALSE; }
    @Override public String programLog(int program, int maximum) { return GL20.glGetProgramInfoLog(program, maximum); }

    @Override
    public List<ActiveUniform> activeUniforms(int program, int maximum) {
        int count = GL20.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORMS);
        if (count < 0 || count > maximum) throw new IllegalArgumentException("Active uniforms exceed the admitted limit");
        if (count == 0) return List.of();
        int nameBytes = GL20.glGetProgrami(program, GL20.GL_ACTIVE_UNIFORM_MAX_LENGTH);
        if (nameBytes < 1 || nameBytes > MAX_UNIFORM_NAME_BYTES) {
            throw new IllegalArgumentException("Active uniform name exceeds the admitted limit");
        }
        var result = new ArrayList<ActiveUniform>(count);
        try (var stack = MemoryStack.stackPush()) {
            var size = stack.mallocInt(1);
            var type = stack.mallocInt(1);
            for (int index = 0; index < count; index++) {
                String name = GL20.glGetActiveUniform(program, index, nameBytes, size, type);
                if (size.get(0) != 1 || name.indexOf('[') >= 0) {
                    throw new IllegalArgumentException("Uniform arrays are outside the scalar/vector/matrix contract");
                }
                result.add(new ActiveUniform(name, uniformType(type.get(0)), size.get(0)));
            }
        }
        return List.copyOf(result);
    }

    private static UniformValue.Type uniformType(int nativeType) {
        return switch (nativeType) {
            case GL11.GL_FLOAT -> UniformValue.Type.FLOAT;
            case GL20.GL_FLOAT_VEC2 -> UniformValue.Type.VEC2;
            case GL20.GL_FLOAT_VEC3 -> UniformValue.Type.VEC3;
            case GL20.GL_FLOAT_VEC4 -> UniformValue.Type.VEC4;
            case GL11.GL_INT -> UniformValue.Type.INT;
            case GL20.GL_BOOL -> UniformValue.Type.BOOL;
            case GL20.GL_FLOAT_MAT4 -> UniformValue.Type.MAT4;
            case GL20.GL_SAMPLER_2D -> UniformValue.Type.SAMPLER_2D;
            default -> throw new IllegalArgumentException("Unsupported active uniform type: " + nativeType);
        };
    }

    @Override public int uniformLocation(int program, String name) { return GL20.glGetUniformLocation(program, name); }
    @Override public int currentProgram() { return GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM); }

    /** Native and Kirino program binds have no shared global cache; callers own semantic claims. */
    @Override public void useProgram(int program) { GL20.glUseProgram(program); }

    @Override
    public void validateUniform(UniformValue value) {
        if (value instanceof UniformValue.Sampler2D sampler) {
            int units = GL11.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
            if (sampler.unit() >= units) throw new IllegalArgumentException("Sampler exceeds the current context's texture units");
        }
    }

    @Override
    public void uniform(int location, UniformValue value) {
        switch (value) {
            case UniformValue.Float1 v -> GL20.glUniform1f(location, v.x());
            case UniformValue.Float2 v -> GL20.glUniform2f(location, v.x(), v.y());
            case UniformValue.Float3 v -> GL20.glUniform3f(location, v.x(), v.y(), v.z());
            case UniformValue.Float4 v -> GL20.glUniform4f(location, v.x(), v.y(), v.z(), v.w());
            case UniformValue.Int1 v -> GL20.glUniform1i(location, v.value());
            case UniformValue.Bool v -> GL20.glUniform1i(location, v.value() ? 1 : 0);
            case UniformValue.Sampler2D v -> GL20.glUniform1i(location, v.unit());
            case UniformValue.Matrix4 v -> {
                try (var stack = MemoryStack.stackPush()) {
                    var elements = stack.mallocFloat(16);
                    for (float element : v.elements()) elements.put(element);
                    elements.flip();
                    GL20.glUniformMatrix4fv(location, false, elements);
                }
            }
        }
    }

    @Override public void deleteProgram(int program) { GL20.glDeleteProgram(program); }
    @Override public void deleteShader(int shader) { GL20.glDeleteShader(shader); }
}
