import dev.orthlib.api.document.DocumentLoader;
import dev.orthlib.api.ownership.GuardedOwner;
import dev.orthlib.api.ownership.ResourceScope;
import dev.orthlib.api.persistence.AtomicFiles;
import dev.orthlib.api.scheduling.LatestTaskGate;
import dev.orthlib.api.validation.DecodeException;
import dev.orthlib.api.validation.DecodePath;
import dev.orthlib.api.validation.DecodeProblem;
import dev.orthlib.api.validation.DecodeResult;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** External JDK-only consumer, executed again in a fresh JVM over the persisted result. */
public final class InfrastructureConsumerProbe {
    private static int checks;

    public static void main(String[] args) throws Exception {
        Path directory = Path.of(args[0]);
        boolean resume = args[1].equals("resume");
        var releases = new ArrayList<String>();
        try (var scope = new ResourceScope(() -> {})) {
            scope.own(() -> releases.add("first"));
            var early = scope.own(() -> releases.add("early"));
            early.close();
            early.close();
            scope.own(() -> releases.add("last"));
            check(scope.snapshot().ownedResources() == 2, "scope owns only live resources");
        }
        check(releases.equals(List.of("early", "last", "first")), "identity leases and reverse cleanup");
        var published = new AtomicReference<>("baseline");
        try (var gate = new LatestTaskGate("consumer:document", () -> {})) {
            var stale = gate.begin();
            var current = gate.begin();
            check(stale.cancellationRequested(), "superseded work sees cancellation");
            check(gate.publish(stale, () -> true, () -> published.set("stale")) ==
                GuardedOwner.ActionOutcome.STALE_REVISION, "late work rejected");
            check(gate.publish(current, () -> true, () -> published.set("current")) ==
                GuardedOwner.ActionOutcome.APPLIED, "latest result admitted");
            check(published.get().equals("current"), "stale completion never publishes");
        }
        var migrations = new ArrayList<Integer>();
        var loader = new DocumentLoader<String>(new DocumentLoader.Limits(128, 128, 2), "consumer:text", 3,
            InfrastructureConsumerProbe::decode,
            List.of(new DocumentLoader.Step<>(1, 2, value -> { migrations.add(2); return value.toUpperCase(java.util.Locale.ROOT); }),
                    new DocumentLoader.Step<>(2, 3, value -> { migrations.add(3); return value + "!"; })));
        Path original = directory.resolve("source-v1.txt");
        Path destination = directory.resolve("published-v3.txt");
        if (!resume) {
            Files.createDirectories(directory);
            Files.writeString(original, "1:hello", StandardCharsets.UTF_8);
        }
        var result = loader.load(resume ? destination : original);
        check(result instanceof DecodeResult.Success<?>, "complete document admitted");
        var loaded = ((DecodeResult.Success<DocumentLoader.Loaded<String>>) result).value();
        check(loaded.value().equals("HELLO!"), "migrated data matches across processes");
        check(migrations.equals(resume ? List.of() : List.of(2, 3)), "explicit route or current-version load");
        check(Files.readString(original).equals("1:hello"), "loading never rewrites original");
        if (!resume) {
            var replacement = AtomicFiles.replace(destination, "3:HELLO!".getBytes(StandardCharsets.UTF_8), 128);
            check(replacement.byteCount() == 8, "atomic replacement publishes complete encoding");
        } else {
            check(Files.readString(destination).equals("3:HELLO!"), "fresh process reads persisted encoding");
        }
        System.out.println("{\"checks\":" + checks + ",\"pid\":" + ProcessHandle.current().pid() +
            ",\"resume\":" + resume + ",\"sourceVersion\":" + loaded.sourceVersion() +
            ",\"targetVersion\":" + loaded.targetVersion() + "}");
    }

    private static DocumentLoader.Versioned<String> decode(InputStream bytes) throws java.io.IOException {
        StringBuilder text = new StringBuilder();
        try (var reader = DocumentLoader.utf8Reader(bytes)) {
            char[] buffer = new char[32];
            for (int length; (length = reader.read(buffer)) != -1;) text.append(buffer, 0, length);
        }
        if (!text.toString().matches("[0-9]:[A-Za-z!]+")) {
            throw new DecodeException(new DecodeProblem(DecodeProblem.Code.INVALID_STRUCTURE,
                DecodePath.ROOT, "Expected the consumer's complete versioned text encoding"));
        }
        return new DocumentLoader.Versioned<>(text.charAt(0) - '0', text.substring(2));
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks++;
    }
}
