# Complete-volume world observations

`dev.orthlib.api.world` provides full XYZ cell identity, checked half-open bounds,
synchronous capture of one complete footprint and finite vertical state queries.
The first workflow is a
loaded-only diagnostic like Riven's tree comparison, whose footprint extends
four blocks below the ground and 48 blocks above it. Endpoint residency alone
does not cover missing intermediate cubes.

`WorldObservations<S>` has no Minecraft or provider dependency. A host supplies
an `OwnerIdentity`, captured domain, owner-thread assertion, current-incarnation
supplier and qualified nonloading cell reader. The current-incarnation supplier
may return null after world retirement. Providers map a resident cell to
`Present<S>` and missing, placeholder or not-ready data to `Missing<S>`.
Known air is an ordinary present value; null is a provider error.

```java
var observations = new WorldObservations<>(worldIdentity, legalDomain,
    requireOwnerThread, currentWorldIdentity, loadedOnlyReader);
var footprint = new BlockVolume(x, (long) ground - 4, z,
    (long) x + 1, (long) ground + 48, (long) z + 1);
var result = observations.capture(footprint, WorldObservations.Limits.DEFAULT);
```

The caller handles these outcomes explicitly:

| Outcome | Meaning |
| --- | --- |
| `Known<S>` | Every cell in the footprint was read under the host contract. Contains an immutable snapshot and exact provider/identity-check counts. |
| `Unavailable<S>` | The first missing/placeholder/not-ready cell in Y/Z/X order. Earlier values are discarded. |
| `Outside<S>` | The entire requested bounds do not fit the captured domain. No provider call occurred. |
| `Exhausted<S>` | The volume overflowed or exceeded the cell, provider-call or retention limit before any provider call. |
| `Stale<S>` | The host's world incarnation differs or is retired. No partial snapshot is published. |

Bounds use long endpoints within the signed integer cell domain; this admits
the cell at `Integer.MAX_VALUE` without wrapping an exclusive endpoint.
`BlockPosition` keeps three full integer coordinates. Empty volumes are supported
without traversal, and volume arithmetic uses checked long multiplication.

The default maximum is 65,536 cells and provider calls, with a hard capture cap
of 1,048,576 references. A caller can impose smaller limits. Capacity is admitted
for the whole volume before allocation. During immutable publication, peak list
storage is one private array of references plus ordinary list/record overhead;
capture transfers the list behind an unmodifiable view and keeps no mutable
alias or cached buffer. Values themselves must be immutable and
their creation/size remain the provider's responsibility. The adapter must
separately bound and instrument work performed inside each provider call.

The complete snapshot uses X-fastest, then Z, then Y ordering and `at(position)`
never reads the world. The list is immutable; this is not deep copying arbitrary
mutable objects. Block classification, diagnostics and gameplay remain consumer
policy. Operational exceptions from a provider keep their original type.

## Consistency and ownership

Every capture requires the owner thread. The reader and identity supplier must
not mutate the world, trigger loading/generation, invoke arbitrary block/shape
callbacks or reenter observations. Reentry into the same service is rejected.
No interface can prove those behavioral constraints for an arbitrary provider;
each adapter needs its own source and native instrumentation evidence.

The captured world incarnation detects replacement, not ordinary edits or cube
replacement in the same world. Coherence comes from a synchronous operation with
no admitted mutation/reentrancy, not from an invented global revision. A snapshot
is a historical value after capture. Before an action, the host rereads its
relevant footprint and validates its own conditions. There is no cross-tick
continuation, residency lease, ticket, shape-callback guarantee or world lock.

## Finite vertical support queries

Cubature's navigation scan supplies a second real workflow: finding the first
state matching an owner predicate along a finite vertical interval. The owner
chooses the window, support/air policy and pathfinding fallback. OrthLib does not
call native material or collision callbacks.

```java
var window = new VerticalQuery.Request(x, referenceY, z,
    VerticalQuery.Direction.DOWN, maximumCells);
var result = observations.query(window, VerticalQuery.Limits.DEFAULT,
    detachedState -> detachedState.supportsStanding(), cancellationRequested);
```

The reference cell is included. The caller supplies immutable detached values;
the example predicate names a consumer value method, not a Minecraft callback.
A matching cell is authoritative for this window only when the host honored the
same synchronous consistency contract as capture.

| Outcome | Meaning |
| --- | --- |
| `VerticalQuery.Match<S>` | First match after a complete known nonmatching prefix; carries the world incarnation, full XYZ, detached state and completed count including the hit. |
| `CompleteMiss<S>` | Every requested cell was known and did not match. |
| `Unavailable<S>` | The first unresolved cell; no later state was inspected. |
| `Outside<S>` | Invalid integer-coordinate window rejected before callbacks, or the first encountered cell outside the captured world domain. |
| `Exhausted<S>` | A cell/read/predicate budget prevented inspection of the next cell. |
| `Cancelled<S>` | Cancellation was observed before reading the next cell. |
| `Stale<S>` | The world incarnation changed/retired; any reported prefix is diagnostic work only. |

Every outcome carries read, predicate, identity and cancellation callback counts.
Except for a match, the completed count includes only known nonmatching cells.
The finite requested count may exceed the work limit: an earlier match is still
valid, while unresolved work returns exhaustion. A negative count or a count
above the full integer Y span is invalid. The entire coordinate window is
checked with long arithmetic before callbacks. World-domain boundaries are
checked as encountered, so an earlier match need not inspect later terrain.

Default cell/read/predicate limits are 65,536 each, with a hard cap of 1,048,576.
The query holds one current state and returns at most one state, with no growing
list, cache or continuation. It allocates at most one position per attempted
cell, at most the admitted cell budget plus one position for a terminal boundary
or exhaustion result, and a constant number of result/work objects. State and
cell-wrapper allocation inside the reader remains the adapter's obligation.
Cancellation runs once before each admitted cell; it cannot interrupt a reader
or predicate already executing. With N reads, there are at most N+1 cancellation
checks and 3N+2 identity checks, also bounded by the admitted work limit. An empty
query performs one identity check and no other callback.

Capture and query share the same reentry guard. The predicate and cancellation
callback must not mutate or read the world through foreign callbacks. Incarnation
checks occur after cancellation, reader and predicate calls; replacement wins
over a callback's returned hit or cancellation. A closure that reads a native
world does not satisfy the detached-state contract merely because it has a Java
`Predicate` type. Exceptions propagate, and the guard is released on failure.

## Qualification and consumer integration

The [acceptance profile](acceptance/w0-world.md) and
[query profile](acceptance/w2-support-query.md), together with the
[seam audit](world-seams.md), distinguish pure contract evidence from native
provider qualification. `verification/WorldConsumerProbe.java` demonstrates
the exported-core workflow without Minecraft. The separate optional
[Cubature adapter](cubature-integration.md) subsequently passed the registered
installed-server and detached-client checks on the selected Java 26/Cleanroom
target. It uses public `ICubeProvider.getLoadedCube` and direct immutable state
reads, rejects placeholders and records zero load/generation changes in the
registered observation windows. See [world qualification](world-native-validation.md)
for exact artifacts, bounded inheritance and the distinction between native
provider counters and facade instrumentation. No Riven command or dependency
was changed. Connected-client world joins and consumer adoption remain separate.
