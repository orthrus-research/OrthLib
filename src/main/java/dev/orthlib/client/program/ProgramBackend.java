package dev.orthlib.client.program;

import java.util.List;

/** Package-private native boundary; raw handles never leave this implementation layer. */
interface ProgramBackend {
    enum Stage { VERTEX, FRAGMENT }
    record ActiveUniform(String name, UniformValue.Type type, int size) { }
    boolean supported();
    int createShader(Stage stage);
    void source(int shader, String source);
    void compile(int shader);
    boolean compiled(int shader);
    String shaderLog(int shader, int maximum);
    int createProgram();
    void attach(int program, int shader);
    void detach(int program, int shader);
    void link(int program);
    boolean linked(int program);
    String programLog(int program, int maximum);
    List<ActiveUniform> activeUniforms(int program, int maximum);
    int uniformLocation(int program, String name);
    int currentProgram();
    void useProgram(int program);
    default void validateUniform(UniformValue value) { }
    void uniform(int location, UniformValue value);
    void deleteProgram(int program);
    void deleteShader(int shader);
}
