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
import dev.orthlib.minecraft.nbt.*;
import dev.orthlib.testkit.*;
import net.minecraft.nbt.NBTTagCompound;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** External consumer, compiled only against exported jars and their declared dependencies. */
public final class ContractConsumerProbe {
    private static int checks;
    private static void require(boolean condition) {
        checks++;
        if (!condition) throw new AssertionError("Consumer contract check " + checks);
    }
    private static final class Resource implements AutoCloseable {
        boolean closed;
        public void close() { if (closed) throw new AssertionError("double close"); closed = true; }
    }
    public static void main(String[] args) throws Exception {
        require(VisualJson.modules(new StringReader("{\"format\":1,\"modules\":[]}")).isEmpty());
        var limits = new DecodeLimits(2, 5, 20, 10, 3);
        var budget = new DecodeBudget(limits);
        budget.node(0, DecodePath.ROOT);
        try (var reader = new BoundedReader(new StringReader("abc"), budget)) {
            require(reader.skip(3) == 3 && reader.read() == -1);
        }
        NBTTagCompound nativeData = new NBTTagCompound(); nativeData.setInteger("version", 1); nativeData.setLong("amount", 17);
        var decoded = NbtDecoder.<Long>decodeVersioned(nativeData, NbtLimits.DEFAULT, "version", Map.of(1, node -> node.field("amount").longValue()));
        require(decoded instanceof DecodeResult.Success<Long> success && success.value() == 17);
        nativeData.setByte("version", (byte) 1);
        require(NbtDecoder.decodeVersioned(nativeData, NbtLimits.DEFAULT, "version", Map.of(1, node -> node)) instanceof DecodeResult.Rejected<?>);

        var owner = new GuardedOwner("probe:inventory", () -> {}); var seen = owner.observe();
        require(owner.execute(seen, () -> true, () -> {}) == GuardedOwner.ActionOutcome.APPLIED);
        require(owner.match(seen) == GuardedOwner.Match.STALE_REVISION); owner.close();
        var capture = new StatusCapture(() -> {}); var failure = StatusSnapshot.of("probe:blocked");
        require(capture.capture(() -> { capture.record(failure); return false; }, StatusSnapshot.of("probe:fallback")).equals(failure));
        try (var editor = SnapshotEditSession.open("probe:editor", "original", value -> value,
                value -> new Resource(), (value, resource) -> value.isEmpty()
                        ? SnapshotEditSession.Validation.reject(failure) : SnapshotEditSession.Validation.accept(), () -> {})) {
            var original = editor.observe();
            require(editor.propose(original, "").disposition() == SnapshotEditSession.Disposition.REJECTED);
            require(editor.observe().equals(original));
            require(editor.propose(original, "updated").disposition() == SnapshotEditSession.Disposition.ACCEPTED);
            require(editor.reset(editor.observe()).disposition() == SnapshotEditSession.Disposition.ACCEPTED);
            require(editor.snapshot().equals("original"));
        }
        int[] value = {0};
        var change = new PreparedChange() {
            public boolean isCurrent() { return value[0] == 0; }
            public void apply() { value[0] = 1; }
            public void rollback() { value[0] = 0; }
        };
        require(new ChangePlan(() -> {}, List.of(() -> true), List.of(change)).execute().outcome() == ChangePlan.Outcome.APPLIED);
        var quantity = new OwnedRemainder<>(() -> {}, new Quantity<>("probe:fluid", 12));
        require(quantity.offer(q -> 5).lastKnown().amount() == 7);
        Conservation.requireEqual(List.of(new Quantity<>("probe:fluid", 12)), List.of(quantity.snapshot().lastKnown(), new Quantity<>("probe:fluid", 5)));
        var wake = new WakeGate(10, () -> {});
        try (var attempt = wake.beginAttempt(0)) { wake.requestWake(); attempt.complete(WakeGate.Outcome.RETRY_LATER); }
        require(wake.isDue(1));
        Rule<String> rule = Rule.any(List.of(Rule.leaf("missing", context -> RuleState.UNAVAILABLE), Rule.leaf("known", context -> RuleState.PASS)));
        require(RulePlan.compile(rule).evaluate("context").state() == RuleState.PASS);
        var policy = new OwnedValuePolicy<int[]>() {
            public int[] copy(int[] input) { return input.clone(); }
            public boolean isValid(int[] input) { return input.length == 1 && input[0] >= 0; }
        };
        var pipeline = TransformPipeline.<String, int[]>of(policy, List.of(TransformStep.step("double", (context, input) -> {
            input[0] *= 2; return TransformDecision.continueWith(input);
        })));
        try (var attempt = pipeline.beginAttempt("context", () -> {})) {
            int[] source = {3}; var first = (TransformResult.Success<int[]>) attempt.transform(source);
            require(first.value()[0] == 6 && source[0] == 3); first.value()[0] = 99;
            require(((TransformResult.Success<int[]>) attempt.transform(source)).value()[0] == 6);
        }
        var parity = ParityProbe.run(List.of(new ParityProbe.Case<>("identity", "stable")), s -> s, s -> s,
                s -> new ParityProbe.Observation(s, s, List.of("prepare")), s -> new ParityProbe.Observation(s, s, List.of("prepare")), 2);
        require(parity.status() == ParityProbe.Status.MEASURED);
        var fingerprints = new ProcessCheckpoint.Fingerprints(args[2], args[3], args[4]);
        if (args[0].equals("prepare")) {
            ProcessCheckpoint.prepare(Path.of(args[1]), "consumer-contracts", fingerprints, new byte[] {7, 8, 9});
        } else {
            var receipt = ProcessCheckpoint.resume(Path.of(args[1]), "consumer-contracts", fingerprints);
            require(receipt.payload()[0] == 7 && !receipt.producer().equals(receipt.consumer()));
        }
        System.out.println("ORTHLIB_CONSUMER_OK " + args[0] + " " + checks + " " + ProcessCheckpoint.processIdentity());
    }
}
