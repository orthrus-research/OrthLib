# Resource and background-request lifetimes

`ResourceScope` and `LatestTaskGate` are Java 26 core APIs with no loader, Minecraft,
GL, MUI or executor implementation. They supply explicit ownership and admission;
the consumer retains native object validity, permissions, immutable data policies,
thread routing and task execution.

## Closeable resource scopes

`ResourceScope.own(resource)` takes exclusive ownership on successful return and
returns an identity-specific early-release lease. Caller references become
borrowed: callers must not close, transfer or register that resource with another
owner. A duplicate **live identity** is rejected; equality between distinct
resources does not merge them. Reusing an already released resource is unsupported.
The scope cannot discover ownership in another scope or native subsystem.

Every scope and lease operation checks the injected thread assertion first,
including repeated close and passive reads. Failed adoption leaves ownership with
the caller. Early lease close detaches only its own entry before release. Final
scope close marks the scope closed and detaches every entry before attempting
cleanup in reverse adoption order. An old lease cannot remove a later entry.
Detached leases retain no reference to their released resource.

All independent final releases are attempted. Ordinary cleanup failure throws
`ResourceScope.CleanupException` with the post-detachment immutable scope snapshot;
its cause retains the first ordinary failure and later suppressed failures. The
first fatal `Error` takes precedence over earlier ordinary failures and retains
later failures as suppressed evidence. Fatal errors preserve their type. This
does not promise recovery from JVM failure. Detachment is logical ownership
completion, not proof that a failed native release reclaimed physical resources.
Neither scope close nor lease close retries a detached release.

Cleanup callbacks may inspect snapshots and close an already detached lease or
already closed scope. Other reentrant ownership mutation is rejected.
`snapshot()` contains only `closed` and the current owned-resource count; it never
calls a resource or evaluates application state.

This complete example owns two existing closeable handles for one preview visit.
It stops a reload subscription early, then releases the image handle at visit end.
Both handles must be exclusively transferable to this call. The input checks occur
before either adoption, and try-with-resources handles failure after adoption.

```java
import dev.orthlib.api.ownership.ResourceScope;

import java.util.Objects;

public final class ScopedPreviewExample {
    private ScopedPreviewExample() { }

    public static void visit(Runnable requireOwnerThread,
                             AutoCloseable imageHandle,
                             AutoCloseable reloadSubscription)
            throws ResourceScope.CleanupException {
        Objects.requireNonNull(requireOwnerThread).run();
        Objects.requireNonNull(imageHandle);
        Objects.requireNonNull(reloadSubscription);
        try (var resources = new ResourceScope(requireOwnerThread)) {
            resources.own(imageHandle);
            var reloadLease = resources.own(reloadSubscription);
            // The visit uses its borrowed handles on the owner thread.
            reloadLease.close();
            // Remaining visit work uses the image, without a reload subscription.
        }
    }
}
```

## Latest-request publication

`LatestTaskGate.begin()` creates an opaque request ticket and invalidates the
previous request through `GuardedOwner`. A ticket's
`cancellationRequested()` probe is the sole operation intended for worker threads.
It becomes true when another request begins, the host cancels, publication is
admitted, or the gate closes. Cancellation is cooperative; no thread is interrupted
and no future, queue or executor is owned by OrthLib. Ignoring the cancellation
probe cannot make a stale result publish.

The host transports a result back to its owner thread and invokes
`publish(ticket, contextCheck, mutation)`. Another gate's ticket has a different
owner incarnation even when the logical owner keys match. Stale and closed tickets
invoke neither callback. A false context check returns `DENIED` and leaves the
ticket available for retry; a throwing context check also preserves it. Admission
advances the owner revision and consumes the ticket **before** mutation. Mutation
failure therefore invalidates the ticket and may leave partial consumer effects;
the gate makes no transaction or rollback promise. Context and mutation callbacks
cannot reenter gate mutation.

`cancel()` invalidates pending work and is an owner-thread no-op after close.
`close()` permanently prevents publication. `snapshot()` passively reports only
closed/pending state. Consumers must cancel or replace requests on every relevant
external change; this gate cannot infer a resource reload or native object change.

The gate never takes result ownership. A consumer producing closeable results must
release unused results on the correct cleanup thread, including results whose
owner executor rejects submission. A callback that transfers a native result must
define what happens if that callback throws. `SnapshotEditSession` remains the
API for staged, validated snapshot/resource replacement; this gate does not replace
its ownership and failure-effect contracts.

This complete example compiles immutable line lists in a caller-provided worker
executor and publishes immutable text through a caller-provided owner executor.
The returned future reports worker failures and rejected executor submissions;
the caller observes it. The result has no native cleanup obligation. Only the
latest admitted result updates the view.

```java
import dev.orthlib.api.ownership.GuardedOwner;
import dev.orthlib.api.scheduling.LatestTaskGate;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

public final class LatestDocumentExample implements AutoCloseable {
    private final Runnable requireOwnerThread;
    private final Executor workerExecutor;
    private final Executor ownerExecutor;
    private final LatestTaskGate gate;
    private String text = "";

    public LatestDocumentExample(Runnable requireOwnerThread,
                                 Executor workerExecutor,
                                 Executor ownerExecutor) {
        this.requireOwnerThread = Objects.requireNonNull(requireOwnerThread);
        requireOwnerThread.run();
        this.workerExecutor = Objects.requireNonNull(workerExecutor);
        this.ownerExecutor = Objects.requireNonNull(ownerExecutor);
        this.gate = new LatestTaskGate("example:document", requireOwnerThread);
    }

    public CompletableFuture<GuardedOwner.ActionOutcome> request(List<String> lines) {
        requireOwnerThread.run();
        List<String> source = List.copyOf(lines);
        var ticket = gate.begin();
        return CompletableFuture.completedFuture(source)
            .thenApplyAsync(immutable -> String.join("\n", immutable), workerExecutor)
            .thenApplyAsync(compiled -> gate.publish(ticket, () -> true,
                () -> text = compiled), ownerExecutor);
    }

    public String text() {
        requireOwnerThread.run();
        return text;
    }

    @Override public void close() {
        gate.close();
    }
}
```

For deterministic standalone verification, the same example accepts manually
queued executors. Running newer work first and then the late older work needs no
sleeps, scheduler or Minecraft process:

```java
var workerQueue = new java.util.ArrayDeque<Runnable>();
var ownerQueue = new java.util.ArrayDeque<Runnable>();
try (var view = new LatestDocumentExample(() -> { },
        workerQueue::addLast, ownerQueue::addLast)) {
    var older = view.request(java.util.List.of("older"));
    var newer = view.request(java.util.List.of("newer"));
    workerQueue.removeLast().run();  // Newer computation completes first.
    workerQueue.removeFirst().run(); // Older computation completes late.
    ownerQueue.removeFirst().run();
    ownerQueue.removeFirst().run();
    if (newer.join() != dev.orthlib.api.ownership.GuardedOwner.ActionOutcome.APPLIED
            || older.join() != dev.orthlib.api.ownership.GuardedOwner.ActionOutcome.STALE_REVISION
            || !view.text().equals("newer")) {
        throw new AssertionError("Latest request did not own publication");
    }
}
```

The examples' no-op thread assertion is suitable only for this single-threaded
manual queue. Production hosts supply an assertion for their actual owner thread.

## Verification and provenance

Focused core tests exercise identity leases, reverse cleanup, cleanup failures,
fatal-error precedence, reentrancy, wrong-thread rejection, reversed completions,
foreign tickets, context denial/retry, consumed throwing publication and worker
cancellation reads. They do not launch Minecraft, qualify GL cleanup, cancel native
work or establish full-pack compatibility. Root build and native evidence remain
separate qualification lanes.

These are new OrthLib implementations built on the existing `GuardedOwner`
contract. Existing `RegistrationHandle`, `ReleaseBatch` and `SnapshotEditSession`
informed the ownership boundaries and remain unchanged. A guide mod's
explicit page/scene disposal and recipe-provider generation checks supplied consumer
motivation; no guide mod implementation or native policy was moved into core.
