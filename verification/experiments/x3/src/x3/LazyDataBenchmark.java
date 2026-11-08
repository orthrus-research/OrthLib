package x3;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OperationsPerInvocation;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

import java.util.concurrent.TimeUnit;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class LazyDataBenchmark {
    @State(Scope.Thread)
    public static class Input {
        @Param({"EAGER", "CACHED", "LAZY"}) public Reference.Kind kind;
        @Param({"16", "4096"}) public int entries;
        public int seed;

        public Reference.Generation create() {
            int next = ++seed;
            int count = entries;
            var supplier = (java.util.function.Supplier<Reference.Table>) () -> Reference.build(count, next);
            return kind == Reference.Kind.LAZY ? new LazyGeneration(supplier) : Reference.createOrdinary(kind, supplier);
        }
    }

    @State(Scope.Thread)
    public static class Cold extends Input {
        public Reference.Generation generation;
        @Setup(Level.Invocation) public void prepare() { generation = create(); }
    }

    @State(Scope.Thread)
    public static class Hot extends Input {
        public Reference.Generation generation;
        public int cursor;
        @Setup(Level.Trial) public void prepare() { generation = create(); generation.get(); }
    }

    @Benchmark public Reference.Generation unusedGeneration(Input input) { return input.create(); }
    @Benchmark public Reference.Table generationAndFirstRead(Input input) { return input.create().get(); }
    @Benchmark public Reference.Table firstRead(Cold input) { return input.generation.get(); }
    @Benchmark public int warmRead(Hot input) { return input.generation.get().at(++input.cursor & (input.entries - 1)); }

    @Benchmark
    @OperationsPerInvocation(10)
    public long tenPercentUse(Input input, Blackhole blackhole) {
        long checksum = 0;
        for (int i = 0; i < 10; i++) {
            var generation = input.create();
            if (i == 0) checksum += generation.get().checksum();
            blackhole.consume(generation);
        }
        return checksum;
    }
}
