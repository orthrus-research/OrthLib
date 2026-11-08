# Master plan critique

6 November 2026. This review applies to the first
[master plan](master-plan.md), before the Java 26 revision. Its exact input and
the inspected build/harness files are preserved in the
[revision research record](../evidence/master-plan-2-research-20261106.json).
The resolutions below are incorporated into [master plan 2](master-plan-2.md).

The first plan establishes sound ownership boundaries, preserves evidence and
avoids copying CCL's class hierarchy. Its main weakness is that several large
abstractions could be completed before proving the native seams and consumer
workflows they need to serve. The revision makes those proofs earlier and makes
acceptance specific to each delivered capability.

| Finding | Why it matters | Resolution in plan 2 |
| --- | --- | --- |
| High: the Java policy no longer matches project direction | Changing the stated minimum alone misses Gradle toolchains, release levels, manifests, external consumers, collectors and launchers that explicitly require 25. | Pin Java 26 across the complete build/runtime/harness path in P0; retain old receipts as history. |
| High: native rendering integration comes after mesh design | R2 could freeze a plan/sink API that R3 cannot connect to borrowed buffers, lighting, item transforms or rebuild threads. | Add R0, a thin native block/item/material integration proof, before the mesh API freezes. |
| High: P0 is an oversized prerequisite | It mixes platform qualification, broad fixture development, MUI and world-owner work. Current aggregate Gradle tasks also force MUI checks/artifacts, so optional failure could block unrelated root delivery. | P0 adds scoped root/core/testkit tasks and a root-only fixture. Optional gates remain separate, while the combined build still runs and reports its actual result. |
| High: type counts do not establish replacement coverage | The 42 CCL types contain multiple operations and appear in downstream public signatures. A generic example can pass while an important workflow remains impossible. | Create a behavior obligation map with exact callsites/signatures, dispositions and fixture IDs. Require consumer-complete exported examples. |
| High: world identity is mistaken for sufficient freshness | A block edit, cube replacement or unload can happen within the same world incarnation. `GuardedOwner` relies on host invalidation; it is not a world revision tracker. | Start with bounded synchronous owner-thread queries. Specify read footprint and consistency; detached/time-sliced results require an owner-backed validity scheme or explicit stale/incomplete outcomes. |
| High: world query completeness is unspecified | A hit beyond an unavailable interval is not necessarily the nearest hit; exhaustion is not a miss. | Ordered queries stop at the first unresolved interval. A definitive hit requires a complete preceding interval; miss requires complete requested coverage. |
| High: mesh worker inputs and result transfer are underspecified | Immutable definitions do not make live world callbacks thread-safe. Late results can belong to an old rebuild or atlas generation. | Specify capture, prepare, admit, emit/upload and release, with explicit request/world/resource identities and cleanup after rejected dispatch. |
| High: shader state transitions remain ambiguous | “Replacement rejects acquisitions” conflicts with keeping the last good program if staging fails. Thread identity alone does not identify a GL context lifetime. | Separate staging from publication; bind generations to a context token; define current/retiring/deleted/abandoned states and shutdown behavior. |
| High: arrival suggests a stronger effect guarantee than the owner supplies | Exactly-once game effects cannot follow from a latest-request gate. Cancellation after movement cannot undo it; owner failure may leave uncertain effects. | Separate at-most-once admission/notification from owner-confirmed application. Define rejection, cancellation, timeout, partial/unknown effects and late callbacks. |
| Medium: geometry is an artificial common prerequisite | World bounds/keys do not require transformed indexed-shape picking; block emission need not wait for cover hit rules. | Split the minimal spatial-domain contracts from local picking and give each lane only its actual dependencies. |
| Medium: evidence lists lack executable decisions | Captures, timings and a long scenario list can all exist without a clear pass/fail result. The evidence ladder also appears to require full-pack acceptance everywhere. | Register per-capability profiles with oracles, tolerances, budgets and required evidence levels. Record pass/fail/incomplete/not-applicable separately. |
| Medium: modern Java opportunities are described generically | Most listed features predate 26, while preview experiments have no workload or stop condition. | Use stable APIs deliberately and define four Java 26 experiments with owners, workloads and adoption gates. |

## Concrete baseline gaps

The Java transition is larger than a compiler setting:

- [Root](../build.gradle), [core](../core/build.gradle) and
  [testkit](../testkit/build.gradle) select Java 25 and release 25. Root and MUI
  manifests also declare Java 25.
- [Artifact/consumer inspection](../verification/inspect_infrastructure.py)
  defaults to a JDK 25 installation, compiles its external consumer for 25 and
  expects classfile major 69.
- [Native launch](../verification/native/launch.py) rejects a non-25 runtime.
  [Collection](../verification/native/collect.py) requires Java 25 and
  Cleanroom 0.7.12-alpha.
- The aggregate [build](../build.gradle) wires `check` to `muiTest` and
  `assemble` to MUI artifacts. Independent optional qualification therefore
  requires concrete task/fixture separation, not just a roadmap label.
- The [existing native harness](../verification/native/README.md) executes
  MCP/userdev artifacts. Retaining SRG JARs beside a run does not qualify an
  installed client or dedicated server.

Those are implementation tasks for P0, not defects repaired by writing the plan.

## Important scope corrections

The world catalogue remains useful, but a catalogue entry is not proof that a
new public API has a consumer. World work must name an actual owner callsite and
its missing semantics before promotion. Cubature availability cannot block the
rendering deliverables. Owner repairs and deferred candidates keep their
existing dispositions.

Strict nonloading claims must name the operations/providers covered by their
instrumentation. Native shape callbacks can read outside the inspected volume;
a cell budget neither prevents those reads nor preempts a slow callback.

Lifecycle evidence must distinguish logical closure, pending native retirement
and observed deletion. It cannot establish physical GPU-memory reclamation from
a Java scope count. Diagnostics need passive, bounded snapshots so observation
does not change the behavior being measured.

## Synthesis result

Plan 2 retains the first plan's layered architecture and consumer ownership. It
changes the execution structure to a Java 26 platform checkpoint, early native
proofs and independently deliverable consumer workflows. It replaces ambiguous
freshness and completion claims with explicit protocols and makes Java 26
experiments eligible for delivery when they demonstrate value on the actual
installed launch path.
