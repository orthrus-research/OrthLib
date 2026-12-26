package dev.orthlib.storage.zstd;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Runs {@link ZstdFuzzer}. The build runs 200,000 executions on generated seeds and the committed decodecorpus
 * seeds, under a time limit that grows with the execution count, so that a decoder that never returns fails the
 * build rather than hanging it. A long local run sets
 * {@code zstd.fuzz.executions}, and may add decodecorpus seeds with {@code zstd.decodecorpus} (README.md in this
 * folder). Failing inputs and samples of stricter refusals are written to {@code build/zstd-fuzz/}.
 */
class ZstdFuzzTest {
    @Test
    void differentialMutationFuzz() throws Exception {
        long executions = Long.getLong("zstd.fuzz.executions", 200_000);
        int threads = Integer.getInteger("zstd.fuzz.threads", Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        long seed = Long.getLong("zstd.fuzz.seed", 1);
        List<ZstdFuzzer.Seed> seeds = new ArrayList<>(ZstdFuzzer.generatedSeeds());
        seeds.addAll(ZstdFuzzer.committedSeeds());
        String corpus = System.getProperty("zstd.decodecorpus");
        if (corpus != null) seeds.addAll(ZstdFuzzer.decodecorpusSeeds(Path.of(corpus), 3000));
        long start = System.nanoTime();
        ZstdFuzzer.Result result = assertTimeoutPreemptively(Duration.ofSeconds(120 + executions / 20_000),
            () -> ZstdFuzzer.run(seeds, executions, threads, seed));
        double seconds = (System.nanoTime() - start) / 1e9;
        System.out.printf("zstd fuzz: %,d seeds, %d threads, seed %d, %.1f s (%,.0f executions a second)%n%s%n",
            seeds.size(), threads, seed, seconds, result.executions.get() / seconds, result);
        ZstdFuzzer.save(result, Path.of("build", "zstd-fuzz"));
        for (ZstdFuzzer.Failure f : result.failures) System.out.println("  " + f.kind() + ": " + f.detail());
        assertEquals(0, result.failureCount.get(), "fuzz failures; see build/zstd-fuzz");
        assertEquals(executions, result.executions.get());
    }
}
