package dev.orthlib.verification.coverage.edges;

import dev.orthlib.client.program.ProgramContext;
import dev.orthlib.client.program.ProgramDefinition;
import dev.orthlib.client.program.ProgramResource;
import dev.orthlib.client.program.UniformSpec;
import dev.orthlib.client.program.UniformValue;
import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageState;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** C14: bounded consumer graph failures after native target binding or native drawing. */
public final class EffectFailureCases {
    private static final int WIDTH = 24, HEIGHT = 16;
    private static final String VERTEX = """
        #version 120
        varying vec2 imageUv;
        void main() { gl_Position = gl_Vertex; imageUv = (gl_Vertex.xy + vec2(1.0)) * 0.5; }
        """;
    private static final String FRAGMENT_HEADER = """
        #version 120
        varying vec2 imageUv;
        uniform sampler2D sourceImage;
        """;
    private static final ProgramDefinition COPY = program("edge-caller-sentinel", "texture2D(sourceImage, imageUv)");
    private static final ProgramDefinition SWIZZLE = program("edge-graph-swizzle", "texture2D(sourceImage, imageUv).brga");
    private static final ProgramDefinition INVERT = program("edge-graph-invert",
        "vec4(vec3(1.0) - texture2D(sourceImage, imageUv).rgb, texture2D(sourceImage, imageUv).a)");
    private static final List<Case> CASES = List.of(new Case("after_bind_failure", Point.AFTER_BIND),
        new Case("after_bind_recovery", Point.NONE), new Case("after_stage_failure", Point.AFTER_STAGE),
        new Case("after_stage_recovery", Point.NONE));

    private EffectFailureCases() { }
    private enum Point { NONE, AFTER_BIND, AFTER_STAGE }
    private record Case(String id, Point point) { }

    public static void run(CoverageContext context) throws Exception {
        context.requireOwner();
        CoverageState worldState = new CoverageState();
        TransferState worldTransfer = new TransferState();
        var cases = new ArrayList<Map<String, Object>>();
        var host = new LinkedHashMap<String, Object>();
        ProgramContext hostPrograms = null;
        Target source = null, sentinel = null;
        try {
            worldState.configure(32);
            worldTransfer.normalize();
            source = new Target(WIDTH, HEIGHT, sourcePixels());
            sentinel = new Target(32, 24, sentinelPixels());
            hostPrograms = open(context);
            ProgramResource hostProgram = hostPrograms.createResource();
            applied(hostProgram.replace(1, COPY));
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, sentinel.framebuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source.framebuffer);
            GlStateManager.viewport(2, 3, 13, 9);
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
            GlStateManager.bindTexture(source.texture);
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE1);
            GlStateManager.enableTexture2D();
            GlStateManager.bindTexture(sentinel.texture);
            host.put("source", source.identity()); host.put("sentinel", sentinel.identity());
            host.put("sourceBeforeRgba", sourcePixels()); host.put("sentinelBeforeRgba", sentinelPixels());
            try (var ignored = hostProgram.borrow().orElseThrow().bind(sampler())) {
                host.put("programId", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                for (int index = 0; index < CASES.size(); index++) {
                    Case input = CASES.get(index);
                    Map<String, Object> row = execute(context, input, source, sentinel, hostPrograms);
                    cases.add(row);
                    context.observed("effectFailureCase" + index, row);
                    verifyCase(context, input, row);
                }
            }
        } finally {
            try {
                if (hostPrograms != null) retire(hostPrograms, host);
            } finally {
                try {
                    if (source != null) source.close();
                    if (sentinel != null) sentinel.close();
                } finally {
                    try { worldTransfer.close(); } finally { worldState.close(); }
                }
            }
        }
        host.put("sourceTextureAlive", source != null && GL11.glIsTexture(source.texture));
        host.put("sourceFramebufferAlive", source != null && GL30.glIsFramebuffer(source.framebuffer));
        host.put("sentinelTextureAlive", sentinel != null && GL11.glIsTexture(sentinel.texture));
        host.put("sentinelFramebufferAlive", sentinel != null && GL30.glIsFramebuffer(sentinel.framebuffer));
        host.put("stateBefore", worldState.before()); host.put("stateAfter", CoverageState.snapshot());
        host.put("transferBefore", worldTransfer.before); host.put("transferAfter", TransferState.snapshot());
        host.put("glError", GL11.glGetError());
        context.observed("effectFailureHost", host);
        var output = new LinkedHashMap<String, Object>();
        output.put("schema", 1); output.put("width", WIDTH); output.put("height", HEIGHT); output.put("channelTolerance", 1);
        output.put("clientThreadId", Thread.currentThread().threadId());
        output.put("worldIdentity", Integer.toUnsignedString(System.identityHashCode(context.minecraft.world)));
        output.put("cases", cases); output.put("host", host);
        output.put("scope", "Consumer-owned swizzle/invert graph exception cleanup and immediate recovery; no donor effect parity");
        context.data("effect_failure_cases", output);
        context.check("effect_failure_host_cleanup", retired(host) && !Boolean.TRUE.equals(host.get("sourceTextureAlive"))
            && !Boolean.TRUE.equals(host.get("sourceFramebufferAlive")) && !Boolean.TRUE.equals(host.get("sentinelTextureAlive"))
            && !Boolean.TRUE.equals(host.get("sentinelFramebufferAlive")), "The caller fixture retired its own sentinel program, textures and framebuffers");
        context.check("effect_failure_state_restore", worldState.restored() && worldTransfer.restored(),
            "The complete effect-failure fixture restored its declared native world state");
        context.check("effect_failure_gl_error", ((Number) host.get("glError")).intValue() == GL11.GL_NO_ERROR,
            "No GL error remained after graph failures, recoveries and caller cleanup");
    }

    private static Map<String, Object> execute(CoverageContext context, Case input, Target source, Target sentinel,
                                                ProgramContext hostPrograms) throws Exception {
        CoverageState state = new CoverageState();
        TransferState transfer = new TransferState();
        var row = new LinkedHashMap<String, Object>();
        var stages = new ArrayList<Map<String, Object>>();
        row.put("id", input.id); row.put("failurePoint", input.point.name());
        row.put("stateBefore", state.before()); row.put("transferBefore", transfer.before);
        row.put("hostBefore", hostPrograms.snapshot());
        ProgramContext programs = null;
        Target intermediate = null, output = null;
        var injected = new GraphFailure(input.id);
        boolean caught = false;
        try {
            state.configure(WIDTH);
            GlStateManager.disableAlpha(); GlStateManager.disableDepth(); GlStateManager.depthMask(false);
            transfer.normalize();
            programs = open(context);
            ProgramResource first = programs.createResource(), second = programs.createResource();
            applied(first.replace(1, SWIZZLE)); applied(second.replace(1, INVERT));
            intermediate = new Target(WIDTH, HEIGHT, clearPixels());
            output = new Target(WIDTH, HEIGHT, clearPixels());
            row.put("ownedTargets", List.of(intermediate.identity(), output.identity()));
            intermediate.bind();
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0); GlStateManager.bindTexture(source.texture);
            if (input.point == Point.AFTER_BIND) {
                row.put("injection", injection(intermediate, stages.size()));
                throw injected;
            }
            draw(first, source.texture, intermediate);
            stages.add(stage("swizzle", intermediate.read()));
            if (input.point == Point.AFTER_STAGE) {
                row.put("injection", injection(intermediate, stages.size()));
                throw injected;
            }
            draw(second, intermediate.texture, output);
            stages.add(stage("invert", output.read()));
            row.put("injection", null);
            capture(context, "effect_failure_" + input.id, (int[]) stages.getLast().get("rgba"));
        } catch (GraphFailure failure) {
            if (failure != injected) throw failure;
            caught = true;
        } finally {
            try {
                if (programs != null) retire(programs, row);
            } finally {
                try {
                    if (intermediate != null) intermediate.close();
                    if (output != null) output.close();
                } finally {
                    try { transfer.close(); } finally { state.close(); }
                }
            }
        }
        row.put("caughtInjected", caught); row.put("completedStages", stages.size()); row.put("stages", stages);
        row.put("stateAfter", CoverageState.snapshot()); row.put("transferAfter", TransferState.snapshot());
        row.put("hostAfter", hostPrograms.snapshot());
        row.put("ownedTexturesAlive", List.of(GL11.glIsTexture(intermediate.texture), GL11.glIsTexture(output.texture)));
        row.put("ownedFramebuffersAlive", List.of(GL30.glIsFramebuffer(intermediate.framebuffer), GL30.glIsFramebuffer(output.framebuffer)));
        row.put("borrowedSourceAlive", GL11.glIsTexture(source.texture) && GL30.glIsFramebuffer(source.framebuffer));
        row.put("borrowedSentinelAlive", GL11.glIsTexture(sentinel.texture) && GL30.glIsFramebuffer(sentinel.framebuffer));
        CoverageState observation = new CoverageState();
        TransferState observationTransfer = new TransferState();
        try {
            observationTransfer.normalize();
            row.put("sourceAfterRgba", source.read()); row.put("sentinelAfterRgba", sentinel.read());
            row.put("sourceParameters", source.parameters()); row.put("sentinelParameters", sentinel.parameters());
        } finally {
            try { observationTransfer.close(); } finally { observation.close(); }
        }
        row.put("stateAfterObservation", CoverageState.snapshot());
        row.put("transferAfterObservation", TransferState.snapshot()); row.put("glError", GL11.glGetError());
        return row;
    }

    @SuppressWarnings("unchecked")
    private static void verifyCase(CoverageContext context, Case input, Map<String, Object> row) {
        String prefix = "effect_failure_" + input.id;
        int expectedStages = input.point == Point.AFTER_BIND ? 0 : input.point == Point.AFTER_STAGE ? 1 : 2;
        context.check(prefix + "_path", ((Number) row.get("completedStages")).intValue() == expectedStages
            && Boolean.valueOf(input.point != Point.NONE).equals(row.get("caughtInjected")),
            "The declared native graph boundary executed before its injected failure or successful completion");
        context.check(prefix + "_state", row.get("stateBefore").equals(row.get("stateAfter"))
            && row.get("stateBefore").equals(row.get("stateAfterObservation"))
            && row.get("transferBefore").equals(row.get("transferAfter"))
            && row.get("transferBefore").equals(row.get("transferAfterObservation"))
            && row.get("hostBefore").equals(row.get("hostAfter")),
            "Graph unwind immediately restored caller read/draw targets, viewport, program, textures and transfer state");
        context.check(prefix + "_borrowed", Boolean.TRUE.equals(row.get("borrowedSourceAlive"))
            && Boolean.TRUE.equals(row.get("borrowedSentinelAlive"))
            && Arrays.equals(sourcePixels(), (int[]) row.get("sourceAfterRgba"))
            && Arrays.equals(sentinelPixels(), (int[]) row.get("sentinelAfterRgba")),
            "The graph preserved caller input and sentinel pixels and their native object ownership");
        context.check(prefix + "_cleanup", retired(row) && ((List<Boolean>) row.get("ownedTexturesAlive")).stream().noneMatch(Boolean::booleanValue)
            && ((List<Boolean>) row.get("ownedFramebuffersAlive")).stream().noneMatch(Boolean::booleanValue)
            && ((Number) row.get("glError")).intValue() == GL11.GL_NO_ERROR,
            "Owned graph targets and program generations retired before the following graph began");
        if (input.point == Point.NONE) {
            var stages = (List<Map<String, Object>>) row.get("stages");
            context.check(prefix + "_pixels", error((int[]) stages.get(0).get("rgba"), expectedSwizzle()) <= 1
                && error((int[]) stages.get(1).get("rgba"), expectedInvert()) <= 1,
                "Immediate subsequent native graph output matched the independent integer channel oracle");
        }
    }

    private static void retire(ProgramContext programs, Map<String, Object> facts) {
        facts.put("programsBeforeClose", programs.snapshot());
        programs.close(); facts.put("programsQueued", programs.snapshot());
        facts.put("drain", programs.drainRetirements()); facts.put("programsRetired", programs.snapshot());
    }
    private static boolean retired(Map<String, Object> facts) {
        var after = (ProgramContext.Snapshot) facts.get("programsRetired");
        return after.closed() && !after.contextLost() && after.resources() == 0 && after.nativeObjects() == 0
            && after.pendingRetirements() == 0 && after.activeBindings() == 0 && after.abandonedObjects() == 0
            && after.createdPrograms() == after.deletedPrograms() && after.createdShaders() == after.deletedShaders();
    }

    private static Map<String, Object> injection(Target target, int completed) {
        int[] rgba = target.read();
        return Map.of("completedStages", completed, "drawFramebuffer", GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
            "readFramebuffer", GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), "program", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
            "activeTexture", GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE), "texture", GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),
            "viewport", viewport(), "rgba", rgba);
    }
    private static List<Integer> viewport() {
        var values = BufferUtils.createIntBuffer(4); GL11.glGetIntegerv(GL11.GL_VIEWPORT, values);
        return List.of(values.get(0), values.get(1), values.get(2), values.get(3));
    }
    private static Map<String, Object> stage(String name, int[] pixels) {
        return Map.of("name", name, "width", WIDTH, "height", HEIGHT, "rgba", pixels, "hash", Arrays.hashCode(pixels));
    }
    private static ProgramContext open(CoverageContext context) {
        Object token = GL.getCapabilities();
        var result = ProgramContext.open(context::requireOwner, () -> GL.getCapabilities() == token ? token : null);
        if (!(result instanceof ProgramContext.Opened opened)) throw new IllegalStateException("No native program context");
        return opened.context();
    }
    private static ProgramDefinition program(String label, String expression) {
        return new ProgramDefinition(label, VERTEX, FRAGMENT_HEADER + "void main() { gl_FragColor = " + expression + "; }\n",
            List.of(new UniformSpec("sourceImage", UniformValue.Type.SAMPLER_2D, false, null)));
    }
    private static Map<String, UniformValue> sampler() { return Map.of("sourceImage", new UniformValue.Sampler2D(0)); }
    private static void applied(ProgramResource.Replacement replacement) {
        if (!(replacement instanceof ProgramResource.Applied)) throw new IllegalStateException("Graph shader rejected: " + replacement);
    }
    private static void draw(ProgramResource resource, int source, Target target) {
        if (source == target.texture) throw new IllegalStateException("Graph feedback target");
        target.bind(); GlStateManager.setActiveTexture(GL13.GL_TEXTURE0); GlStateManager.bindTexture(source);
        try (var ignored = resource.borrow().orElseThrow().bind(sampler())) {
            GL11.glBegin(GL11.GL_TRIANGLES);
            GL11.glVertex2f(-1, -1); GL11.glVertex2f(3, -1); GL11.glVertex2f(-1, 3); GL11.glEnd();
        }
    }
    private static int[] sourcePixels() {
        int[] values = new int[WIDTH * HEIGHT * 4];
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            int offset = (y * WIDTH + x) * 4;
            values[offset] = 7 * x + 3 * y; values[offset + 1] = 11 * y + 2 * x;
            values[offset + 2] = (13 * x + 17 * y) % 256; values[offset + 3] = 255;
        }
        return values;
    }
    private static int[] sentinelPixels() {
        int[] values = new int[32 * 24 * 4];
        for (int y = 0; y < 24; y++) for (int x = 0; x < 32; x++) {
            int offset = (y * 32 + x) * 4;
            values[offset] = 3 * x + 5; values[offset + 1] = 5 * y + 17;
            values[offset + 2] = 2 * (x + y) + 29; values[offset + 3] = 255;
        }
        return values;
    }
    private static int[] clearPixels() {
        int[] values = new int[WIDTH * HEIGHT * 4];
        for (int offset = 0; offset < values.length; offset += 4) {
            values[offset] = 19; values[offset + 1] = 37; values[offset + 2] = 83; values[offset + 3] = 255;
        }
        return values;
    }
    private static int[] expectedSwizzle() {
        int[] source = sourcePixels(), result = source.clone();
        for (int offset = 0; offset < source.length; offset += 4) {
            result[offset] = source[offset + 2]; result[offset + 1] = source[offset]; result[offset + 2] = source[offset + 1];
        }
        return result;
    }
    private static int[] expectedInvert() {
        int[] values = expectedSwizzle();
        for (int index = 0; index < values.length; index++) if (index % 4 != 3) values[index] = 255 - values[index];
        return values;
    }
    private static int error(int[] first, int[] second) {
        int maximum = 0;
        for (int index = 0; index < first.length; index++) maximum = Math.max(maximum, Math.abs(first[index] - second[index]));
        return maximum;
    }
    private static void capture(CoverageContext context, String name, int[] rgba) throws Exception {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        try {
            for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
                int i = (y * WIDTH + x) * 4;
                image.setRGB(x, HEIGHT - y - 1, rgba[i + 3] << 24 | rgba[i] << 16 | rgba[i + 1] << 8 | rgba[i + 2]);
            }
            context.saveImage(name, image);
        } finally { image.flush(); }
    }

    private static final class Target implements AutoCloseable {
        final int width, height, texture, framebuffer;
        boolean closed;
        Target(int width, int height, int[] rgba) {
            this.width = width; this.height = height;
            texture = GL11.glGenTextures();
            int stagedFramebuffer = 0;
            try {
                GlStateManager.bindTexture(texture);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                ByteBuffer bytes = BufferUtils.createByteBuffer(rgba.length);
                for (int value : rgba) bytes.put((byte) value); bytes.flip();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
                framebuffer = stagedFramebuffer = GL30.glGenFramebuffers(); bind();
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0); GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                    throw new IllegalStateException("Incomplete graph fixture target");
            } catch (RuntimeException | Error failure) {
                if (stagedFramebuffer != 0) GL30.glDeleteFramebuffers(stagedFramebuffer);
                GlStateManager.deleteTexture(texture); throw failure;
            }
        }
        void bind() { GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer); GlStateManager.viewport(0, 0, width, height); }
        int[] read() {
            bind(); ByteBuffer bytes = BufferUtils.createByteBuffer(width * height * 4);
            GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
            int[] result = new int[bytes.remaining()];
            for (int i = 0; i < result.length; i++) result[i] = Byte.toUnsignedInt(bytes.get(i));
            return result;
        }
        Map<String, Object> identity() {
            return Map.of("texture", texture, "framebuffer", framebuffer, "width", width, "height", height,
                "textureAlive", GL11.glIsTexture(texture), "framebufferAlive", GL30.glIsFramebuffer(framebuffer));
        }
        Map<String, Integer> parameters() {
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE0); GlStateManager.bindTexture(texture);
            var result = new LinkedHashMap<String, Integer>();
            for (int key : new int[]{GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_TEXTURE_WRAP_S, GL11.GL_TEXTURE_WRAP_T})
                result.put(Integer.toString(key), GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, key));
            return Map.copyOf(result);
        }
        @Override public void close() {
            if (closed) return;
            closed = true; GL30.glDeleteFramebuffers(framebuffer); GlStateManager.deleteTexture(texture);
        }
    }

    private static final class TransferState implements AutoCloseable {
        static final int[] ROWS = {GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
            GL11.GL_UNPACK_ROW_LENGTH, GL11.GL_UNPACK_SKIP_ROWS, GL11.GL_UNPACK_SKIP_PIXELS};
        final Map<String, Integer> before = snapshot();
        void normalize() {
            for (int key : ROWS) GL11.glPixelStorei(key, 0);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0); GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        }
        static Map<String, Integer> snapshot() {
            var values = new LinkedHashMap<String, Integer>();
            for (int key : ROWS) values.put(Integer.toString(key), GL11.glGetInteger(key));
            values.put("packBuffer", GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            values.put("unpackBuffer", GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
            return Map.copyOf(values);
        }
        boolean restored() { return before.equals(snapshot()); }
        @Override public void close() {
            for (int key : ROWS) GL11.glPixelStorei(key, before.get(Integer.toString(key)));
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, before.get("packBuffer"));
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, before.get("unpackBuffer"));
        }
    }
    private static final class GraphFailure extends RuntimeException { GraphFailure(String message) { super(message); } }
}
