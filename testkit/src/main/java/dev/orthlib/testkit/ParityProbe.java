package dev.orthlib.testkit;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/** Runs semantic parity before exposing timing. This is a probe, not a statistical benchmark. */
public final class ParityProbe {
    private ParityProbe() {}
    public enum Status { MEASURED, REJECTED, ABORTED }
    public record Case<I>(String id, I input) {
        public Case { text(id); Objects.requireNonNull(input); }
    }
    public record Observation(String selectedIdentity, String resultDigest, List<String> lifecycle) {
        public Observation {
            text(selectedIdentity); text(resultDigest);
            if (lifecycle.size() > 256) throw new IllegalArgumentException("Lifecycle too large");
            lifecycle = List.copyOf(lifecycle); lifecycle.forEach(ParityProbe::text);
        }
    }
    public record Timing(long baselineNanos, long candidateNanos, int operationsPerLane) {}
    public record Result(Status status, String corpusDigest, String caseId, String reason, Optional<Timing> timing) {}

    /** Inputs, copies and fingerprints are consumer-defined and must remain stable and truthful. */
    public static <I> Result run(List<Case<I>> corpus, UnaryOperator<I> copy,
            Function<I, String> fingerprint, Function<I, Observation> baseline,
            Function<I, Observation> candidate, int repetitions) {
        Objects.requireNonNull(copy); Objects.requireNonNull(fingerprint);
        Objects.requireNonNull(baseline); Objects.requireNonNull(candidate);
        if (corpus.isEmpty() || corpus.size() > 10_000 || repetitions < 1 || repetitions > 1000)
            throw new IllegalArgumentException("Invalid probe size");
        corpus = List.copyOf(corpus);
        var identities = new HashSet<String>();
        for (var entry : corpus) if (!identities.add(entry.id())) throw new IllegalArgumentException("Duplicate case id");
        var digest = EvidenceHash.sha256();
        String current = "";
        String corpusDigest = "";
        try {
            var originals = new ArrayList<String>();
            for (var entry : corpus) {
                current = entry.id();
                String mark = text(fingerprint.apply(entry.input())); originals.add(mark);
                framed(digest, entry.id()); framed(digest, mark);
            }
            corpusDigest = HexFormat.of().formatHex(digest.digest());
            var expected = new ArrayList<Observation>();
            for (int i = 0; i < corpus.size(); i++) {
                var entry = corpus.get(i); current = entry.id();
                Observation a = checked(entry.input(), originals.get(i), copy, fingerprint, baseline);
                Observation b = checked(entry.input(), originals.get(i), copy, fingerprint, candidate);
                if (!a.equals(b)) return rejected(corpusDigest, current, "semantic_mismatch");
                expected.add(a);
            }
            for (int i = 0; i < corpus.size(); i++) {
                current = corpus.get(i).id();
                unchanged(corpus.get(i).input(), corpus.get(i).input(), originals.get(i), fingerprint);
            }
            long aTime = 0, bTime = 0;
            for (int round = 0; round < repetitions; round++) {
                for (int i = 0; i < corpus.size(); i++) {
                    var entry = corpus.get(i); current = entry.id();
                    // Only evaluator execution is timed; ownership and comparisons remain outside.
                    I a = owned(entry.input(), originals.get(i), copy, fingerprint);
                    long start = System.nanoTime(); Observation av = Objects.requireNonNull(baseline.apply(a));
                    aTime = Math.addExact(aTime, System.nanoTime() - start);
                    unchanged(a, entry.input(), originals.get(i), fingerprint);
                    I b = owned(entry.input(), originals.get(i), copy, fingerprint);
                    start = System.nanoTime(); Observation bv = Objects.requireNonNull(candidate.apply(b));
                    bTime = Math.addExact(bTime, System.nanoTime() - start);
                    unchanged(b, entry.input(), originals.get(i), fingerprint);
                    if (!expected.get(i).equals(av) || !av.equals(bv)) return rejected(corpusDigest, current, "measurement_drift");
                }
            }
            for (int i = 0; i < corpus.size(); i++) {
                current = corpus.get(i).id();
                unchanged(corpus.get(i).input(), corpus.get(i).input(), originals.get(i), fingerprint);
            }
            return new Result(Status.MEASURED, corpusDigest, "", "", Optional.of(new Timing(aTime, bTime, corpus.size() * repetitions)));
        } catch (InputChanged rejected) {
            return rejected(corpusDigest, current, "input_changed");
        } catch (RuntimeException aborted) {
            return new Result(Status.ABORTED, corpusDigest, current, "callback_or_measurement_failure", Optional.empty());
        }
    }
    private static <I> I owned(I input, String expected, UnaryOperator<I> copy, Function<I, String> fingerprint) {
        I result = Objects.requireNonNull(copy.apply(input));
        unchanged(result, input, expected, fingerprint); return result;
    }
    private static <I> Observation checked(I input, String expected, UnaryOperator<I> copy,
            Function<I, String> fingerprint, Function<I, Observation> evaluator) {
        I owned = owned(input, expected, copy, fingerprint);
        Observation value = Objects.requireNonNull(evaluator.apply(owned));
        unchanged(owned, input, expected, fingerprint); return value;
    }
    private static <I> void unchanged(I owned, I original, String expected, Function<I, String> fingerprint) {
        if (!expected.equals(fingerprint.apply(owned)) || !expected.equals(fingerprint.apply(original))) throw new InputChanged();
    }
    private static final class InputChanged extends RuntimeException {}
    private static Result rejected(String corpus, String id, String why) {
        return new Result(Status.REJECTED, corpus, id, why, Optional.empty());
    }
    private static String text(String value) {
        Objects.requireNonNull(value);
        if (value.length() > 4096) throw new IllegalArgumentException("Probe text too long");
        return value;
    }
    private static void framed(java.security.MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array()); digest.update(bytes);
    }
}
