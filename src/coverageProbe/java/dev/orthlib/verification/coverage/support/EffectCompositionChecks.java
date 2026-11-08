package dev.orthlib.verification.coverage.support;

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
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Independently specified consumer graphs, not reproductions of donor bloom algorithms. */
final class EffectCompositionChecks {
    private static final String VERTEX = """
        #version 120
        varying vec2 imageUv;
        void main() { gl_Position = gl_Vertex; imageUv = (gl_Vertex.xy + vec2(1.0)) * 0.5; }
        """;
    private static final String BLUR = """
        #version 120
        varying vec2 imageUv;
        uniform sampler2D sourceImage;
        uniform vec2 stepUv;
        void main() {
            gl_FragColor = texture2D(sourceImage, imageUv - stepUv) * 0.25
                + texture2D(sourceImage, imageUv) * 0.5
                + texture2D(sourceImage, imageUv + stepUv) * 0.25;
        }
        """;
    private static final String THRESHOLD = """
        #version 120
        varying vec2 imageUv;
        uniform sampler2D sourceImage;
        uniform float threshold;
        void main() { gl_FragColor = vec4(max(texture2D(sourceImage, imageUv).rgb - vec3(threshold), vec3(0.0)), 1.0); }
        """;
    private static final String COMBINE = """
        #version 120
        varying vec2 imageUv;
        uniform sampler2D backgroundImage;
        uniform sampler2D bloomImage;
        uniform float strength;
        void main() { gl_FragColor = vec4(texture2D(backgroundImage, imageUv).rgb + texture2D(bloomImage, imageUv).rgb * strength, 1.0); }
        """;
    private static final ProgramDefinition BLUR_DEFINITION = definition("coverage-separable-three-tap", BLUR,
        uniform("sourceImage", UniformValue.Type.SAMPLER_2D), uniform("stepUv", UniformValue.Type.VEC2));
    private static final ProgramDefinition THRESHOLD_DEFINITION = definition("coverage-positive-threshold", THRESHOLD,
        uniform("sourceImage", UniformValue.Type.SAMPLER_2D), uniform("threshold", UniformValue.Type.FLOAT));
    private static final ProgramDefinition COMBINE_DEFINITION = definition("coverage-additive-bloom", COMBINE,
        uniform("backgroundImage", UniformValue.Type.SAMPLER_2D), uniform("bloomImage", UniformValue.Type.SAMPLER_2D),
        uniform("strength", UniformValue.Type.FLOAT));

    private EffectCompositionChecks() { }

    static void run(CoverageContext context) throws Exception {
        context.requireOwner();
        context.check("effects_context", GL.getCapabilities().OpenGL30, "Native program and framebuffer operations available");
        CoverageState state = new CoverageState();
        PixelStoreState pixelStore = new PixelStoreState();
        ProgramContext programs = null;
        List<Map<String, Object>> stages = new ArrayList<>();
        List<Integer> textures = new ArrayList<>(), framebuffers = new ArrayList<>();
        Map<String, Object> lifecycle = new LinkedHashMap<>();
        int packBuffer = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int unpackBuffer = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean inputsAlive = true;
        try {
            state.configure(48);
            GlStateManager.disableAlpha();
            GlStateManager.disableDepth();
            GlStateManager.depthMask(false);
            GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
            GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
            pixelStore.tightlyPacked();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            Object token = GL.getCapabilities();
            var opening = ProgramContext.open(context::requireOwner, () -> GL.getCapabilities() == token ? token : null);
            if (!(opening instanceof ProgramContext.Opened opened)) throw new IllegalStateException("R1 context unavailable");
            programs = opened.context();
            var blur = programs.createResource();
            var threshold = programs.createResource();
            var combine = programs.createResource();
            applied(blur.replace(1, BLUR_DEFINITION));
            applied(threshold.replace(1, THRESHOLD_DEFINITION));
            applied(combine.replace(1, COMBINE_DEFINITION));
            for (int round = 0; round < 2; round++) {
                int width = round == 0 ? 32 : 48, height = round == 0 ? 24 : 32;
                String label = round == 0 ? "initial" : "resized";
                int[] source = input(width, height, false), background = input(width, height, true);
                try (Targets targets = new Targets(width, height, textures, framebuffers)) {
                    targets.source.upload(source);
                    targets.background.upload(background);
                    int[] horizontal = blur(source, width, height, true);
                    draw(blur, targets.source, null, targets.temporary, blurUniforms(1f / width, 0));
                    verify(stages, label, "blur_h", targets.temporary, horizontal);
                    int[] smooth = blur(horizontal, width, height, false);
                    draw(blur, targets.temporary, null, targets.blur, blurUniforms(0, 1f / height));
                    verify(stages, label, "blur_v", targets.blur, smooth);
                    targets.blur.capture(context, "blur_" + label);
                    int[] bright = threshold(source);
                    draw(threshold, targets.source, null, targets.bright, Map.of("sourceImage", new UniformValue.Sampler2D(0),
                        "threshold", new UniformValue.Float1(128f / 255)));
                    verify(stages, label, "bloom_threshold", targets.bright, bright);
                    int[] brightH = blur(bright, width, height, true);
                    draw(blur, targets.bright, null, targets.temporary, blurUniforms(1f / width, 0));
                    verify(stages, label, "bloom_h", targets.temporary, brightH);
                    int[] brightV = blur(brightH, width, height, false);
                    draw(blur, targets.temporary, null, targets.blur, blurUniforms(0, 1f / height));
                    verify(stages, label, "bloom_v", targets.blur, brightV);
                    int[] combined = combine(background, brightV);
                    draw(combine, targets.background, targets.blur, targets.bloom, Map.of(
                        "backgroundImage", new UniformValue.Sampler2D(0), "bloomImage", new UniformValue.Sampler2D(1),
                        "strength", new UniformValue.Float1(.5f)));
                    verify(stages, label, "bloom_combine", targets.bloom, combined);
                    targets.bloom.capture(context, "bloom_" + label);
                    inputsAlive &= GL11.glIsTexture(targets.source.texture) && GL11.glIsTexture(targets.background.texture)
                        && Arrays.equals(source, targets.source.read()) && Arrays.equals(background, targets.background.read());
                    if (round == 1) {
                        long generation = blur.snapshot().appliedGeneration();
                        var rejected = blur.replace(2, new ProgramDefinition("coverage-intentional-bad-stage", VERTEX,
                            "#version 120\nvoid main() { invalid fixture program; }", List.of()));
                        context.check("effects_failure_retains", rejected instanceof ProgramResource.Failed
                            && blur.snapshot().appliedGeneration() == generation, "Failed graph-stage replacement retained the applied program");
                        lifecycle.put("generationBeforeFailure", generation);
                        lifecycle.put("generationAfterFailure", blur.snapshot().appliedGeneration());
                        lifecycle.put("requestedAfterFailure", blur.snapshot().requestedRevision());
                        int bound = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
                        try (var ignored = blur.borrow().orElseThrow().bind(blurUniforms(1f / width, 0))) {
                            throw new CompositionFailure();
                        } catch (CompositionFailure expected) { }
                        context.check("effects_callback_restore", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == bound
                            && programs.snapshot().activeBindings() == 0, "Exceptional composition callback released program binding");
                        lifecycle.put("callbackProgramBefore", bound);
                        lifecycle.put("callbackProgramAfter", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                        lifecycle.put("callbackActiveBindings", programs.snapshot().activeBindings());
                        applied(blur.replace(3, BLUR_DEFINITION));
                        draw(blur, targets.source, null, targets.temporary, blurUniforms(1f / width, 0));
                        verify(stages, label, "reload_blur_h", targets.temporary, horizontal);
                        draw(blur, targets.temporary, null, targets.blur, blurUniforms(0, 1f / height));
                        verify(stages, label, "reload_blur_v", targets.blur, smooth);
                        context.check("effects_reload", blur.snapshot().appliedGeneration() > generation,
                            "Successful R1 stage replacement produced the independently expected post-reload output");
                        lifecycle.put("generationAfterReload", blur.snapshot().appliedGeneration());
                    }
                }
            }
            context.check("effects_stage_outputs", stages.size() == 14 && stages.stream()
                .allMatch(stage -> ((Number) stage.get("maximumChannelError")).intValue() <= 2),
                "All pixels of fourteen native stage outputs matched independent integer CPU references within two channels");
            List<String> expected = List.of("blur_h", "blur_v", "bloom_threshold", "bloom_h", "bloom_v", "bloom_combine",
                "blur_h", "blur_v", "bloom_threshold", "bloom_h", "bloom_v", "bloom_combine", "reload_blur_h", "reload_blur_v");
            context.check("effects_stage_order", stages.stream().map(stage -> stage.get("stage")).toList().equals(expected),
                "Declared separable-blur and threshold-blur-combine graphs executed in exact order");
            context.check("effects_resize", ((Number) stages.get(0).get("width")).intValue() == 32
                && ((Number) stages.get(6).get("width")).intValue() == 48, "Both graph dimensions executed after owned-target recreation");
            context.check("effects_borrowed_inputs", inputsAlive, "Composition preserved borrowed source attachments and input pixels");
            programs.close();
            context.observed("effectRetirementBeforeDrain", programs.snapshot());
            var drain = programs.drainRetirements();
            var snapshot = programs.snapshot();
            long liveTextures = textures.stream().filter(GL11::glIsTexture).count();
            long liveFramebuffers = framebuffers.stream().filter(GL30::glIsFramebuffer).count();
            context.observed("effectRetirementDrain", drain);
            context.observed("effectRetirementAfterDrain", snapshot);
            context.observed("effectRetirementAttachments", Map.of("liveTextures", liveTextures, "liveFramebuffers", liveFramebuffers));
            context.check("effects_owned_retirement", snapshot.nativeObjects() == 0 && snapshot.pendingRetirements() == 0
                && snapshot.activeBindings() == 0 && snapshot.resources() == 0 && snapshot.abandonedObjects() == 0
                && snapshot.createdPrograms() == snapshot.deletedPrograms() && snapshot.createdShaders() == snapshot.deletedShaders()
                && liveTextures == 0 && liveFramebuffers == 0,
                "Owned retirement after explicit drain: programObjects=" + snapshot.nativeObjects()
                    + ", pending=" + snapshot.pendingRetirements() + ", activeBindings=" + snapshot.activeBindings()
                    + ", liveTextures=" + liveTextures + ", liveFramebuffers=" + liveFramebuffers);
            context.observed("effectStages", stages.size());
            context.observed("effectFramebufferCount", framebuffers.size());
            context.observed("effectMaxChannelError", stages.stream().mapToInt(stage -> ((Number) stage.get("maximumChannelError")).intValue()).max().orElseThrow());
            lifecycle.put("programCreated", snapshot.createdPrograms());
            lifecycle.put("programDeleted", snapshot.deletedPrograms());
            lifecycle.put("shaderCreated", snapshot.createdShaders());
            lifecycle.put("shaderDeleted", snapshot.deletedShaders());
            lifecycle.put("liveProgramObjects", snapshot.nativeObjects());
            lifecycle.put("pendingRetirements", snapshot.pendingRetirements());
            lifecycle.put("activeBindings", snapshot.activeBindings());
            lifecycle.put("createdTextures", textures.size());
            lifecycle.put("createdFramebuffers", framebuffers.size());
            lifecycle.put("liveTextures", liveTextures);
            lifecycle.put("liveFramebuffers", liveFramebuffers);
            lifecycle.put("borrowedInputsUnchanged", inputsAlive);
        } finally {
            try {
                if (programs != null) {
                    programs.close();
                    programs.drainRetirements();
                }
            } finally {
                try {
                    GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBuffer);
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuffer);
                } finally {
                    try { pixelStore.close(); } finally { state.close(); }
                }
            }
        }
        lifecycle.put("stateBefore", state.before());
        lifecycle.put("stateAfter", CoverageState.snapshot());
        lifecycle.put("packBufferBefore", packBuffer);
        lifecycle.put("packBufferAfter", GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
        lifecycle.put("unpackBufferBefore", unpackBuffer);
        lifecycle.put("unpackBufferAfter", GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
        lifecycle.put("pixelStoreBefore", pixelStore.before());
        lifecycle.put("pixelStoreAfter", PixelStoreState.snapshot());
        context.data("effect_stages", Map.of("scope", "independent separable three-tap blur and threshold-additive bloom; no donor algorithm parity",
            "channelTolerance", 2, "stages", stages, "lifecycle", lifecycle));
        context.check("effects_state_restore", state.restored() && pixelStore.restored() && packBuffer == GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING)
            && unpackBuffer == GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING), "Composition restored the registered native framebuffer, viewport and draw state");
        context.check("effects_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR, "No GL error after effect composition and cleanup");
    }

    private static void applied(ProgramResource.Replacement replacement) {
        if (!(replacement instanceof ProgramResource.Applied)) throw new IllegalStateException("Fixture stage failed: " + replacement);
    }

    private static ProgramDefinition definition(String label, String source, UniformSpec... uniforms) {
        return new ProgramDefinition(label, VERTEX, source, List.of(uniforms));
    }
    private static UniformSpec uniform(String name, UniformValue.Type type) { return new UniformSpec(name, type, false, null); }
    private static Map<String, UniformValue> blurUniforms(float x, float y) {
        return Map.of("sourceImage", new UniformValue.Sampler2D(0), "stepUv", new UniformValue.Float2(x, y));
    }

    private static void draw(ProgramResource resource, Target first, Target second, Target target, Map<String, UniformValue> values) {
        if (target.texture == first.texture || second != null && target.texture == second.texture) throw new IllegalArgumentException("Feedback target");
        target.bind();
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        GlStateManager.bindTexture(first.texture);
        if (second != null) {
            GlStateManager.setActiveTexture(GL13.GL_TEXTURE1);
            GlStateManager.bindTexture(second.texture);
        }
        GlStateManager.setActiveTexture(GL13.GL_TEXTURE0);
        try (var ignored = resource.borrow().orElseThrow().bind(values)) {
            GL11.glBegin(GL11.GL_TRIANGLES);
            GL11.glVertex2f(-1, -1); GL11.glVertex2f(3, -1); GL11.glVertex2f(-1, 3);
            GL11.glEnd();
        }
    }

    private static void verify(List<Map<String, Object>> stages, String round, String name, Target target, int[] expected) {
        int[] actual = target.read();
        int error = 0;
        for (int index = 0; index < actual.length; index++) error = Math.max(error, Math.abs(actual[index] - expected[index]));
        if (error > 2) throw new IllegalStateException("Native effect oracle mismatch " + round + "/" + name + ": " + error);
        var row = new LinkedHashMap<String, Object>();
        row.put("round", round); row.put("stage", name); row.put("width", target.width); row.put("height", target.height);
        row.put("samples", actual.length); row.put("maximumChannelError", error);
        row.put("actualHash", Arrays.hashCode(actual)); row.put("expectedHash", Arrays.hashCode(expected));
        row.put("actualRgba", actual);
        stages.add(Map.copyOf(row));
    }

    private static int[] input(int width, int height, boolean background) {
        int[] data = new int[width * height * 4];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int offset = (y * width + x) * 4;
            data[offset] = background ? 24 + x % 13 : x * 255 / (width - 1);
            data[offset + 1] = background ? 30 + y % 11 : y * 255 / (height - 1);
            data[offset + 2] = background ? 18 + (x + y) % 9 : ((x / 3 + y / 3) % 2 == 0 ? 224 : 32);
            data[offset + 3] = 255;
        }
        return data;
    }

    private static int[] blur(int[] source, int width, int height, boolean horizontal) {
        int[] result = new int[source.length];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) for (int channel = 0; channel < 4; channel++) {
            int lowX = horizontal ? Math.max(0, x - 1) : x, highX = horizontal ? Math.min(width - 1, x + 1) : x;
            int lowY = horizontal ? y : Math.max(0, y - 1), highY = horizontal ? y : Math.min(height - 1, y + 1);
            int center = (y * width + x) * 4 + channel;
            int sum = source[(lowY * width + lowX) * 4 + channel] + 2 * source[center]
                + source[(highY * width + highX) * 4 + channel];
            result[center] = (sum + 2) / 4;
        }
        return result;
    }
    private static int[] threshold(int[] source) {
        int[] result = source.clone();
        for (int index = 0; index < result.length; index++) if (index % 4 != 3) result[index] = Math.max(0, result[index] - 128);
        return result;
    }
    private static int[] combine(int[] background, int[] bloom) {
        int[] result = background.clone();
        for (int index = 0; index < result.length; index++) if (index % 4 != 3) result[index] = Math.min(255, background[index] + (bloom[index] + 1) / 2);
        return result;
    }

    private static final class Targets implements AutoCloseable {
        final Target source, background, temporary, blur, bright, bloom;
        Targets(int width, int height, List<Integer> textures, List<Integer> framebuffers) {
            List<Target> allocated = new ArrayList<>();
            try {
                for (int index = 0; index < 6; index++) allocated.add(new Target(width, height, textures, framebuffers));
                source = allocated.get(0); background = allocated.get(1); temporary = allocated.get(2);
                blur = allocated.get(3); bright = allocated.get(4); bloom = allocated.get(5);
            } catch (RuntimeException | Error failure) {
                allocated.forEach(Target::close);
                throw failure;
            }
        }
        @Override public void close() { for (Target target : List.of(source, background, temporary, blur, bright, bloom)) target.close(); }
    }

    private static final class Target implements AutoCloseable {
        final int width, height, texture, framebuffer;
        Target(int width, int height, List<Integer> textures, List<Integer> framebuffers) {
            this.width = width; this.height = height;
            texture = GL11.glGenTextures();
            textures.add(texture);
            int allocatedFramebuffer = 0;
            try {
            GlStateManager.bindTexture(texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            framebuffer = allocatedFramebuffer = GL30.glGenFramebuffers();
            framebuffers.add(framebuffer);
            bind();
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
            GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Incomplete fixture target");
            } catch (RuntimeException | Error failure) {
                if (allocatedFramebuffer != 0) GL30.glDeleteFramebuffers(allocatedFramebuffer);
                GlStateManager.deleteTexture(texture);
                throw failure;
            }
        }
        void bind() { GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer); GlStateManager.viewport(0, 0, width, height); }
        void upload(int[] data) {
            var bytes = BufferUtils.createByteBuffer(data.length);
            for (int value : data) bytes.put((byte) value);
            bytes.flip();
            GlStateManager.bindTexture(texture);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
        }
        int[] read() {
            bind();
            var bytes = BufferUtils.createByteBuffer(width * height * 4);
            GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes);
            int[] result = new int[bytes.remaining()];
            for (int index = 0; index < result.length; index++) result[index] = Byte.toUnsignedInt(bytes.get(index));
            return result;
        }
        void capture(CoverageContext context, String name) throws Exception {
            int[] data = read();
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            try {
                for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                    int offset = (y * width + x) * 4;
                    image.setRGB(x, height - y - 1, data[offset + 3] << 24 | data[offset] << 16 | data[offset + 1] << 8 | data[offset + 2]);
                }
                context.saveImage(name, image);
            } finally { image.flush(); }
        }
        @Override public void close() { GL30.glDeleteFramebuffers(framebuffer); GlStateManager.deleteTexture(texture); }
    }
    private static final class CompositionFailure extends RuntimeException { }
}
