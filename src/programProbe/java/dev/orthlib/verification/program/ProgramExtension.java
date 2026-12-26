package dev.orthlib.verification.program;

import dev.orthlib.client.program.ProgramContext;
import dev.orthlib.client.program.ProgramDefinition;
import dev.orthlib.client.program.ProgramResource;
import dev.orthlib.client.program.UniformSpec;
import dev.orthlib.client.program.UniformValue;
import dev.orthlib.verification.platform.PlatformClientExtension;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Installed, opt-in consumer fixture. No test objects or callbacks enter the production JAR. */
@SuppressWarnings("try")
public final class ProgramExtension implements PlatformClientExtension {
    private static final int SIZE = 96;
    private static final String VERTEX = """
        #version 120
        varying vec2 imageUv;
        void main() {
            gl_Position = gl_Vertex;
            imageUv = (gl_Vertex.xy + vec2(1.0)) * 0.5;
        }
        """;
    private static final String FRAGMENT = """
        #version 120
        uniform vec4 tint;
        uniform float gain;
        void main() { gl_FragColor = tint * gain; }
        """;
    private static final String REPLACEMENT_FRAGMENT = """
        #version 120
        uniform vec4 tint;
        uniform float gain;
        void main() { gl_FragColor = vec4(tint.bgr, tint.a) * gain; }
        """;
    private static final List<UniformSpec> COLOR_UNIFORMS = List.of(
        new UniformSpec("tint", UniformValue.Type.VEC4, false, null),
        new UniformSpec("gain", UniformValue.Type.FLOAT, false, new UniformValue.Float1(1)),
        new UniformSpec("unusedOptional", UniformValue.Type.FLOAT, true, null));
    private static final ProgramDefinition COLOR = new ProgramDefinition("fixture-color", VERTEX, FRAGMENT, COLOR_UNIFORMS);
    private static final Map<String, UniformValue> RED = color(1, 0, 0);
    private static final Map<String, UniformValue> GREEN = color(0, 1, 0);
    private static final Map<String, UniformValue> BLUE = color(0, 0, 1);

    @Override public String name() { return "program"; }

    @Override
    public void run(Minecraft minecraft, CheckSink checks, Path output) throws Exception {
        checks.check("program_context_available", GL.getCapabilities().OpenGL30,
            "Program operations and the fixture's consumer-owned framebuffer are available");
        State original = State.capture();
        Runnable owner = () -> {
            if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Fixture requires client owner thread");
        };
        Object actualToken = GL.getCapabilities();
        var token = new AtomicReference<>(actualToken);
        ProgramContext context = open(owner, token, ProgramContext.Limits.DEFAULTS);
        Frame frame = null;
        try {
            frame = new Frame();
            Frame activeFrame = frame;
            ProgramResource a = context.createResource();
            ProgramResource b = context.createResource();
            checks.check("program_initial_publish", a.replace(1, COLOR) instanceof ProgramResource.Applied
                    && b.replace(1, COLOR) instanceof ProgramResource.Applied,
                "Two independently owned programs are created from the same immutable definition");
            var first = a.borrow().orElseThrow();
            int firstId;
            try (var ignored = first.bind(RED)) {
                firstId = currentProgram();
                triangle();
                checks.check("program_gui_pixels", frame.solid(255, 0, 0, 255),
                    "GUI-style draw uses the exported program binding and produces the expected interior pixels");
                frame.capture(output, checks, "program-gui.png");
            }
            checks.check("program_optional_uniform_absent", GL20.glGetUniformLocation(firstId, "unusedOptional") == -1,
                "Optional presence permits an inactive declaration without requiring a draw value");

            try (var ignored = first.bind(Map.of("tint", new UniformValue.Float4(1, 0, 0, 1),
                    "gain", new UniformValue.Float1(0.5f)))) {
                triangle();
                if (!frame.solid(128, 0, 0, 128)) throw new IllegalStateException("Explicit gain was not applied");
            }
            try (var ignored = first.bind(RED)) {
                triangle();
                checks.check("program_uniform_defaults", frame.solid(255, 0, 0, 255),
                    "Omitted active gain receives its declared default instead of retaining the previous draw's value");
            }
            int prior = currentProgram();
            checks.check("program_required_uniform_rejected", rejectedBinding(() -> first.bind(Map.of()))
                    && currentProgram() == prior && context.snapshot().activeBindings() == 0,
                "Missing required active input rejects before binding or pin acquisition");
            checks.check("program_uniform_type_rejected", rejectedBinding(() -> first.bind(Map.of("tint", new UniformValue.Float1(1))))
                    && currentProgram() == prior && context.snapshot().activeBindings() == 0,
                "A mismatched uniform value type rejects without changing the prior program");
            try {
                try (var ignored = first.bind(RED)) { throw new ExpectedDrawFailure(); }
            } catch (ExpectedDrawFailure expected) {
                checks.check("program_callback_exception_restores", currentProgram() == prior && context.snapshot().activeBindings() == 0,
                    "Exceptional consumer draw exit restores the prior program and releases the pin");
            }

            long appliedGeneration = a.snapshot().appliedGeneration();
            var compile = a.replace(2, new ProgramDefinition("fixture-malformed", VERTEX,
                "#version 120\nvoid main() { not valid shader syntax; }", COLOR_UNIFORMS));
            checks.check("program_compile_failure_retains", compile instanceof ProgramResource.Failed failure
                    && failure.stage() == ProgramResource.Stage.FRAGMENT
                    && a.snapshot().appliedGeneration() == appliedGeneration && GL20.glIsProgram(firstId),
                "Actual shader compiler failure leaves the prior successfully applied program available");
            var link = a.replace(3, new ProgramDefinition("fixture-link-mismatch", """
                #version 120
                varying vec2 bridge;
                void main() { bridge = gl_Vertex.xy; gl_Position = gl_Vertex; }
                """, """
                #version 120
                varying vec3 bridge;
                void main() { gl_FragColor = vec4(bridge, 1.0); }
                """, List.of()));
            checks.check("program_link_failure_retains", link instanceof ProgramResource.Failed failure
                    && failure.stage() == ProgramResource.Stage.LINK
                    && a.snapshot().appliedGeneration() == appliedGeneration && GL20.glIsProgram(firstId),
                "A consumed varying-type mismatch reaches native link failure without replacing the applied generation");
            var layout = a.replace(4, new ProgramDefinition("fixture-undeclared-uniform", VERTEX, FRAGMENT, List.of()));
            checks.check("program_uniform_layout_failure_retains", layout instanceof ProgramResource.Failed failure
                    && failure.stage() == ProgramResource.Stage.UNIFORMS
                    && a.snapshot().appliedGeneration() == appliedGeneration,
                "An undeclared active uniform rejects a linked replacement and retains the current generation");
            checks.check("program_requested_applied_generations", a.snapshot().requestedRevision() == 4
                    && a.snapshot().appliedRevision() == 1 && a.snapshot().appliedGeneration() == appliedGeneration,
                "Failed requested revisions remain distinct from the successfully applied revision and generation");
            checks.check("program_failure_intermediates_released", context.snapshot().createdShaders() == context.snapshot().deletedShaders()
                    && context.snapshot().nativeObjects() == 2 && context.snapshot().pendingRetirements() == 0,
                "Compilation/link/layout failures leave only the two applied programs and no retained shader intermediates");

            try (var outer = first.bind(RED)) {
                try (var inner = b.borrow().orElseThrow().bind(GREEN)) {
                    var replacement = a.replace(5, new ProgramDefinition("fixture-reload", VERTEX, REPLACEMENT_FRAGMENT, COLOR_UNIFORMS));
                    if (!(replacement instanceof ProgramResource.Applied)) throw new IllegalStateException("Reload staging failed");
                    context.drainRetirements();
                    if (!GL20.glIsProgram(firstId) || first.state() != ProgramResource.GenerationState.RETIRING) {
                        throw new IllegalStateException("Pinned old generation retired before its scope ended");
                    }
                }
                triangle();
                checks.check("program_nested_reload_restores_pin", currentProgram() == firstId && frame.solid(255, 0, 0, 255),
                    "Exiting nested B restores still-pinned retiring A, including its old uniform inputs");
            }
            context.drainRetirements();
            checks.check("program_stale_borrow_rejected", !GL20.glIsProgram(firstId)
                    && first.state() == ProgramResource.GenerationState.DELETED && rejectedBinding(() -> first.bind(RED)),
                "Retired A is deleted after its last scope and cannot be reacquired through an unpinned old borrower");
            var second = a.borrow().orElseThrow();
            int secondId;
            try (var outer = second.bind(RED)) {
                secondId = currentProgram();
                triangle();
                checks.check("program_replacement_pixels", frame.solid(0, 0, 255, 255),
                    "Published raw-source replacement changes output while preserving the caller's uniform contract");
                frame.capture(output, checks, "program-replacement.png");
                try (var inner = b.borrow().orElseThrow().bind(GREEN)) {
                    a.close();
                    context.drainRetirements();
                    if (!GL20.glIsProgram(secondId) || a.borrow().isPresent()) throw new IllegalStateException("Close violated active-pin lifetime");
                }
                triangle();
                checks.check("program_nested_close_restores_pin", currentProgram() == secondId && frame.solid(0, 0, 255, 255),
                    "Nested exit may restore closed A while its outer scope retains the generation pin");
            }
            context.drainRetirements();
            checks.check("program_closed_acquisition_rejected", a.borrow().isEmpty()
                    && rejectedBinding(() -> second.bind(RED)) && !GL20.glIsProgram(secondId),
                "Logical close rejects new acquisitions; drain deletes the program after the active scope exits");

            var bBorrow = b.borrow().orElseThrow();
            try (var outer = bBorrow.bind(RED)) {
                try (var inner = bBorrow.bind(GREEN)) {
                    triangle();
                    if (!frame.solid(0, 255, 0, 255)) throw new IllegalStateException("Inner values were not applied");
                }
                triangle();
                checks.check("program_nested_uniform_restore", frame.solid(255, 0, 0, 255),
                    "Nested use of the same linked program restores outer uniform values, not only its numeric binding");
            }

            ProgramContext foreign = open(owner, token, ProgramContext.Limits.DEFAULTS);
            try {
                var foreignResource = foreign.createResource();
                if (!(foreignResource.replace(1, COLOR) instanceof ProgramResource.Applied)) throw new IllegalStateException("Foreign host program failed");
                int foreignId;
                try (var borrowedPrior = foreignResource.borrow().orElseThrow().bind(BLUE)) {
                    foreignId = currentProgram();
                    try (var ignored = bBorrow.bind(RED)) { triangle(); }
                    triangle();
                    checks.check("program_borrowed_prior_binding", currentProgram() == foreignId && frame.solid(0, 0, 255, 255),
                        "Binding restores a separate host-owned prior program whose lifetime the host keeps valid");
                }
                foreignResource.close();
                foreign.drainRetirements();
                if (GL20.glIsProgram(foreignId)) throw new IllegalStateException("Foreign fixture cleanup failed");
            } finally {
                foreign.close();
                foreign.drainRetirements();
            }

            var beforeWrongThread = context.snapshot();
            var threadFailure = new AtomicReference<Throwable>();
            Thread wrongThread = Thread.ofPlatform().name("orthlib-program-wrong-thread").start(() -> {
                try { b.replace(2, COLOR); }
                catch (Throwable failure) { threadFailure.set(failure); }
            });
            wrongThread.join(5000);
            checks.check("program_wrong_thread_rejected", !wrongThread.isAlive()
                    && threadFailure.get() instanceof IllegalStateException
                    && context.snapshot().equals(beforeWrongThread),
                "A foreign thread is rejected before GL access, allocation or resource ownership changes");
            token.set(new Object());
            boolean wrongContext;
            try { wrongContext = rejected(() -> b.replace(2, COLOR)); }
            finally { token.set(actualToken); }
            checks.check("program_wrong_context_rejected", wrongContext && context.snapshot().equals(beforeWrongThread),
                "A changed host lifetime token rejects mutation before allocation; the real Minecraft context is untouched");

            var imageResource = context.createResource();
            var imageDefinition = new ProgramDefinition("fixture-full-image", VERTEX, """
                #version 120
                varying vec2 imageUv;
                uniform sampler2D sourceTexture;
                uniform vec4 tint;
                void main() { gl_FragColor = texture2D(sourceTexture, imageUv) * tint; }
                """, List.of(new UniformSpec("sourceTexture", UniformValue.Type.SAMPLER_2D, false, new UniformValue.Sampler2D(0)),
                    new UniformSpec("tint", UniformValue.Type.VEC4, false, new UniformValue.Float4(1, 1, 1, 1))));
            if (!(imageResource.replace(1, imageDefinition) instanceof ProgramResource.Applied)) throw new IllegalStateException("Full-image program failed");
            frame.bindSource();
            int borrowedFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            State beforeImage = State.capture();
            try (var ignored = imageResource.borrow().orElseThrow().bind(Map.of())) {
                triangle();
                checks.check("program_full_image_pixels", frame.solid(32, 160, 224, 255),
                    "A second exported workflow samples a caller-owned texture into a borrowed framebuffer");
                frame.capture(output, checks, "program-full-image.png");
            }
            imageResource.close();
            context.drainRetirements();
            checks.check("program_borrowed_framebuffer_preserved", State.capture().equals(beforeImage)
                    && GL30.glIsFramebuffer(borrowedFramebuffer) && activeFrame.ownedTexturesAlive(),
                "Closing program resources leaves the borrowed framebuffer, textures and other documented host state intact");

            uniformKinds(context, frame, checks);
            limitedContext(owner, token, checks);
            b.close();
            context.close();
            context.drainRetirements();
            var drained = context.snapshot();
            checks.check("program_retirement_drain", drained.nativeObjects() == 0 && drained.pendingRetirements() == 0
                    && drained.activeBindings() == 0 && drained.resources() == 0
                    && drained.createdPrograms() == drained.deletedPrograms()
                    && drained.createdShaders() == drained.deletedShaders() && drained.abandonedObjects() == 0,
                "All normally retired program and shader objects have terminal deletion attempts after scope exit and drain");
            a.close();
            b.close();
            context.close();
            context.drainRetirements();
            checks.check("program_repeat_close_idempotent", context.snapshot().equals(drained),
                "Repeated close and empty drains neither reacquire ownership nor repeat deletion");
            checks.observed("lifecycle", drained);
            contextLoss(owner, token, checks);
        } finally {
            try {
                context.close();
                context.drainRetirements();
            } finally {
                try { if (frame != null) frame.close(); }
                finally { original.restore(); }
            }
        }
        checks.check("program_native_state_restored", State.capture().equals(original),
            "The verification host restores all GL state it changed, including independent read/draw framebuffers");
        checks.check("program_no_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR,
            "Successful and failed shader workflows leave no OpenGL error in the fixture's final state");
        checks.observed("contextLossScope", "Explicit host lifetime notification with separate fixture cleanup; no actual Minecraft context destruction/recreation");
    }

    private static void uniformKinds(ProgramContext context, Frame frame, CheckSink checks) {
        var definition = new ProgramDefinition("fixture-uniform-kinds", VERTEX, """
            #version 120
            uniform bool enabled;
            uniform int selector;
            uniform vec2 scaleAndBias;
            uniform vec3 rgb;
            uniform mat4 colorMatrix;
            void main() {
                gl_FragColor = enabled && selector == 7
                    ? colorMatrix * vec4(rgb * scaleAndBias.x + vec3(scaleAndBias.y), 1.0)
                    : vec4(1.0, 0.0, 1.0, 1.0);
            }
            """, List.of(
                new UniformSpec("enabled", UniformValue.Type.BOOL, false, null),
                new UniformSpec("selector", UniformValue.Type.INT, false, null),
                new UniformSpec("scaleAndBias", UniformValue.Type.VEC2, false, null),
                new UniformSpec("rgb", UniformValue.Type.VEC3, false, null),
                new UniformSpec("colorMatrix", UniformValue.Type.MAT4, false, null)));
        var values = Map.<String, UniformValue>of(
            "enabled", new UniformValue.Bool(true),
            "selector", new UniformValue.Int1(7),
            "scaleAndBias", new UniformValue.Float2(1, 0),
            "rgb", new UniformValue.Float3(0.25f, 0.5f, 0.75f),
            "colorMatrix", new UniformValue.Matrix4(List.of(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f, 0.25f, 0f, 0f, 1f)));
        var resource = context.createResource();
        try {
            if (!(resource.replace(1, definition) instanceof ProgramResource.Applied)) throw new IllegalStateException("Uniform-kind program failed");
            var borrow = resource.borrow().orElseThrow();
            boolean selected;
            try (var ignored = borrow.bind(values)) {
                triangle();
                selected = frame.solid(128, 128, 191, 255);
            }
            var disabled = new java.util.HashMap<>(values);
            disabled.put("enabled", new UniformValue.Bool(false));
            try (var ignored = borrow.bind(disabled)) {
                triangle();
                checks.check("program_uniform_types", selected && frame.solid(255, 0, 255, 255),
                    "Boolean, integer, vec2, vec3 and column-major matrix uploads reach real GLSL uniforms with defined output");
            }
        } finally {
            resource.close();
            context.drainRetirements();
        }
    }

    private static void limitedContext(Runnable owner, AtomicReference<Object> token, CheckSink checks) {
        var limited = open(owner, token, new ProgramContext.Limits(1, 3, 1, 4, 4096, 4, 256));
        try {
            var resource = limited.createResource();
            boolean rejectedResource = rejected(limited::createResource);
            if (!(resource.replace(1, COLOR) instanceof ProgramResource.Applied)) throw new IllegalStateException("Limited initial program failed");
            var old = limited.snapshot();
            var result = resource.replace(2, COLOR);
            checks.check("program_bounded_admission", rejectedResource && result instanceof ProgramResource.Failed failure
                    && failure.stage() == ProgramResource.Stage.ADMISSION
                    && limited.snapshot().createdPrograms() == old.createdPrograms()
                    && limited.snapshot().createdShaders() == old.createdShaders(),
                "Resource and retained-object budgets reject before additional native allocation");
            resource.close();
            limited.drainRetirements();
        } finally {
            limited.close();
            limited.drainRetirements();
        }
    }

    private static void contextLoss(Runnable owner, AtomicReference<Object> token, CheckSink checks) {
        ProgramContext lost = open(owner, token, ProgramContext.Limits.DEFAULTS);
        int abandonedId = 0;
        try {
            var resource = lost.createResource();
            if (!(resource.replace(1, COLOR) instanceof ProgramResource.Applied)) throw new IllegalStateException("Context-loss fixture failed");
            var borrow = resource.borrow().orElseThrow();
            try (var ignored = borrow.bind(RED)) { abandonedId = currentProgram(); }
            long deletions = lost.snapshot().deletionAttempts();
            lost.contextLost();
            var snapshot = lost.snapshot();
            checks.check("program_context_loss_abandons", snapshot.contextLost() && snapshot.closed()
                    && snapshot.nativeObjects() == 0 && snapshot.pendingRetirements() == 0
                    && snapshot.abandonedObjects() == 1 && snapshot.deletionAttempts() == deletions
                    && borrow.state() == ProgramResource.GenerationState.ABANDONED && GL20.glIsProgram(abandonedId),
                "Explicit host loss notification abandons ownership without native deletion; the simulated live driver object remains host-cleanable");
            checks.check("program_context_loss_rejects", rejectedBinding(() -> borrow.bind(RED)) && rejected(lost::createResource),
                "An abandoned service cannot bind old objects or open resources for another context lifetime");
            checks.observed("abandonment", snapshot);
        } finally {
            // The actual Minecraft context was never destroyed in this simulation.
            // This fixture is the host and separately deletes its known abandoned ID.
            if (abandonedId != 0 && GL20.glIsProgram(abandonedId)) GL20.glDeleteProgram(abandonedId);
            if (!lost.snapshot().contextLost()) { lost.close(); lost.drainRetirements(); }
        }
    }

    private static ProgramContext open(Runnable owner, AtomicReference<Object> token, ProgramContext.Limits limits) {
        return switch (ProgramContext.open(owner, token::get, limits)) {
            case ProgramContext.Opened opened -> opened.context();
            case ProgramContext.Unavailable unavailable -> throw new IllegalStateException(unavailable.reason());
        };
    }

    private static int currentProgram() { return GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM); }
    private static Map<String, UniformValue> color(float r, float g, float b) {
        return Map.of("tint", new UniformValue.Float4(r, g, b, 1));
    }
    private static boolean rejected(Runnable action) {
        try { action.run(); return false; }
        catch (IllegalStateException | IllegalArgumentException expected) { return true; }
    }
    private static boolean rejectedBinding(Supplier<ProgramContext.Binding> action) {
        ProgramContext.Binding unexpected;
        try { unexpected = action.get(); }
        catch (IllegalStateException | IllegalArgumentException expected) { return true; }
        unexpected.close();
        return false;
    }
    private static final class ExpectedDrawFailure extends RuntimeException { }

    private static void triangle() {
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glBegin(GL11.GL_TRIANGLES);
        GL11.glVertex2f(-1, -1);
        GL11.glVertex2f(3, -1);
        GL11.glVertex2f(-1, 3);
        GL11.glEnd();
    }

    /** The consumer, not ProgramResource, owns these images and framebuffer. */
    private static final class Frame implements AutoCloseable {
        private int framebuffer;
        private int colorTexture;
        private int sourceTexture;

        Frame() {
            try {
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                for (int property : State.PACKING) GL11.glPixelStorei(property,
                    property == GL11.GL_PACK_ALIGNMENT || property == GL11.GL_UNPACK_ALIGNMENT ? 1 : 0);
                GL13.glActiveTexture(GL13.GL_TEXTURE0);
                framebuffer = GL30.glGenFramebuffers();
                colorTexture = GL11.glGenTextures();
                sourceTexture = GL11.glGenTextures();
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, colorTexture);
                textureParameters();
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colorTexture, 0);
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    throw new IllegalStateException("Consumer-owned framebuffer incomplete");
                }
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, sourceTexture);
                textureParameters();
                try (var stack = MemoryStack.stackPush()) {
                    var rgba = stack.malloc(16);
                    for (int i = 0; i < 4; i++) rgba.put((byte) 32).put((byte) 160).put((byte) 224).put((byte) 255);
                    rgba.flip();
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 2, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
                }
                GL11.glViewport(0, 0, SIZE, SIZE);
                GL11.glClearColor(0, 0, 0, 0);
                GL11.glColorMask(true, true, true, true);
                for (int capability : State.ENABLES) GL11.glDisable(capability);
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        private static void textureParameters() {
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        }

        void bindSource() { GL13.glActiveTexture(GL13.GL_TEXTURE0); GL11.glBindTexture(GL11.GL_TEXTURE_2D, sourceTexture); }
        boolean ownedTexturesAlive() { return GL11.glIsTexture(colorTexture) && GL11.glIsTexture(sourceTexture); }

        boolean solid(int r, int g, int b, int a) {
            try (var stack = MemoryStack.stackPush()) {
                var pixels = stack.malloc(SIZE * SIZE * 4);
                GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                int[] expected = {r, g, b, a};
                for (int y = 8; y < SIZE - 8; y++) {
                    for (int x = 8; x < SIZE - 8; x++) {
                        int offset = (y * SIZE + x) * 4;
                        for (int channel = 0; channel < 4; channel++) {
                            if (Math.abs(Byte.toUnsignedInt(pixels.get(offset + channel)) - expected[channel]) > 1) return false;
                        }
                    }
                }
                return true;
            }
        }

        void capture(Path output, CheckSink checks, String name) throws IOException {
            var image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
            try (var stack = MemoryStack.stackPush()) {
                var pixels = stack.malloc(SIZE * SIZE * 4);
                GL11.glReadPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                    int offset = (y * SIZE + x) * 4;
                    int argb = Byte.toUnsignedInt(pixels.get(offset + 3)) << 24
                        | Byte.toUnsignedInt(pixels.get(offset)) << 16
                        | Byte.toUnsignedInt(pixels.get(offset + 1)) << 8
                        | Byte.toUnsignedInt(pixels.get(offset + 2));
                    image.setRGB(x, SIZE - y - 1, argb);
                }
                Path file = output.resolve("screenshots").resolve(name);
                Files.createDirectories(file.getParent());
                if (!ImageIO.write(image, "png", file.toFile())) throw new IOException("PNG encoder unavailable");
                checks.screenshot("screenshots/" + name);
            } finally { image.flush(); }
        }

        @Override public void close() {
            if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
            if (colorTexture != 0) GL11.glDeleteTextures(colorTexture);
            if (sourceTexture != 0) GL11.glDeleteTextures(sourceTexture);
            framebuffer = colorTexture = sourceTexture = 0;
        }
    }

    /** Exact fixture state; only the program binding is a ProgramResource restoration promise. */
    private record State(int program, int readFramebuffer, int drawFramebuffer, int activeTexture, int texture0,
                         int packBuffer, int unpackBuffer, List<Integer> viewport, List<Float> clear,
                         List<Boolean> mask, List<Boolean> enabled, List<Integer> packing) {
        private static final int[] ENABLES = {GL11.GL_BLEND, GL11.GL_DEPTH_TEST, GL11.GL_STENCIL_TEST,
            GL11.GL_SCISSOR_TEST, GL11.GL_CULL_FACE, GL11.GL_DITHER, GL11.GL_ALPHA_TEST, GL30.GL_FRAMEBUFFER_SRGB};
        private static final int[] PACKING = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_PIXELS,
            GL11.GL_PACK_SKIP_ROWS, GL11.GL_UNPACK_ALIGNMENT, GL11.GL_UNPACK_ROW_LENGTH,
            GL11.GL_UNPACK_SKIP_PIXELS, GL11.GL_UNPACK_SKIP_ROWS};

        static State capture() {
            int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            int texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL13.glActiveTexture(active);
            int[] viewport = new int[4];
            float[] clear = new float[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
            var mask = new ArrayList<Boolean>(4);
            try (var stack = MemoryStack.stackPush()) {
                var bytes = stack.malloc(4);
                GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, bytes);
                for (int i = 0; i < 4; i++) mask.add(bytes.get(i) != 0);
            }
            var enabled = new ArrayList<Boolean>(ENABLES.length);
            for (int value : ENABLES) enabled.add(GL11.glIsEnabled(value));
            var packing = new ArrayList<Integer>(PACKING.length);
            for (int value : PACKING) packing.add(GL11.glGetInteger(value));
            return new State(currentProgram(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),
                GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING), active, texture,
                GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING),
                Arrays.stream(viewport).boxed().toList(), List.of(clear[0], clear[1], clear[2], clear[3]),
                List.copyOf(mask), List.copyOf(enabled), List.copyOf(packing));
        }

        void restore() {
            GL20.glUseProgram(program);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
            for (int i = 0; i < PACKING.length; i++) GL11.glPixelStorei(PACKING[i], packing.get(i));
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture0);
            GL13.glActiveTexture(activeTexture);
            GL11.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
            GL11.glClearColor(clear.get(0), clear.get(1), clear.get(2), clear.get(3));
            GL11.glColorMask(mask.get(0), mask.get(1), mask.get(2), mask.get(3));
            for (int i = 0; i < ENABLES.length; i++) {
                if (enabled.get(i)) GL11.glEnable(ENABLES[i]); else GL11.glDisable(ENABLES[i]);
            }
        }
    }
}
