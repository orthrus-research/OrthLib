# OrthLib master plan

Historical plan 1, superseded by [master plan 2](master-plan-2.md). Its Java 25+
policy is no longer current. See the [critique](master-plan-critique.md) for the
revision; the original input bytes are retained in the revision research record.

Draft for synthesis, 6 November 2026.

OrthLib will provide reusable contracts and native services for Minecraft 1.12.2
on current CleanroomMC. The next work combines its existing ownership, data and
presentation foundations with rendering, geometry and bounded world queries.
Each capability must solve a demonstrated consumer problem, preserve the owning
system's authority and carry evidence appropriate to its claims.

The platform policy below is settled by project direction. The capability
designs and milestone sequence are the proposed implementation plan. This draft
does not qualify a new runtime or begin consumer migrations.

## Platform policy

OrthLib targets **Java 25 and later, the latest released CleanroomMC, and the
LWJGL 3.x bindings supplied by that Cleanroom release**. Java below 25, LWJGL 2,
stock Forge, other loaders and superseded Cleanroom targets receive no support,
fallback implementation or compatibility facade. Using an inherited Forge API
shipped by Cleanroom does not create stock Forge support.

Java 25 is the initial language/API floor and production `--release` value.
Newer JDKs are qualified as explicit build/runtime combinations; `25+` does not
claim that an untested future VM already works. A later floor change must update
the declared requirement, artifacts and evidence together. The Java 26-only
direction recorded in the earlier CCL handoff is superseded by this policy.

“Latest” selects a target; builds use exact pins. Refresh official release
metadata at the start of a milestone and before delivery. If a new release
appears, preserve the in-progress evidence and open an upgrade checkpoint before
presenting the result as current-target support. Retained older receipts are
historical references, not a maintained compatibility matrix. Do not turn a
broad loader metadata range into an unsupported compatibility promise.

### Selected target

| Component | Target observed on 6 November 2026 | Current checkout or evidence |
| --- | --- | --- |
| CleanroomMC | **0.7.14-alpha**, commit `a2d896c13355371b8f7c9b6ed807166cc4b1b3a2` | Build remains pinned to 0.7.12-alpha until P0. |
| CleanroomGradle | **0.23.0**, commit `02fa296bd5efe96139f0dc0ff30e092348b7dabb` | Build remains pinned to 0.22.1 until P0. |
| Java | Minimum **25**; test 25 and the selected installed 26 distribution in P0 | Existing native receipts use Java 25. |
| LWJGL | Tagged loader declares **3.4.3**, with LWJGLY 2.3.0 | P0 must record resolved artifacts and loaded native libraries. LWJGLY's version is not the LWJGL version. |
| Gradle wrapper | Retain the existing exact 9.8.1 pin for P0 qualification | Changing it requires a concrete build need. |
| Optional MUI integration | Exact CleanroomMC MUI **3.1.6**, commit `f2aa7210f42ffae4458c6777f723a55546a772bc` | Requalify on the selected loader; do not infer support for another fork or version. |

The official [Cleanroom release][cleanroom-release],
[Maven metadata][cleanroom-maven] and [CleanroomGradle release][cg-release]
establish the release selection. The [tagged loader build][cleanroom-build]
establishes declared graphics dependencies. The current template uses Java 25
but still names an older build plugin; use the selected release's
[settings][cleanroom-settings] rather than copying every template value.
Exact queries, response hashes and template content are retained in
[the baseline record](../evidence/master-plan-baseline-20261106.json).

The OpenGL feature/profile requirement is a separate P0 decision. Record the
actual context and available capabilities, select the minimum needed by concrete
fixtures, and report unsupported capabilities explicitly. LWJGL 3.x alone does
not justify assuming OpenGL 4.x. Borrow the loader's context, capabilities and
native libraries; OrthLib does not own a window, render loop or alternate binding
installation.

## Existing foundation

| Family | Reuse in the next work |
| --- | --- |
| Presentation and animation | Immutable catalogs and snapshots, leased registration, reload epochs and absolute-time value sampling. Consumer assets, clocks and visual policy remain outside OrthLib. |
| Ownership and execution | Incarnation/revision guards, resource scopes, latest-request admission, bounded diagnostics, retry gates, rules and attempt-scoped transformation. |
| Data and persistence | Bounded bytes and decoding, exact native NBT adapters, explicit schema migration, original rejected-data retention and required-atomic file replacement. |
| Changes and quantities | Prepared reversible settings changes and exact partial-transfer/remainder accounting. These do not imply transactions over arbitrary game state. |
| Optional integration and test tools | MUI bindings, Minecraft image validation and a separate development test kit for parity, conservation and source-bound checkpoints. |

These are implemented in the current 0.3.0-dev worktree. The
[existing validation report](consumer-infrastructure-validation.md) distinguishes
JVM checks, MCP/userdev native checks and unqualified installed artifacts. P0
refreshes those boundaries on the selected platform; old test counts are not
new-target acceptance.

The CCL inventory identifies 186 importing Reloaded source files and 192
packaged classes referencing 42 CCL types. Render state, vertex operations,
transforms, cuboids and picking dominate. Its conservative closure of 258 CCL
classes overestimates implementation needs. Behavior fixtures and reusable
semantics determine scope, not the closure or donor class names. The transferred
[handoff](../.local/handoffs/ccl-replacement-20261106/HANDOFF.txt) and
[inventory](../.local/handoffs/ccl-replacement-20261106/inventory.json) remain
read-only reference inputs; reruns use new evidence directories.

## Architecture and ownership

| Layer | Responsibility | Dependency boundary |
| --- | --- | --- |
| `core`, `dev.orthlib.api.*` | Immutable definitions, identifiers, bounds, typed outcomes, budgets, ownership and pure computation | No Minecraft, GL, loader, MUI or consumer types. Existing ordinary Java dependencies remain explicit. |
| Common Minecraft services, `dev.orthlib.minecraft.*` | Native type conversion, NBT, owner-backed world observations and query admission | Cleanroom's shipped native APIs; no client class linkage. |
| Client services, `dev.orthlib.client.*` | Program resources, mesh emission, lighting integration, resource generations and native render adapters | Borrow Cleanroom services and context; initialize only through an explicit client host. |
| Optional integrations | Translate exact MUI or Cubature APIs into approved OrthLib contracts | Separate artifacts/source sets with exact external dependencies; absence must leave core/root usable. |
| `testkit` and fixtures | Contract oracles, failure injection, native scenes, benchmark/evidence collection | Development-only; excluded from production artifacts. |

Keep the current delivery shape: one root mod embeds core, a standalone core
artifact supports tooling, and optional integrations are installed only by their
consumers. New namespaces do not automatically require more runtime JARs.

Prefer sufficient shipped Cleanroom APIs, then inherited Forge APIs, then the
owning mod's public API. Before proposing a Mixin, record the exact absent
capability, attempted public seam, affected lifecycle and narrowly bounded hook.
Avoid renderer dispatcher replacement, enum injection and reflective access as
default architecture.

OrthLib owns `dev.orthlib.*` and `orthlib`. Reloaded owns machines, covers,
textures, material choices, render policy and specialized hit meaning. Cubature
owns residency, generation, tickets, authoritative arrival and packet delivery.
Signal owns its screens, catalogs and future migration. GuideGTR owns lesson
time, camera policy and presentation content. MUI owns widget and panel lifetime.
OrthLib must not take over these systems to share an appearance or utility.

## Modern implementation choices

| Choice | Intended use | Acceptance constraint |
| --- | --- | --- |
| Records, sealed outcomes and exhaustive handling | Small immutable definitions and explicit result states | Defensively own mutable arrays/collections; records alone are not deep immutability. |
| Validated plans and primitive execution | Compile repeated mesh/transform work once; separate static structure from dynamic instance inputs | Packed layouts remain internal. Avoid mandatory per-vertex objects, callbacks and repeated validation. Measure tiny and large workloads. |
| Explicit scopes and generation identity | Native resources, reusable plans and stale-result rejection | Check thread/context before mutation; distinguish logical retirement from physical cleanup. |
| Consumer-owned concurrency | Blocking preparation may use virtual threads; CPU work uses bounded admission and deliberate worker parallelism | World/GL access stays on the owning thread. Cancellation is cooperative; unused results still need cleanup. |
| Stable Java 25 context APIs | Consider `ScopedValue` for read-only nested diagnostics when it simplifies existing capture | It does not carry authority to mutate an owner or substitute for incarnation checks. |
| Scoped native staging | Evaluate LWJGL stack/direct buffers or Java `Arena` where profiling demonstrates a need | Document allocator, close thread and lifetime; no escaped stack pointers, borrowed-buffer frees or finalizer-driven GL calls. |

Virtual threads improve waiting-task concurrency rather than CPU speed;
see the [Java 25 guide][virtual-threads]. `ScopedValue` and `Arena` are stable
Java 25 APIs ([context API][scoped-value], [memory API][arena]). Structured
concurrency is still [preview][structured-concurrency] and the Vector API is
[incubating][vector-api] in this baseline. Keep experiments outside production
requirements until a deliberate platform decision admits them.

The loader already declares JOML. Evaluate that dependency for client transform
execution before adding a math dependency or maintaining a broad vector library.
Core exports only the small spatial contracts it actually needs. Native vectors
and AABBs remain sufficient at many Minecraft boundaries.

## Capability designs

### Shader and program resources

R1 supplies immutable source descriptions, bounded source/link diagnostics,
typed uniform layouts, program-generation handles and scoped use of a program.
The consumer supplies shader content and effect policy. Program ownership does
not imply ownership of framebuffers, global render state or the entire effect
pipeline.

Start with one owner per linked program bundle. Compilation intermediates have
explicit cleanup; callers borrow or lease a usable program and cannot dispose
another caller's resources. Share immutable source descriptions initially.
Shared compiled-shader caching is a later measured optimization with its own
ownership contract. `ResourceScope` currently assumes exclusive ownership and
must not silently become a reference-counting abstraction.

Reload stages a complete replacement, validates it, publishes on the context
thread and advances a generation. The default proposed policy retains the last
usable program on failure while reporting that it is stale relative to the
requested resources. A strict consumer may instead require an unavailable
result. Initial failure produces unavailable state. Retired handles cannot bind
or resolve uniform locations against the replacement generation.

Uniform layouts distinguish required and optional presence in a linked program.
Every active uniform receives an explicit value or a defined default for each
use, including optional inputs, so cached values cannot carry another caller's
state. Binding scopes restore their documented state on normal return,
nested calls and exceptions. Specify cooperation with native GL state caches;
reset-to-zero and whole-context snapshots are not default restoration policies.

Closing or replacing a program rejects future acquisitions immediately. An
already-active binding scope pins its native program until that scope exits;
retirement then runs on the context thread. Unpinned old borrowers become stale.
This deferred retirement needs an explicit service contract above the existing
exclusive resource scope. Nested use and restoration must not resurrect a
retired program.

Acceptance covers compile/link/allocation failures, callback failures,
wrong-thread operations, repeated reload/close, nested use, stale uniforms,
close/reload during active use, stale unpinned borrowers and actual native-object
retirement. The missing deletion
path found in the inspected CCL implementation motivates this capability but is
not a measured leak-rate claim.

### Geometry and spatial identity

G1 supplies immutable indexed shapes, typed hits, explicit transforms and a small
set of checked spatial identities/bounds. Define finite segment/ray domains,
zero-length behavior, inside-origin results, face/edge ties, stable shape order,
negative scales, normal transforms and singular-transform rejection before
choosing algorithms. Cover priority remains a consumer policy.

Preserve world coordinates in double precision and full integer XYZ identity
where applicable. Convert to float only at a documented local/render boundary.
Compact codecs declare their domain and reject overflow; three arbitrary 32-bit
coordinates cannot be represented losslessly in one 64-bit key. Bounds use
checked arithmetic and explicit inclusive/exclusive endpoints.

A local shape query has complete supplied geometry and can return hit or miss.
A world query additionally reports unavailable data, exhausted budget and
cancellation. These states must not collapse into miss or air. G1's pure tests
cover transformed intersections, deterministic ties, negative section seams,
large coordinates and client/server agreement on identical shape input.

### Mesh emission and lighting

R2 separates immutable geometry/material descriptions, opaque validated plans,
dynamic instance values and emission sinks. Plans may fuse operations and use
packed primitives internally. Atlas references and dependent plans carry
resource generations; reload must not silently reuse stale UVs.

Workers receive explicit safe observations and own their scratch buffers.
Scratch capacity and retention are bounded; shared mutable render state and
unbounded thread-local caches are excluded. GL upload/draw operations remain on
the context thread. Ordinary block emission has no artificial dependency on the
shader service.

Specify normal transformations, UV orientation, channel packing, color
multiplication/rounding, alpha, tint, AO, lightmap and emissive behavior. Preserve
native lighting authority and render-layer ordering. Benchmark layouts before
freezing internals; expose neither the donor operation hierarchy nor a storage
format chosen solely from a favorable microbenchmark.

R3 integrates these plans with sufficient native block/item model and rendering
seams. Representative contexts include machines, connected pipes and frames,
covers, facades, damage overlays, translucent layers and GUI/held/dropped items.
Particle and sprite helpers use native ownership where adequate. CCL bootstrap,
unused loaders/config/network helpers and description patches do not become
OrthLib features merely because they are present in the donor.

### Nonloading world observations

W1 combines G1 bounds/identity with explicit observations of known state,
unavailable data and outside-domain. Readiness describes a whole requested
volume; resident, generated, lit and delivered are different facts. Known air
and a missing/placeholder cube remain distinct.

The base native service uses sufficient Cleanroom interfaces. A separate
Cubature adapter translates its public provider/ticket semantics and is qualified
on the same selected platform. Optional temporary-interest leases delegate
acquisition/release to that owner. Bind each lease to its identity and captured
world incarnation; release must preserve overlapping and foreign interest.
OrthLib does not schedule generation or claim
that an XZ column proves an entity's head/support volume is usable.

World mutation or collision admission revalidates the observation/incarnation
on the owner thread. Native block shape callbacks may themselves read the world;
their allowed footprint and loading behavior must be part of the service
contract. Prove nonloading behavior through instrumentation before advertising
it for a particular operation.

### Bounded world queries and arrival

W2 builds reference-Y support/surface searches, loaded-only world rays and
consumer-demanded sparse region traversal on W1. A request names its domain,
loading policy, cell/step/allocation budgets and cancellation source. Define
results for unavailable gaps and exhausted searches. Check coordinate
differences/products and reject excessive work before allocation, traversal or
provider callbacks; keep native collision/material rules authoritative.

W3 adapts owner-reported arrival lifecycles after an authoritative completion
seam exists. Bind requests to entity/session and world incarnations, distinguish
accepted, pending, server-applied and client-acknowledged states, and handle
supersession and cancellation before mutation. A returned setter or observed
coordinate change cannot establish completion. Respawn, cross-dimension travel
and command reporting compose this protocol within their owning project.

Cubature's catalogued development snapshot lacks the required explicit
completion handle. W3 remains conditional on refreshing and resolving that
owner contract; W1/W2 can proceed independently.

### Presentation and consumer usability

Retain the existing presentation, animation and MUI responsibilities. U1 is a
conditional text-service extension for a named consumer: first assess the
selected Cleanroom release's shipped Kirino measurement/layout/rendering APIs.
Keep metrics and drawing paired, make font/reload ownership explicit, and test
native fallback as a pair. Content, fonts, shaping requirements, layout policy,
input and screen navigation stay with the consumer. Do not create another UI
framework merely to expose the rendering work.

Examples are deliverables for every promoted capability: minimal public API
usage, ownership/disposal, failure handling, reload and relevant side/thread
rules. Compile examples against exported artifacts. Keep native bridges small
enough that downstream authors can see which behavior they still own.

## Milestones and dependencies

Milestones describe deliverables, not time estimates. All new milestones start
pending. Existing infrastructure remains the baseline to preserve.

| Milestone | Deliverable | Depends on | Exit condition |
| --- | --- | --- | --- |
| P0 Platform and behavior baseline | Exact latest platform lock, refreshed native API map, preserved source/artifacts and representative fixture specification | Current worktree inventory | Fresh build/core execution; installed client and dedicated-server baseline; context/dependency receipts; explicit unsupported-target policy; baseline fixtures and comparison budgets fixed. |
| R1 Shader resources | Owned programs, typed uniforms, scoped binding and reload generations | P0 | Native lifetime/failure/reload fixtures and an exported consumer example pass. |
| G1 Geometry and identity | Indexed shapes, hits, checked bounds/keys and transform semantics | P0 | Deterministic and adverse geometry/codec oracles; native boundary and side-parity probes. |
| R2 Mesh and lighting | Compiled plans, emission sinks, bounded scratch and lighting contracts | P0, G1 | Output parity or documented correctness changes, adverse allocation/timing results, resource-generation checks. |
| R3 Native rendering | Block/item integration and consumer fixtures | R2; R1 for shader effects only | Installed client captures and state/lifecycle assertions across the declared rendering matrix; dedicated server remains clean. |
| W1 World observations | Full-volume readiness, nonloading observations and optional owner bridge | P0, G1; refreshed owner API for Cubature bridge | Instrumented zero-load cases, placeholder/seam/unload tests and owner-thread revalidation. |
| W2 Bounded queries | Support/surface queries, world rays and justified sparse traversal | W1 | Explicit unavailable/exhausted results, bounded allocation, cancellation and native world fixtures. |
| W3 Arrival integration | Owner-reported request/application/acknowledgement protocol | W1 and authoritative owner completion seam; W2 where placement search is used | Native client/server ordering, reconnect/respawn/incarnation and exactly-once effect scenarios. |
| U1 Text integration | A narrow measured/drawn text service if a consumer demonstrates a gap | P0 and consumer requirements | Paired layout/drawing/reload and fallback evidence against shipped Kirino APIs. |
| D1 Capability handoff | Versioned API/examples, exact artifacts, capability receipts and migration map | Each capability's exit condition | An external consumer fixture uses the artifact without donor/core dependency inversion. |

```mermaid
flowchart TD
    P0[Platform and fixtures] --> R1[Shader resources]
    P0 --> G1[Geometry and identity]
    G1 --> R2[Mesh and lighting]
    R2 --> R3[Native rendering]
    R1 -. shader effects .-> R3
    G1 --> W1[World observations]
    W1 --> W2[Bounded queries]
    W1 --> W3[Arrival integration]
    W2 -. placement searches .-> W3
    Owner[Owner completion contract] --> W3
    P0 -. consumer demand .-> U1[Text integration]
    R1 --> D1[Capability handoffs]
    G1 --> D1
    R2 --> D1
    R3 --> D1
    W1 --> D1
    W2 --> D1
    W3 --> D1
    U1 --> D1
```

First complete P0, then R1 as the first complete native capability. G1 design
and pure oracles can run in parallel with R1 after the baseline is frozen. R2/R3
form the main CCL replacement effort; W1/W2 are a parallel workstream with their
own owner fixtures. W3 and U1 enter implementation only when their concrete
dependency/consumer conditions are satisfied. D1 is per capability and does not
require every optional workstream to finish.

Delegate by capability with one integration owner. Independent work uses
`.worktrees/`, separate build/runtime/evidence directories and explicit artifact
inputs. Contract decisions and changed shared types are reviewed together before
dependent implementations diverge. Preserve the current dirty worktree's exact
contents; a Git HEAD alone cannot identify its baseline.

## World candidate disposition

The [25-group catalogue](world-compatibility-candidates.md) is consolidated below.
Every row has a primary disposition; promotion still requires a refreshed owner
revision and a real consumer fixture.

| Catalogue groups | Plan disposition |
| --- | --- |
| W01 bounds, W15 full-coordinate identity | G1 shared core foundation. |
| W02 nonloading reads, W03 full-volume residency, W04 collision admission | W1 common/native services and optional Cubature bridge. |
| W08 landing search, W14 purpose-specific surfaces, W17 sparse sections, W19 bounded region traversal, W20 world rays | W2 shared query contracts. Sparse section traversal requires demonstrated demand. W19 fill/clone overflow repairs remain owner work. |
| W05 teleport stages, W06 incarnation-bound requests, W07 dimension preflight, W09 respawn/bed, W10 command outcomes | W3 owner-backed arrival protocol and consumer compositions. |
| W11 spreadplayers, W12 End Gateway, W16 navigation node identity, W22 beacon queries | Targeted Cubature/native-owner investigations and repairs; OrthLib may supply checked keys or query primitives. |
| W13 portals, W18 entity snapshots, W21 navigation footprints, W23 environment facts, W24 domain sampling, W25 camera windows | Deferred until a named consumer demonstrates a gap in sufficient native/owner APIs. |

## Acceptance and evidence

Every milestone records source state including uncommitted files, exact dependency
and artifact hashes, toolchain, fixture inputs, expected outcomes and retained
failures. A capability is accepted only for the scenarios and platform it ran.
Use this evidence ladder without collapsing its levels:

| Level | Required evidence |
| --- | --- |
| Source and artifact | API ownership review, truthful provenance, exact classfile/dependency checks, core isolation, optional-adapter separation, no accidental donor linkage. |
| Standalone | Focused deterministic oracles, negative/failure cases and an external exported-core consumer in fresh JVMs. |
| Native development | MCP/userdev fixtures for debugging native seams, reload and resource ownership. |
| Installed runtime | Actual SRG/installable artifacts in fresh project-owned Cleanroom client and dedicated-server runs; native libraries, context, logs and artifact identities recorded. |
| Consumer integration | Representative downstream behaviors on delivered artifacts, including optional adapters present/absent. The consumer project owns migration and its tests. |
| Full pack and human acceptance | Separately named pack contents, real interactions and acceptance scope. Scoped native scenes do not establish this level. |

### Required fixture families

Rendering fixtures cover all face/UV orientations, nonuniform/reflected
transforms, tint/alpha, AO/lightmap/emissive differences, partial occlusion,
facades, connected pipes, covers, damage overlays, transparent ordering and all
item contexts. Add repeated reload/disposal, wrong-thread calls, callback and
compile/link failures, stale handles, resource exhaustion and dedicated-server
classloading. Capture actual framebuffer regions alongside numeric assertions.
Record intended correctness changes separately from visual parity.

Spatial fixtures include full AABBs crossing legal bounds, negative cube seams,
Y values around signed packing limits and Y/Y+4096 identity pairs, large-coordinate
precision, zero/parallel rays, ties and inside-origin hits. World fixtures add
known air, missing/placeholder data, stacked caves, liquid/support rules,
all-air/all-solid volumes, unload between observe/apply, cancellation and budget
exhaustion. Instrument loading/generation entry points for nonloading claims.
Lease fixtures cover overlapping/foreign interest, cancellation, wrong-thread
close and world retirement. Overflowing-volume requests must prove zero provider
calls, loading and traversal.

Arrival fixtures include immediate/deferred/same-position requests, A completing
after B, world retirement, same-UUID respawn/reconnect, denied travel and
cancellation before mutation. Verify server application separately from client
acknowledgement and count actual owner effects. Preserve travel veto/events and
nonstandard dimension movement factors through the owning transfer lifecycle.

### Performance decisions

Set corpus, invariants and regression budgets before comparing results. Require
equal work and output or a documented intentional correction. Benchmark cold
construction, warm use, small and large inputs, low/high material diversity,
reload-heavy cases, dense rebuilds and concurrent workers. Include cases where
precomputation costs more than it saves.

Record allocations, retained caches/scratch, CPU distributions, rebuild latency
and native-object lifetime. Use warmup and fresh-process repetitions; retain
environment and GPU/driver/context details. JMH is suitable for isolated CPU
kernels; native frame/rebuild measurements require separate instrumentation.
The existing testkit parity timer alone is not a statistical performance result.

A baseline CCL consumer used for timing must run under the same selected
platform and scene. If it cannot, retain the incompatibility and establish a
behavior oracle from explicit semantics and fixtures; do not claim speedups from
different-runtime comparisons. Select layouts and optimizations from the full
corpus. No FPS, memory or startup improvement target is asserted before P0 fixes
meaningful workloads and budgets.

## Delivery and API evolution

Each D1 handoff supplies a capability/version map, public examples, source and
artifact identities, runtime requirements, native receipts, benchmark methods
and explicit gaps. Consumer public-signature changes and migration order are
documented alongside it. Use one authoritative release identity across core,
root and matching optional adapters.

OrthLib designs its own API without CCL or Signal facades. This does not make
its own contracts disposable: classify public and internal APIs, document
intentional breaking changes and provide direct migration notes for actual
consumers. Existing 0.3 development contracts may change through that process.
Do not expose experimental packed storage, borrowed native handles or mutable
execution internals as stable addon contracts.

Reloaded performs final migration and CCL removal in its own project. Completion
there requires source/binary/metadata/dependency scans, a refreshed full installed
mod inventory and a real CCL-absent run, including the conditional Fugue mixin
path. Third-party addons needing CCL remain a downstream compatibility issue;
OrthLib does not supply a binary bridge. The audited minimal profile swaps one
library JAR for another; a JAR reduction occurs only in a stack already using
OrthLib with no remaining CCL consumers.

Preserve the distinction between independently implemented and adapted source.
The handoff records CCL's LGPL-2.1 provenance; record any actual adaptation and
its applicable notices explicitly. Do not call source-informed work a verified
clean-room separation process. [NOTICE](../NOTICE) continues to describe the
current private project and unselected public release license. License selection
and publication remain separate release decisions.

## Decisions to resolve during implementation design

| Decision | Owner and deadline | Starting position |
| --- | --- | --- |
| OpenGL feature/profile floor and supported environment matrix | P0 platform integration | Derive from concrete native scenes and selected loader capabilities. |
| Exact JDK vendor/patch combinations and optional MUI viability on latest loader | P0 platform integration | JDK 25 floor plus selected installed JDK 26; MUI retains exact existing pin pending qualification. |
| Required loader metadata and unsupported-target rejection | P0 platform integration | Enforce the selected target without maintaining older fallback paths; metadata breadth is not support breadth. |
| Uniform completeness, reload failure and program borrowing rules | R1 API design | Owned bundles, complete required inputs, generation checks and explicit stale-last-good policy. |
| Geometry numeric/tie conventions and shared world identity types | G1 API design | Deterministic typed results, full coordinate identity and explicit local/world distinction. |
| Mesh representation and worker scratch bounds | R2 measured prototypes | Immutable public plans; internal layouts selected using ordinary and adverse workloads. |
| Cubature completion and observation seams | W1/W3 with the owner project | Reuse sufficient provider/ticket APIs; keep W3 conditional on authoritative completion. |
| Text-service consumer and missing native capability | U1 intake | Existing Kirino/native APIs first; consumer owns assets and UI policy. |
| Public release licensing and distribution | Release preparation | Preserve current notices and adaptation provenance; no publishing setup in this plan. |

## First implementation packet

P0 is the next executable packet after synthesis:

1. Preserve the resident worktree's complete source/configuration inventory and
   existing artifacts/receipts. Create an isolated project worktree only from a
   state that includes the intended local baseline, not HEAD alone.
2. Refresh official releases and pin the selected Cleanroom/Gradle plugin pair;
   keep Java release 25. Resolve and record actual loader, LWJGL/native, Kirino
   and optional integration identities. Refresh the native API seam map,
   especially APIs hidden from current userdev.
3. Run `gradlew.bat build` and exported-artifact checks on the selected JDKs.
   Fix baseline incompatibilities while retaining ownership and module boundaries.
4. Qualify installed root artifacts in fresh client/server directories, then the
   optional MUI adapter separately. Record the actual OpenGL capability matrix
   and unsupported-target behavior.
5. Freeze representative shader, machine/pipe/item and geometry fixtures with
   deterministic expectations; specify the world observation fixture set and
   refresh its owner references. Establish comparison budgets before measuring.
6. Publish a local P0 receipt and final R1/G1 contract decisions. Begin the R1
   implementation with a complete exported example and native failure/lifecycle
   harness, while G1 proceeds independently where its contracts are settled.

Implementation tasks are issued from these milestone contracts. They must not
modify or launch the original Signal installation, silently migrate consumers,
or carry historical acceptance forward to new artifacts.

[cleanroom-release]: https://github.com/CleanroomMC/Cleanroom/releases/tag/0.7.14-alpha
[cleanroom-maven]: https://maven.cleanroommc.com/com/cleanroommc/cleanroom/maven-metadata.xml
[cg-release]: https://github.com/CleanroomMC/CleanroomGradle/releases/tag/0.23.0
[cleanroom-build]: https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/build.gradle
[cleanroom-settings]: https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/settings.gradle
[virtual-threads]: https://docs.oracle.com/en/java/javase/25/core/virtual-threads.html
[scoped-value]: https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/ScopedValue.html
[arena]: https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/foreign/Arena.html
[structured-concurrency]: https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html
[vector-api]: https://docs.oracle.com/en/java/javase/25/docs/api/jdk.incubator.vector/jdk/incubator/vector/package-summary.html
