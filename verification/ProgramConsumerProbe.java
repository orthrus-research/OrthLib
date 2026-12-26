import dev.orthlib.client.program.ProgramContext;
import dev.orthlib.client.program.ProgramDefinition;
import dev.orthlib.client.program.ProgramResource;
import dev.orthlib.client.program.UniformSpec;
import dev.orthlib.client.program.UniformValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Exported-root consumer: definitions and no-context admission execute without Minecraft or LWJGL. */
@SuppressWarnings("try")
public final class ProgramConsumerProbe {
    private static final String VERTEX = "#version 120\nvoid main() { gl_Position = gl_Vertex; }";
    private static int checks;

    /** Compile-checked GUI workflow. The caller forwards new source on its native reload callback. */
    public static ProgramResource.Replacement reloadGui(ProgramResource resource, long revision,
                                                        String vertexSource, String fragmentSource) {
        return resource.replace(revision, guiDefinition(vertexSource, fragmentSource));
    }

    /** Compile-checked GUI use; the caller owns geometry, timing and the native render boundary. */
    public static boolean drawGui(ProgramResource resource, float width, float height, float time,
                                  boolean showCube, Runnable drawGeometry) {
        if (!(width > 0) || !(height > 0)) throw new IllegalArgumentException("Positive GUI extent required");
        var borrower = resource.borrow();
        if (borrower.isEmpty()) return false;
        try (var binding = borrower.get().bind(Map.of(
                "resolution", new UniformValue.Float2(width, height),
                "time", new UniformValue.Float1(time), "showCube", new UniformValue.Bool(showCube)))) {
            drawGeometry.run();
        }
        return true;
    }

    /** Compile-checked independent full-image workflow. The caller borrows/binds/restores its FBO and texture. */
    public static boolean drawFullImage(ProgramResource resource, int textureUnit, float opacity, Runnable drawImage) {
        var borrower = resource.borrow();
        if (borrower.isEmpty()) return false;
        try (var binding = borrower.get().bind(Map.of(
                "sourceTexture", new UniformValue.Sampler2D(textureUnit), "opacity", new UniformValue.Float1(opacity)))) {
            drawImage.run();
        }
        return true;
    }

    /** Compile-checked teardown. Active scopes must exit before the host requires a fully drained context. */
    public static ProgramContext.DrainResult dispose(ProgramResource resource, ProgramContext context) {
        resource.close();
        return context.drainRetirements();
    }

    private static ProgramDefinition guiDefinition(String vertex, String fragment) {
        return new ProgramDefinition("exported-gui", vertex, fragment, List.of(
            new UniformSpec("resolution", UniformValue.Type.VEC2, false, null),
            new UniformSpec("time", UniformValue.Type.FLOAT, false, null),
            new UniformSpec("showCube", UniformValue.Type.BOOL, false, new UniformValue.Bool(true))));
    }

    public static ProgramDefinition fullImageDefinition(String vertex, String fragment) {
        return new ProgramDefinition("exported-full-image", vertex, fragment, List.of(
            new UniformSpec("sourceTexture", UniformValue.Type.SAMPLER_2D, false, new UniformValue.Sampler2D(0)),
            new UniformSpec("opacity", UniformValue.Type.FLOAT, false, new UniformValue.Float1(1))));
    }

    public static void main(String[] args) {
        require(Runtime.version().feature() == 26);
        ProgramDefinition gui = guiDefinition(VERTEX, """
            #version 120
            uniform vec2 resolution;
            uniform float time;
            uniform bool showCube;
            void main() {
                gl_FragColor = vec4(gl_FragCoord.xy / resolution, fract(time), showCube ? 1.0 : 0.5);
            }
            """);
        require(gui.uniforms().size() == 3 && gui.uniforms().get(2).defaultValue().equals(new UniformValue.Bool(true)));
        ProgramDefinition image = fullImageDefinition("""
            #version 120
            varying vec2 uv;
            void main() { gl_Position = gl_Vertex; uv = (gl_Vertex.xy + vec2(1.0)) * 0.5; }
            """, """
            #version 120
            varying vec2 uv;
            uniform sampler2D sourceTexture;
            uniform float opacity;
            void main() { gl_FragColor = texture2D(sourceTexture, uv) * opacity; }
            """);
        require(image.uniforms().size() == 2 && image.uniforms().getFirst().type() == UniformValue.Type.SAMPLER_2D);
        require(new UniformValue.Float1(1).type() == UniformValue.Type.FLOAT);
        require(new UniformValue.Float2(1, 2).type() == UniformValue.Type.VEC2);
        require(new UniformValue.Float3(1, 2, 3).type() == UniformValue.Type.VEC3);
        require(new UniformValue.Float4(1, 2, 3, 4).type() == UniformValue.Type.VEC4);
        require(new UniformValue.Int1(1).type() == UniformValue.Type.INT
            && new UniformValue.Bool(true).type() == UniformValue.Type.BOOL);
        require(rejects(() -> new UniformValue.Float1(Float.NaN)));
        require(rejects(() -> new UniformValue.Float3(0, Float.POSITIVE_INFINITY, 0)));
        require(rejects(() -> new UniformValue.Sampler2D(-1)));
        var matrixInput = new ArrayList<>(List.of(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f, 0.25f, 0f, 0f, 1f));
        var matrix = new UniformValue.Matrix4(matrixInput);
        matrixInput.set(12, 9f);
        require(matrix.type() == UniformValue.Type.MAT4 && matrix.elements().get(12) == 0.25f);
        require(rejects(() -> new UniformValue.Matrix4(List.of(1f))));
        require(rejects(() -> new UniformSpec("gl_reserved", UniformValue.Type.FLOAT, false, null)));
        require(rejects(() -> new UniformSpec("badDefault", UniformValue.Type.FLOAT, false, new UniformValue.Int1(1))));
        var declarations = new ArrayList<>(gui.uniforms());
        var immutable = new ProgramDefinition("owned-input", gui.vertexSource(), gui.fragmentSource(), declarations);
        declarations.clear();
        require(immutable.uniforms().size() == 3);
        require(rejects(() -> new ProgramDefinition("duplicate", VERTEX, "void main() {}",
            List.of(gui.uniforms().getFirst(), gui.uniforms().getFirst()))));
        require(rejects(() -> new ProgramDefinition("empty", "", "void main() {}", List.of())));
        require(rejects(() -> new ProgramDefinition("nul", VERTEX, "\0", List.of())));
        require(rejects(() -> new ProgramDefinition("unicode", VERTEX, "\ud800", List.of())));
        require(rejects(() -> new ProgramContext.Limits(1, 2, 1, 1, 1024, 1, 128)));

        var ownerChecks = new AtomicInteger();
        ProgramContext.Opening absent = ProgramContext.open(ownerChecks::incrementAndGet, () -> null);
        require(absent instanceof ProgramContext.Unavailable && ownerChecks.get() == 1);
        var tokenReads = new AtomicInteger();
        boolean threadRejected;
        try {
            ProgramContext.open(() -> { throw new IllegalStateException("foreign thread"); },
                () -> { tokenReads.incrementAndGet(); return null; });
            threadRejected = false;
        } catch (IllegalStateException expected) {
            threadRejected = true;
        }
        require(threadRejected && tokenReads.get() == 0);
        require(absent instanceof ProgramContext.Unavailable unavailable && !unavailable.reason().isBlank());
        System.out.println("{\"checks\":" + checks + ",\"pid\":" + ProcessHandle.current().pid()
            + ",\"javaRuntimeVersion\":\"" + System.getProperty("java.runtime.version")
            + "\",\"nativeExecuted\":false}");
    }

    private static boolean rejects(Runnable action) {
        try { action.run(); return false; }
        catch (IllegalArgumentException expected) { return true; }
    }
    private static void require(boolean condition) {
        if (!condition) throw new AssertionError("Exported program consumer check failed at " + (checks + 1));
        checks++;
    }
}
