# OrthLib master plan 2

Final synthesis for implementation, 6 November 2026.

OrthLib provides reusable contracts and native services for Minecraft 1.12.2
on current CleanroomMC. This plan extends the existing ownership, presentation,
execution and data foundation with program resources, geometry, rendering and
bounded world operations. Delivery is organized around complete consumer
workflows, with native integration proved before dependent APIs are frozen.

This is the current implementation plan. It supersedes
[master plan 1](master-plan.md); the [critique](master-plan-critique.md) records
the substantive corrections. The designs and gates below govern future work.
P0 implementation and evidence are tracked in [the platform validation report](p0-validation.md).
P0 passed its build, exported-consumer and installed client/server gates on the
recorded Windows x64 environment. The implementation ledger and individual
capability reports track subsequent designs, qualification and remaining gates.

The [implementation ledger](implementation-status.md) records each capability,
experiment and conditional gate without replacing the requirements below.

## Fixed platform and support policy

**Java 26 is pinned for compilation, tests, tools and runtime.** Production
OrthLib classes use `--release 26`, normally classfile **70.0**. Preview-dependent
classes use **70.65535** and require explicit adoption and qualified launch flags
([classfile specification][jvms]). There is no Java 25 lane,
cross-release bytecode variant or automatic promise of support for Java 27.
Core, root, optional adapters and development tools share this Java policy.

**CleanroomMC is the only supported loader.** Select its latest published
release and use that release's supplied **LWJGL 3.x** bindings/native libraries.
Stock Forge, other loaders, LWJGL 2 and older Cleanroom targets are unsupported.
Using an inherited Forge API shipped by Cleanroom does not change this policy.
CCL and Signal compatibility facades are outside scope.

| Component | Selected target | Qualification status |
| --- | --- | --- |
| JDK | **Eclipse Temurin 26.0.2.1+1**, Windows x86-64; tools find it through `--java-home` or `ORTHLIB_JAVA_HOME` (the lock records no location) | Distribution/runtime identity and build verified; native status in the P0 report. |
| CleanroomMC | **0.7.14-alpha**, commit `a2d896c13355371b8f7c9b6ed807166cc4b1b3a2` | Latest official release rechecked; build migrated, installed qualification tracked separately. |
| CleanroomGradle | **0.23.0**, commit `02fa296bd5efe96139f0dc0ff30e092348b7dabb` | Latest official release rechecked; compilation and remapping pass. |
| Gradle | Existing exact **9.8.1** wrapper | Actual Java 26 build/plugin/remapping chain passes. |
| Graphics | Loader declares **LWJGL 3.4.3**, LWJGLY **2.3.0** | P0 records resolved artifacts and loaded native libraries; these are different version schemes. |
| Optional MUI adapter | CleanroomMC MUI **3.1.6**, exact commit `f2aa7210f42ffae4458c6777f723a55546a772bc` | Separate A1 lane on this same Java/loader target. |

Official [Cleanroom][cleanroom] and [CleanroomGradle][cg] releases select the
target; [tagged loader dependencies][loader-build] establish declared graphics
versions. Exact source queries, JDK executable identities and the prior plan's
input snapshot are in [the revision record](../evidence/master-plan-2-research-20261106.json).
The P0 build now selects Java 26 and Cleanroom 0.7.14-alpha through
`verification/platform.json`. Earlier Java 25/0.7.12-alpha receipts remain
historical; each new qualification claim requires its own P0 receipt.

Use one exact platform lock per integration checkpoint, shared by all workers.
Refresh latest releases at checkpoint creation and before delivery. A new
upstream release opens one upgrade checkpoint; it does not force every worker
to chase a changing dependency during an experiment. Delivery advertised as
current-target support must pass the new target's required checks. Preserve
older receipts as history without maintaining an older support branch. If the
newest loader cannot satisfy the Java 26 pin, record that conflict and stop
target-qualified delivery rather than silently changing either requirement.

Patch/vendor changes within Java 26 also receive new exact identities and
affected checks. The installed candidate is not proof of distribution provenance;
P0 records the selected distribution checksum and runtime flags. The declared
support environment is the tested OS/architecture/driver matrix, not every
environment in which Java or LWJGL exists.

## Outcomes and scope

The first delivery sequence must make these workflows possible through public
exported artifacts:

1. Create, draw, replace, reload and dispose a shader-backed GUI resource, plus
   reuse a shader in a full-image draw without adopting the consumer's FBO.
2. Pick a typed indexed shape with deterministic nearest-hit rules while leaving
   cover priority and meaning with Reloaded.
3. Emit and light representative machine/pipe geometry through native block and
   item routes, including the required cover, damage and material behavior.

World operations form an independent lane after a real consumer callsite and
owner seam are confirmed. Its first delivery is a bounded nonloading observation
and one ordered query, not a general world engine. Arrival and text integration
remain conditional on their owner/consumer requirements. Neither blocks the
rendering handoffs.

Preserve the existing presentation, animation, resource scopes, guarded state,
latest-request admission, bounded decoding, NBT, migration, persistence,
quantities and testkit contracts through Java 26 regression checks. Existing
[0.3.0-dev receipts](consumer-infrastructure-validation.md) remain evidence for
their historical artifacts only. Paired text measurement/rendering is a future
service requirement, not a currently implemented font engine.

## Architecture and public contracts

| Layer | Owns | Must remain outside it |
| --- | --- | --- |
| `core`, `dev.orthlib.api.*` | Immutable definitions, typed results, checked bounds/identity, budgets, ownership and pure algorithms | Minecraft, GL, loader, MUI and consumer classes. |
| `dev.orthlib.minecraft.*` | Native conversions, NBT and qualified world observations/query admission | Client class linkage, world scheduling or native gameplay policy. |
| `dev.orthlib.client.*` | Program lifetimes, validated mesh execution, resource generations and native rendering seams | Window/context creation, global engine ownership, consumer assets and render policy. |
| Optional adapters | Exact external MUI/Cubature translation and lifetime integration | Mandatory core/root dependencies or claims for untested forks. |
| `testkit` and fixtures | Oracles, artifact inspection, failure injection, captures and measurement | Production artifacts and automatic game hooks. |

The root mod embeds core. Standalone core and development testkit remain
separate artifacts; optional integrations are installed only when used. A new
capability does not automatically require another runtime JAR.

Prefer sufficient shipped Cleanroom APIs, inherited Forge APIs, then the owning
mod's public API. A hook proposal must identify the missing capability, exact
failed public seam, lifecycle and narrow interception point. Native dispatch
replacement, reflection and enum injection are not starting assumptions.

Reloaded owns machines, cover semantics, textures and effect policy. Cubature
owns residency, generation, tickets, authoritative arrival and packet delivery.
Signal owns its future screen migration; GuideGTR owns lesson time and camera
policy; MUI owns widgets and panels. OrthLib owns its APIs and `orthlib` resource
namespace, without donor dependency inversion.

Every new public API documents inputs, ownership transfer, thread/context,
validity lifetime, expected failure and cleanup. Caller misuse rejects before
ownership change. Expected absence, exhaustion and cancellation use typed
outcomes. Native failures preserve stage and possible effects; fatal errors
retain their meaning. Passive bounded diagnostics must not perform work or
change the state they report. Existing leases remain identity-safe and
registration/snapshot publication remains atomic within its documented scope.

## Java 26 adoption

Use modern facilities where they improve a concrete contract or workload.
Records/sealed outcomes, exhaustive dispatch, immutable collections, checked
arithmetic and explicit resource scopes are normal implementation tools.
Defensively own mutable inputs; records alone do not make a deep snapshot.

Inherited stable facilities available in 26 include virtual threads,
`ScopedValue`, FFM/`Arena` and the Class-File API. Use consumer-owned virtual
threads for bounded blocking preparation, scoped values for read-only attempt
context where useful, and scoped native memory only where lifetime and measured
cost justify it. Neither virtual threads nor an arena confer world/GL authority.
Keep GL calls on the context thread and CPU parallelism deliberately bounded.
FFM does not replace the loader's LWJGL bindings.

Adopt the [Class-File API][classfile] in development inspection where it improves
structured dependency/classfile checks over byte-string scans. Inspect
descriptors, signatures and relevant constants without initializing game classes.
Keep lazily inflated class models local to one scanning worker and handle
malformed input throughout traversal; publish detached summaries across workers.
Reflection/resource metadata and actual absence tests remain separate evidence.
Do not extend this tooling into a production transformation framework.

Java 26's [final-field mutation diagnostics][final-fields] become a P0 integrity
check. Attribute warnings/JFR events to their owner; use strict denial in
isolated OrthLib fixtures where applicable. Fix OrthLib-owned mutation instead
of globally suppressing diagnostics. Also inspect the selected dependency stack
for [removed Applet APIs][applet]. These are upgrade checks, not reasons to keep
a Java 25 fallback.

### Feature experiments

The production baseline starts without preview flags. Preview/incubator features
are eligible for adoption through the following concrete experiments; they are
not rejected merely because of their status. Each runs on pinned Java 26.

| Experiment | Feature and status in Java 26 | Workload and decision |
| --- | --- | --- |
| X1 Structured preparation | `StructuredTaskScope`, sixth preview ([API][structured], [JEP 525][jep525]) | Consumer-controlled fan-out of shader-source loading/validation, returning one owned prepared result. Adopt if failure/cancellation ownership becomes clearer and timeout/abandoned-result fixtures pass. Join/close only on a preparation thread: scope close can wait indefinitely for an interruption-ignoring child. |
| X2 Vector kernels | Vector API, eleventh incubator ([JEP 529][vector]) | Batch transforms, UV/color operations or bounds kernels compared with scalar oracles across tiny/large batches, tails and target CPUs. Adopt only for demonstrated benefit within registered numeric/resource limits. Keep vector types private; scalar tails are same-platform algorithm support. |
| X3 Lazy generation data | Lazy constants, second preview ([JEP 526][lazy]) | Immutable CPU lookup tables or validated plans owned by one resource generation. Measure first-use cost, contention and failure. Replace the whole generation on reload; never initialize GL resources from arbitrary first access. Reject if ordinary eager/cached data is clearer and cheaper. |
| X4 Exact numeric decoding | Primitive patterns, fourth preview ([JEP 530][patterns]) | Simplify bounded numeric admission/conversion while preserving overflow, rounding, NaN/infinity and rejection oracles. Adopt for a demonstrated clarity/correctness improvement; do not assume a speedup. |

The capability owner runs its experiment after an ordinary reference
implementation exists. A separate artifact/source set isolates required
`--enable-preview` or `--add-modules jdk.incubator.vector` settings until adoption.
Public APIs keep experimental types private where possible. Promotion requires
compiler, test, remapper, exported-consumer and installed client/server checks
through the actual launch route with recorded flags. Experiment failure does not
block the stable capability; retain the finding and choose the simpler design.
Java 26 preview bytecode is not promised to execute on another Java major.

[G1 synchronization improvements][g1] and [GC-independent AOT object caching][aot]
are runtime opportunities to measure after workloads/classloading stabilize.
Record collector/JFR conditions without imposing a collector or trained cache on
consumers. HTTP/3, cryptographic helpers and unrelated new APIs have no current
consumer requirement and do not enter this library's scope.

## Behavior obligations before API freeze

The transferred CCL inventory records 186 importing source files, 192 packaged
classes and 42 referenced types. Its 258-class closure is an overapproximation.
R0 converts actual usage into a behavior obligation map instead of treating
these counts as implementation requirements.

Each row records exact consumer revision/file/member or exported signature,
required behavior, input/output and side/thread policy, disposition, OrthLib or
native API target, fixture, acceptance profile and status. Dispositions are
**native API**, **OrthLib capability**, **consumer helper**, **deletion** or
**unresolved**. Every source/binary reference must be accounted for, including
wildcard imports, shader callsites and addon-facing signatures. A source scan
alone does not establish reflective or loader-absence safety.

| First workflow | Reference consumer | Delivery proof |
| --- | --- | --- |
| GUI shader lifecycle | Reloaded `api/gui/resources/ShaderTexture.java` | Create, draw, raw replacement, failed replacement, reload, nested use and dispose through only exported OrthLib APIs. |
| Full-image shader use | Reloaded `client/shader/Shaders.java` | Shared source use, complete uniform inputs, borrowed FBO lifetime and state restoration. |
| Typed picking | Reloaded `api/cover/CoverRayTracer.java` | Shapes and hit selection work while consumer cover priority remains external. |
| Machine and pipe rendering | Reloaded `client/renderer/handler/MetaTileEntityRenderer.java` and `client/renderer/pipe/PipeRenderer.java` | Native emission, lighting, cover/damage/material and item behavior, with a minimal independent usage pattern. |
| World observation/query | Refreshed Cubature/Riven caller selected in W0 | A real loaded-only operation and documented missing owner/native semantics; a synthetic fixture alone is not evidence of demand. |

A completed first slice includes its error and resource lifetime behavior.
Broader reuse claims require an independent usage pattern, not necessarily a
second full mod migration. Full Reloaded migration stays in that project.

## Program resource protocol

R1 owns linked program bundles and their compilation intermediates. Sources,
effect choices and FBOs remain consumer-owned. Initially share immutable sources;
shared compiled-shader caching needs measured benefit and a separate ownership
decision. `ResourceScope` remains an exclusive-ownership primitive.

Every native handle binds to a **context-lifetime token**, service identity and
program generation, never just a numeric GL ID. Keep requested resource revision
separate from successfully applied generation.

| Transition | Required behavior |
| --- | --- |
| Stage a replacement | Current generation remains usable and acquirable while bounded CPU preparation and context-thread compilation/linking complete. |
| Staging fails | Clean all owned intermediates. Keep the current generation and report failed requested revision; if none exists, return unavailable. A consumer may explicitly choose strict invalidation. |
| Publish successfully | Atomically select the complete replacement on the context thread. Old generation becomes retiring and rejects new acquisitions. |
| Enter/exit binding scope | Pin that generation for the scope. Restore the documented prior state on normal/exceptional nested exit, cooperating with native state caches. |
| Close service | Permanently reject admission and cancel pending preparations. Existing active scopes finish; retire owned native objects after their pins exit. Close is logical completion until the retirement ledger confirms drain. |
| Context shutdown/loss | Host drains normal retirements before context destruction. If the context is already unavailable, abandon its handles with diagnostics and issue no late GL calls against another context. |

Generation states distinguish staged, current, retiring, deleted and abandoned.
Unpinned old borrowers are stale. Nested restoration may resume a still-pinned
retiring generation; it cannot bind a deleted/abandoned generation or one without
a valid pin. Rejected publication releases CPU staging under its own lifetime
rules. If owner-thread dispatch fails, retain native retirement in the host's
queue for context-thread drain, or mark it abandoned after context loss. Failed
dispatch is not proof of native cleanup. No finalizer or arbitrary cleaner calls GL.

Uniform optionality means optional presence in the linked program. Each active
uniform receives an explicit value or defined default on every use. Locations
belong to one linked generation. Binding scopes restore only their documented
state; the service does not snapshot the entire context or reset everything to
zero. The host contract specifies the lifetime of any borrowed prior binding.

The harness records bounded owner/generation state, active pins, creation and
deletion attempts, failures and context state. After scopes exit and retirement
drains, no owned live program/shader may remain from that retired generation.
Ledger/GL object checks do not claim physical driver-memory reclamation or a
measured VRAM leak rate.

## Geometry and mesh protocol

G1 delivers local indexed-shape picking and only the transforms it requires.
Freeze segment/ray domain, finite/zero-length behavior, inside-origin rules,
face/edge ties, stable shape ordering, normal handling and singular-transform
rejection before choosing algorithms. Use complete supplied geometry for local
hit/miss. Cover priority remains consumer policy.

Minimal shared domain types are separate: checked inclusive/exclusive bounds,
full XYZ identity and explicitly bounded compact codecs. Preserve integer
identity and double world precision until a documented local render conversion.
Negative section seams, overflow and large-coordinate cancellation need oracles.
Native vectors/AABBs and the loader's JOML are assessed before adding a math
dependency; a broad vector-library replacement is not required.

R0 proves native block/item seams with borrowed buffers, world access, lighting,
damage and translucent/cover behavior before R2 freezes its API. R2 then separates
immutable geometry/material descriptions, opaque validated plans, dynamic
instance inputs and emission sinks. Packed layouts, fusion and scratch strategy
remain internal. Validate once at boundaries and avoid mandatory per-vertex
objects/callback chains. Any custom operation seam must state attributes,
execution context and cost rather than expose the entire donor hierarchy.

Mesh preparation follows this ownership protocol:

1. **Capture:** the host identifies the native rebuild/request, world lifetime,
   resource/atlas generation and allowed input view. A live `IBlockAccess` is not
   advertised as an immutable snapshot. Classify callbacks allowed on the native
   rebuild worker separately from owner-thread-only callbacks.
2. **Prepare:** operate on admitted inputs with explicit bounded worker scratch;
   no implicit GL work or unbounded thread-local retention. Static plan data and
   per-instance lighting/material values remain distinct.
3. **Admit:** the host checks request, input-validity and resource identities at
   the relevant publication/emission point. Superseded or stale results cannot
   write into a newer native rebuild or atlas.
4. **Emit or upload:** use the native sink only within its borrowed lifetime.
   The owner controls draw order and buffer finalization. GL upload/draw stays
   on the context thread; CPU chunk emission follows its qualified native seam.
5. **Release:** return/release owned staging on success, rejection, cancellation
   and failed dispatch. Never free or close borrowed native buffers/resources.

R3 extends the first real emission slice across normals/UV orientation, tint,
channel packing/rounding, AO, lightmap, emissive values, facades, pipes, damage,
transparent ordering and GUI/held/dropped items. Ordinary block emission does
not require R1; shader effects do. Sprite/particle helpers reuse native ownership
where sufficient. Unused CCL bootstrap/config/network/model loading and
description patches receive deletion/native/consumer dispositions, not automatic
OrthLib implementations.

## World operation protocol

W0 refreshes the owner revision, names a real callsite and proves a sufficient
nonloading provider seam on the selected platform. It promotes only the minimum
domain/read contracts needed by that operation. World work does not depend on
completing G1 local picking or R1 shaders.

W1 starts with synchronous, bounded owner-thread observations. Results distinguish
known state, unavailable/placeholder data and outside-domain. Readiness covers
the complete requested volume; resident, generated, lit and delivered are
different facts. Incarnation protects identity, not ordinary same-world changes.
Before acting, the owner revalidates the relevant footprint and conditions.

Specify query consistency and callback effects. A same-thread call is coherent
only under the supported owner's mutation/reentrancy contract. Detached snapshots
name their captured footprint, coherence and lifetime. A cross-tick continuation
requires sufficient owner versions/validation or restarts/returns stale or
incomplete. Do not invent a global world revision from `GuardedOwner`.

Strict nonloading support is operation/provider-specific. Bound provider calls,
visited cells, callback invocations, allocation and retained state. Admit native
shape/material callbacks only with a sufficient read-footprint or bounded-view
contract; unsupported callbacks cannot silently acquire the strict guarantee.
Instrumentation must catch reads into unavailable neighboring regions. Work
budgets do not preempt arbitrary foreign callbacks or promise hard wall-time
bounds. Check coordinate differences/products before allocation or provider work.

W2's first ordered query stops at the first unresolved interval or exhausted
budget. A definitive nearest hit requires complete relevant coverage before the
hit; a miss requires complete requested coverage. Unavailable, exhausted,
cancelled and stale are distinct outcomes. Any later provisional-hit API must
include its inspected interval and cannot masquerade as an authoritative hit.
Add support/surface searches with explicit reference Y and support policy only
when a real consumer needs them.

Temporary interest is added only where a consumer needs retention. Bind leases
to identity and world incarnation; delegate tickets to the owner and preserve
overlapping/foreign interest on release. Residency alone is not mutation
permission. Cancellation and world retirement release only owned interest.

W3 remains conditional on authoritative owner completion and an adoption path.
Separate request admission, server application and observer notification.
Guarantee at-most-once admission, at-most-once notification of each defined
transition and one terminal outcome per live request where enforceable;
application is confirmed only by the owner. Results cover rejected, pending,
applied, acknowledged, cancelled-before-apply, timed-out, stale and failed with
known or unknown effects. Timeout/disconnect is not proof that movement did not
happen. Cancellation after application cannot undo it. Ignore/deduplicate late
callbacks for state mutation while retaining bounded diagnostic evidence.
Resolve relative coordinates at the owner-defined request stage and preserve
travel events/vetoes and dimension movement factors. No crash-durable exactly-once
claim follows from `LatestTaskGate`.

## Delivery sequence

| Milestone | Scope and first proof | Hard dependencies |
| --- | --- | --- |
| P0 Java 26 platform | Migrate build/tooling, inspect classfiles/remapping, deliver installed client/server launch and collection, and pass root/core smoke with optional adapters absent. | Preserved current worktree/artifacts and exact target lock. |
| R0 Rendering feasibility | Thin native world block, transformed item, damage and translucent/cover slice; document sink/thread/lighting ownership and start behavior obligation map. | P0. |
| R1 Program resources | Both shader consumer workflows with complete failure/reload/close behavior and exported examples. | P0 and its own program/state seam profile; independent of R0 completion. |
| G1 Local picking | Typed indexed shapes and consumer-owned priority, with deterministic numeric/boundary oracles. | P0 for native acceptance; pure design/oracles may start earlier. |
| R2 Mesh execution | First machine-face emission with lighting through the proven R0 seam; choose internal layout from registered measurements. | R0 and only the specific settled transform contracts needed. |
| R3 Rendering coverage | Expand R2 to the declared machine/pipe/cover/item/material matrix and close each rendering obligation row. | R2; R1 only for shader-effect rows. |
| W0 World seam and domain | Confirm real caller/gap, qualify optional owner seam and minimal bounds/identity/read policy. | P0 for native proof; independent of G1. |
| W1 Observation | One real nonloading operation with same-world consistency and complete volume semantics. | W0. |
| W2 Ordered query | One real finite ray/support workflow, complete-prefix semantics and explicit budgets. | W1. |
| W3 Arrival | Owner-confirmed application/notification with full failure/cancellation semantics. | W1, authoritative owner completion and identified adopter; W2 only for search. |
| A1 Existing MUI | Requalify exact external MUI and existing adapter on the same Java 26 target. | P0; blocks only adapter delivery. |
| U1 Text service | A named consumer's demonstrated gap in shipped Kirino/native APIs, with paired metrics/drawing/reload. | P0, consumer gap and native seam proof. |

```mermaid
flowchart TD
    P0[Java 26 platform] --> R0[Native rendering proof]
    P0 --> R1[Program resources]
    P0 --> G1[Local picking]
    R0 --> R2[Mesh execution]
    R2 --> R3[Rendering coverage]
    R1 -. shader effect rows .-> R3
    P0 --> W0[World seam and domain]
    W0 --> W1[Observation]
    W1 --> W2[Ordered query]
    W1 --> W3[Arrival]
    W2 -. placement search .-> W3
    Owner[Owner completion and adopter] --> W3
    P0 --> A1[Optional MUI qualification]
    P0 -. named gap .-> U1[Text service]
```

After P0, prioritize R1 as the first complete new native service while R0 proves
the larger rendering risk. G1 can progress independently. Each accepted slice
can be handed off immediately; there is no all-branches release barrier. World
and text lanes start when their promotion conditions hold. A failed optional
adapter or experimental Java feature cannot stall unrelated root capabilities.

Use one integration owner and named capability owners. Worktrees stay under
`.worktrees/`; build, runtime and evidence directories are isolated. Share exact
contract revisions and platform locks rather than mutable build outputs. Capture
uncommitted and untracked inputs: HEAD alone does not identify this workspace.

## Acceptance profiles and observability

Before implementing a slice, register a short acceptance profile containing:
consumer workflow/callsites, source/input hashes, semantic oracle, permitted
intentional differences, numeric/image tolerances, resource/work limits, benchmark
method and required evidence levels. Numeric performance thresholds are
calibrated from the frozen baseline before candidate comparisons, not invented
after observing results. Correctness, forbidden loading and ownership violations
have zero permitted violations.

Each required check reports **pass**, **fail** or **incomplete**. Not-applicable
lanes need a scope reason. Missing evidence cannot pass; parity failure invalidates
performance results. Intentional donor bug fixes get explicit revised oracles.

| Capability | Mandatory evidence for its claimed scope |
| --- | --- |
| P0 root/core | Build and artifact checks, exported-core execution, actual installed SRG client and dedicated-server smoke. |
| Pure G1/domain contracts | Deterministic/adverse JVM oracles and exported-artifact consumer; native adapter claims additionally need side-parity fixtures. |
| R0/R1/R2/R3 client services | Relevant state/output/lifecycle oracles, exported workflow, native development fixtures as useful, installed client scenarios; updated shared/common linkage needs server regression. |
| W0/W1/W2 owner services | Exact optional owner qualification, instrumented native server/world fixtures and client parity only where claimed. |
| W3 arrival | Installed client/server owner-callback ordering and failure fixtures. |
| A1/U1 | Their exact dependency/host presence and absence, native lifecycle and installed client behavior. |
| Consumer migration or full pack | Separate owner project, pinned inventory and real integration scenarios; full-pack/human acceptance is required only for those claims. |

Shader evidence includes wrong-thread and invalid-context attempts, failed
allocation/compile/link, nested A/B bindings while A closes/reloads, staging
failure, stale uniforms, failed dispatch and retirement drain. Compare documented
GL state before/after callbacks, including exceptions. Log requested/applied
generations without exposing unrestricted raw handles as public API.

Rendering evidence covers ordinary and adverse orientations/transforms, normals,
AO/lightmap/emissive, tint/alpha, facades, pipe connectivity, damage, transparent
ordering and item contexts. Include reload/world-retirement/supersession between
capture, preparation and emission. Use framebuffer regions plus numeric/state
assertions; a screenshot alone does not prove lifecycle correctness.

Spatial/world evidence includes negative seams, full AABBs at bounds, Y/Y+4096
identity, overflow-before-work, inside-origin/ties, same-world block edits and
cube replacement, placeholder air, an unavailable gap before a later hit,
exhaustion before a nearer obstruction, reentrant/foreign shape reads, cancellation
and overlapping interest. Count actual provider/load/generation calls and
traversal work. Arrival adds reconnect/respawn with the same UUID, world retirement,
late/duplicate callbacks, partial effects and cancellation after application.

Use passive bounded diagnostic snapshots and development-only detailed counters.
State identities and counts support lifecycle proofs; they must not introduce
unbounded logs or per-vertex allocation into the production hot path.

## Performance selection

Compare equal workloads on the exact Java 26/runtime/scene configuration. Freeze
primary and adverse cases, warmup, independent-process repetitions, noise bands
and regression rules in the profile. Record CPU distributions, allocation,
retained scratch/cache, compile/reload cost and relevant rebuild/frame latency.
Define maximum cache/scratch bytes and counts before accepting retention.

For mesh execution, aim for no mandatory allocation proportional to vertex
count in the warmed kernel; report per-draw setup, sink and rebuild costs
separately. Compare tiny and large meshes, cold/warm use, low/high material
diversity, frequent invalidation and concurrent workers. A precompiled plan must
justify its construction/retention cost, not merely win a warm loop.

Use JMH for CPU kernels and separate native instrumentation for rendering.
The existing parity timer is not a statistical benchmark. If CCL cannot run on
the same target, use a simple same-target reference implementation and explicit
behavior oracles; do not claim a cross-runtime speedup. Retain unfavorable
results and choose the simplest implementation meeting the registered budgets.
G1 GC/AOT/Vector experiments do not establish whole-game improvements by themselves.

## Candidate and handoff accounting

All 25 [world catalogue](world-compatibility-candidates.md) groups retain a
disposition without creating 25 new APIs:

| Groups | Disposition |
| --- | --- |
| W01 bounds, W15 full-coordinate identity | W0 minimal domain contracts, independent of local picking. |
| W02 nonloading reads, W03 residency, W04 collision admission | W1, only for the promoted caller/provider operation. |
| W08 landing search, W14 surfaces, W17 sparse sections, W19 region traversal, W20 world rays | W2 extensions as concrete callers require them. W19 fill/clone overflow repair remains owner work. |
| W05 teleport stages, W06 incarnation-bound requests, W07 dimension preflight, W09 respawn/bed, W10 command results | Conditional W3 protocol and owner compositions. |
| W11 spreadplayers, W12 End Gateway, W16 navigation identity, W22 beacons | Targeted owner investigations/repairs; OrthLib can supply proven shared primitives. |
| W13 portals, W18 entity snapshots, W21 navigation footprints, W23 environment facts, W24 domain sampling, W25 camera windows | Deferred until a named consumer demonstrates missing semantics. |

Every capability handoff includes exported examples, API/ownership contract,
behavior-map coverage, exact source/artifact/toolchain identities, accepted
profiles, limitations and direct migration notes. Root/core/matching adapters
use one release identity. Distinguish public, internal and experimental APIs;
new design freedom does not excuse undocumented breaking changes to OrthLib's
own consumers.

Reloaded owns its signature migration and final CCL removal. That final owner
gate requires no unresolved required obligation rows, source/binary/metadata/
dependency scans, refreshed installed-mod inventory and a real CCL-absent run,
including Fugue's conditional compatibility path. Third-party addons needing CCL
do not receive an OrthLib binary bridge. One-for-one replacement alone does not
reduce the audited minimal runtime's JAR count.

Preserve independent-versus-adapted source provenance and applicable notices.
The handoff records CCL's LGPL-2.1 source; a namespace change does not change
adaptation provenance. [NOTICE](../NOTICE) remains the current private project
license statement. Publication and release-license selection are separate work.
The original Signal installation is never modified or launched by these tasks.

## P0 execution packet

1. Preserve the full dirty baseline, build outputs and historical receipts in
   project-owned evidence. Establish an exact source inventory and Java 26
   distribution identity before isolated implementation work.
2. Set root/core/testkit toolchains, compiler release, test launchers and Gradle
   runtime to the pinned JDK 26. Update root/MUI `OrthLib-Java-Version` manifests,
   external consumer compilation and artifact inspection from major 69 to 70.
   Check minor versions too: reject unexpected preview bytecode until its feature
   and installed launch requirements are explicitly admitted.
3. Update `verification/inspect_infrastructure.py` and native launch/collection
   policy: the current tools hardcode Java 25 and Cleanroom 0.7.12-alpha. Have
   new runs read one exact target manifest; never rewrite old receipts to pass
   new validation. Update probe receipts and source inventories consistently.
4. Pin the selected latest loader/plugin, resolve dependency/native hashes and
   refresh the API seam map, including hidden userdev APIs. Check Java 26 final
   field mutation/Applet-removal behavior and the remapper/bytecode pipeline.
5. Add dedicated root/core/testkit qualification tasks and a root-only native
   fixture without MUI linkage. The current `check` requires `muiTest` and
   `assemble` builds MUI artifacts, so the aggregate build is not an independent
   root gate. Run the scoped checks, exported-artifact probes and existing root
   regressions, then `gradlew.bat build` as the combined integration check.
   Report an optional-lane failure explicitly; never label a failing aggregate
   build passed. A1 closes that adapter gate. Production classfiles and metadata
   must agree on Java 26; core stays free of native linkage and optional adapters
   stay absent from root/core.
6. Deliver a distinct installed-runtime launcher/collector. Record actual
   bootstrap route, loaded files, mappings, runtime flags and artifacts; reject
   accidental MCP/SRG mixing. Qualify root-only installed client and dedicated
   server in fresh directories. Keep userdev checks separately identified.
7. Record actual GL vendor/driver/profile/features and choose the feature floor
   from concrete R0/R1 operations before their API freeze. A shader capability
   can report unavailable explicitly; LWJGL version alone is not an OpenGL floor.
8. Emit the P0 receipt, then start R1 and R0 with their own registered profiles.
   A1 optional MUI qualification proceeds separately. Geometry pure oracles and
   world demand analysis need not wait on unrelated optional integration work.

Representation and algorithm experiments conclude with a recorded selection or
rejection before API freeze. Owner-seam gaps block only the dependent capability.
No missing evidence is converted into a success claim by completing this plan.

[cleanroom]: https://github.com/CleanroomMC/Cleanroom/releases/tag/0.7.14-alpha
[cg]: https://github.com/CleanroomMC/CleanroomGradle/releases/tag/0.23.0
[loader-build]: https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/build.gradle
[classfile]: https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/lang/classfile/package-summary.html
[final-fields]: https://openjdk.org/jeps/500
[applet]: https://openjdk.org/jeps/504
[structured]: https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html
[jep525]: https://openjdk.org/jeps/525
[vector]: https://openjdk.org/jeps/529
[lazy]: https://openjdk.org/jeps/526
[patterns]: https://openjdk.org/jeps/530
[g1]: https://openjdk.org/jeps/522
[aot]: https://openjdk.org/jeps/516
[jvms]: https://docs.oracle.com/javase/specs/jvms/se26/html/jvms-4.html#jvms-4.1
