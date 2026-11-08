package dev.orthlib.verification.mesh;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Whole-mesh CPU cost, with an output array observable by the generated JMH harness. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class MeshBenchmark {
    @State(Scope.Benchmark)
    public static class Shared {
        @Param({"DIRECT", "INTERLEAVED", "SPLIT"})
        public MeshKernel.Strategy strategy;
        @Param({"1", "6", "64", "4096"})
        public int faces;
        @Param({"1", "32"})
        public int materials;
        MeshKernel.Source first, second;
        MeshKernel.Prepared plan;
        final Object generation = new Object();

        @Setup(Level.Trial)
        public void setup() {
            first = MeshData.source(faces, materials, false);
            second = MeshData.source(faces, materials, true);
            plan = MeshKernel.prepare(first, strategy, generation);
        }
    }

    @State(Scope.Thread)
    public static class Worker {
        int[] output;
        MeshKernel.Instance first, second;
        MeshKernel.Prepared plan;
        Object generation;
        int sequence;

        @Setup(Level.Trial)
        public void setup(Shared shared) {
            output = new int[shared.first.outputWords()];
            first = MeshData.instance(shared.first.vertices(), false);
            second = MeshData.instance(shared.first.vertices(), true);
            plan = shared.plan;
            generation = shared.generation;
        }

        MeshKernel.Instance next() { return (++sequence & 1) == 0 ? first : second; }
    }

    @Benchmark
    public int[] warmEmit(Shared shared, Worker worker) {
        return MeshKernel.emit(shared.plan, worker.next(), shared.generation, worker.output);
    }

    @Benchmark
    public int[] prepareAndEmit(Shared shared, Worker worker) {
        MeshKernel.Prepared prepared = MeshKernel.prepare(shared.first, shared.strategy, shared.generation);
        return MeshKernel.emit(prepared, worker.next(), shared.generation, worker.output);
    }

    @Benchmark
    public int[] oneInFourInvalidation(Shared shared, Worker worker) {
        MeshKernel.Instance instance = worker.next();
        if ((worker.sequence & 3) == 0) {
            worker.generation = new Object();
            MeshKernel.Source source = (worker.sequence & 4) == 0 ? shared.first : shared.second;
            worker.plan = MeshKernel.prepare(source, shared.strategy, worker.generation);
        }
        return MeshKernel.emit(worker.plan, instance, worker.generation, worker.output);
    }

    @Benchmark
    public MeshKernel.Prepared prepareOnly(Shared shared) {
        return MeshKernel.prepare(shared.first, shared.strategy, shared.generation);
    }
}
