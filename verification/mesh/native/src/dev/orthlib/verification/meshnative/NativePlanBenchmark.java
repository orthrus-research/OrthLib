package dev.orthlib.verification.meshnative;

import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshPlan;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class NativePlanBenchmark {
    @State(Scope.Benchmark)
    public static class Shared {
        @Param({"1", "6", "256", "4096"}) public int quads;
        @Param({"1", "32"}) public int materials;
        @Param({"NATIVE_BUILDER", "DIRECT_ITEM"}) public NativePacking.Strategy strategy;
        NativeInputs inputs;
        List<BakedQuad> preparedQuads;

        @Setup(Level.Trial) public void setup() {
            inputs = new NativeInputs(quads, materials);
            Object atlas = new Object();
            Thread owner = Thread.currentThread();
            MeshPlan plan = MeshPlan.bake(inputs.definition, atlas, inputs.sprites, () -> {
                if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong preparation owner");
            });
            var model = plan.borrowModel(atlas);
            ArrayList<BakedQuad> complete = new ArrayList<>(model.getQuads(null, null, 0));
            for (EnumFacing side : EnumFacing.values()) complete.addAll(model.getQuads(null, side, 0));
            preparedQuads = List.copyOf(complete);
        }
    }

    @State(Scope.Thread)
    public static class Worker {
        MeshPlan plan;
        MeshCapture capture;
        RecordingConsumer sink;
        Runnable ownerCheck;
        Object atlas;
        int sequence;

        @Setup(Level.Trial) public void setup(Shared shared) {
            Thread owner = Thread.currentThread();
            ownerCheck = () -> { if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong worker"); };
            atlas = new Object();
            plan = MeshPlan.bake(shared.inputs.definition, atlas, shared.inputs.sprites, ownerCheck);
            MeshCapture.Identity identity = new MeshCapture.Identity(new Object(), new Object(), atlas);
            capture = new MeshCapture(identity, ownerCheck, () -> identity);
            sink = new RecordingConsumer(shared.quads);
        }
    }

    @Benchmark public NativePacking.Batch pack(Shared shared) {
        return NativePacking.pack(shared.inputs.definition, shared.inputs.sprites, shared.strategy);
    }

    @Benchmark public MeshDefinition sourceAdmission(Shared shared) { return shared.inputs.admit(); }

    @Benchmark public MeshPlan planBake(Shared shared, Worker worker) {
        return MeshPlan.bake(shared.inputs.definition, worker.atlas, shared.inputs.sprites, worker.ownerCheck);
    }

    @Benchmark public MeshPlan oneInFourRebake(Shared shared, Worker worker) {
        if ((++worker.sequence & 3) == 0) {
            Object nextAtlas = new Object();
            var sprites = (worker.sequence & 4) == 0 ? shared.inputs.sprites : shared.inputs.replacementSprites;
            MeshPlan next = MeshPlan.bake(shared.inputs.definition, nextAtlas, sprites, worker.ownerCheck);
            worker.plan.close();
            worker.plan = next; worker.atlas = nextAtlas;
        }
        return worker.plan;
    }

    @Benchmark public MeshPlan.Selection selection(Shared shared, Worker worker) { return worker.plan.select(worker.capture); }

    @Benchmark public int[] pipe(Shared shared, Worker worker) {
        worker.sink.reset();
        for (BakedQuad quad : shared.preparedQuads) quad.pipe(worker.sink);
        if (worker.sink.quadCount() != shared.quads) throw new IllegalStateException("Incomplete native pipe");
        return worker.sink.words();
    }
}
