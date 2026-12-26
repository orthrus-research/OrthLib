import dev.orthlib.api.change.*;
import dev.orthlib.api.diagnostics.*;
import dev.orthlib.api.editing.*;
import dev.orthlib.api.ownership.*;
import dev.orthlib.api.presentation.VisualJson;
import dev.orthlib.api.quantity.*;
import dev.orthlib.api.rules.*;
import dev.orthlib.api.scheduling.*;
import dev.orthlib.api.transform.*;
import dev.orthlib.api.validation.*;
import dev.orthlib.testkit.Conservation;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;

/** Executes core from the reobfuscated runtime jar without Minecraft or the standalone core jar. */
public final class RuntimeCoreProbe {
    private static int checks;
    private static void require(boolean value) { checks++; if (!value) throw new AssertionError("Runtime core check " + checks); }
    public static void main(String[] args) throws Exception {
        Path expected = Path.of(args[0]).toRealPath();
        for (Class<?> type : List.of(ChangePlan.class, StatusCapture.class, SnapshotEditSession.class,
                GuardedOwner.class, VisualJson.class, Quantity.class, RulePlan.class, WakeGate.class,
                TransformPipeline.class, DecodeBudget.class)) {
            require(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath().equals(expected));
        }
        require(VisualJson.modules(new StringReader("{\"format\":1,\"modules\":[]}")).isEmpty());
        new DecodeBudget(new DecodeLimits(1, 1, 1, 1, 1)).node(0, DecodePath.ROOT);
        var owner = new GuardedOwner("probe:runtime", () -> {});
        var seen = owner.observe(); owner.invalidate(); require(owner.match(seen) == GuardedOwner.Match.STALE_REVISION);
        var failure = StatusSnapshot.of("probe:failure");
        require(new StatusCapture(() -> {}).capture(() -> false, failure).equals(failure));
        try (var editor = SnapshotEditSession.open("probe:edit", "one", s -> s, s -> new AutoCloseable() { public void close() {} },
                (s, r) -> SnapshotEditSession.Validation.accept(), () -> {})) {
            require(editor.propose(editor.observe(), "two").disposition() == SnapshotEditSession.Disposition.ACCEPTED);
        }
        require(new ChangePlan(() -> {}, List.of(() -> false), List.of()).execute().outcome() == ChangePlan.Outcome.REJECTED);
        var remainder = new OwnedRemainder<>(() -> {}, new Quantity<>("item", 10));
        require(remainder.offer(q -> 4).lastKnown().amount() == 6);
        Conservation.requireEqual(List.of(new Quantity<>("item", 10)), List.of(new Quantity<>("item", 4), remainder.snapshot().lastKnown()));
        var gate = new WakeGate(10, () -> {});
        try (var attempt = gate.beginAttempt(0)) { attempt.complete(WakeGate.Outcome.RETRY_LATER); }
        require(!gate.isDue(9) && gate.isDue(10));
        require(RulePlan.compile(Rule.not(Rule.constant(RuleState.UNAVAILABLE))).evaluate("context").state() == RuleState.UNAVAILABLE);
        var policy = new OwnedValuePolicy<Integer>() {
            public Integer copy(Integer value) { return value; }
            public boolean isValid(Integer value) { return value >= 0; }
        };
        var pipeline = TransformPipeline.<String, Integer>of(policy, List.of(TransformStep.step("double", (context, value) -> TransformDecision.continueWith(value * 2))));
        try (var attempt = pipeline.beginAttempt("context", () -> {})) {
            require(attempt.transform(3) instanceof TransformResult.Success<Integer> success && success.value() == 6);
        }
        System.out.println("ORTHLIB_RUNTIME_CORE_OK " + checks);
    }
}
