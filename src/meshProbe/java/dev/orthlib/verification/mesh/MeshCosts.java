package dev.orthlib.verification.mesh;

import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.client.mesh.MeshPlan;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bounded observations of this correctness scene; no benchmark or GPU-time claim. */
final class MeshCosts {
    static final long LIMIT_NANOS = 300_000_000_000L;
    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    private static final long ORIGIN = System.nanoTime();
    private static final List<Map<String, Object>> BAKES = new ArrayList<>(2); // owner only

    private MeshCosts() { }

    static long now() { return System.nanoTime() - ORIGIN; }

    static Span start() {
        if (!CPU.isCurrentThreadCpuTimeSupported() || !CPU.isThreadCpuTimeEnabled()) {
            throw new IllegalStateException("Enabled platform-thread CPU timing is required for native cost observations");
        }
        return new Span(Thread.currentThread().threadId(), CPU.getCurrentThreadCpuTime(), System.nanoTime());
    }

    record Span(long thread, long cpu, long wall) {
        Map<String, Object> end() {
            long wallElapsed = System.nanoTime() - wall;
            long cpuElapsed = CPU.getCurrentThreadCpuTime() - cpu;
            if (thread != Thread.currentThread().threadId() || wallElapsed < 0 || cpuElapsed < 0
                    || wallElapsed > LIMIT_NANOS || cpuElapsed > LIMIT_NANOS) {
                throw new IllegalStateException("Native phase timing escaped its thread or bound");
            }
            return Map.of("wallNanos", wallElapsed, "cpuNanos", cpuElapsed);
        }
    }

    static MeshPlan bake(String component, MeshDefinition source, Object atlas,
                         Map<String, TextureAtlasSprite> sprites, int quads, List<Map<String, Object>> samples) {
        Span timing = start();
        MeshPlan plan = MeshPlan.bake(source, atlas, sprites, MeshModels::owner);
        Map<String, Object> duration = timing.end();
        samples.add(Map.of("component", component, "quads", quads,
            "packedPayloadBytes", quads * 112, "duration", duration));
        return plan;
    }

    static void baked(long generation, Map<String, Object> setup, List<Map<String, Object>> plans) {
        if (BAKES.size() >= 2 || plans.size() != 3) throw new IllegalStateException("Unexpected cost bake inventory");
        BAKES.add(Map.of("atlasGeneration", generation, "phase", generation == 1 ? "initial-observed-bake" : "reload-bake",
            "thread", Thread.currentThread().threadId(), "setup", setup, "plans", List.copyOf(plans)));
    }

    static Map<String, Object> observation(List<ObservedMeshChunk.Attempt> attempts) {
        var result = new LinkedHashMap<String, Object>();
        result.put("schema", 1);
        result.put("clock", "System.nanoTime-relative-nanoseconds");
        result.put("cpuClock", "ThreadMXBean.currentThreadCpuTime");
        result.put("cpuTimingEnabled", CPU.isThreadCpuTimeEnabled());
        result.put("bakes", List.copyOf(BAKES));
        result.put("attempts", attempts.stream().map(ObservedMeshChunk.Attempt::costObservation).toList());
        return result;
    }

    static boolean complete(List<ObservedMeshChunk.Attempt> attempts) {
        return BAKES.size() == 2 && attempts.size() == 7 && attempts.stream().allMatch(attempt ->
            attempt.rebuildCost != null && attempt.workerReturnedAt >= attempt.rebuildFinishedAt
                && attempt.directCosts.size() == (attempt.id == 1 ? 5 : attempt.hold || attempt.id == 6 ? 2 : 1)
                && attempt.nativeBuffers.size() == 4
                && (attempt.published == (attempt.publicationCost != null)));
    }
}
