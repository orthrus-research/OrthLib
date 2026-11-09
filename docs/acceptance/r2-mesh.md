# R2 mesh execution acceptance profile

Registered on 6 November 2026 before private kernel implementation. The target is
the exact Java 26 platform in `verification/platform.json`. R0's installed live
chunk capture, worker emission and publication gate must pass before any
production mesh API is frozen. The first R0 finite-view pass alone is insufficient.

## First consumer and native ownership

The first workflow is a machine body face and overlay, from the reviewed Reloaded
`MetaTileEntityRenderer.renderBlock` / `MetaTileEntity.renderMetaTileEntity` path.
The exact read-only caller files and hashes are in
[`consumer-inputs.json`](../../verification/mesh/consumer-inputs.json).
The consumer selects geometry, material, facing, render layer, tint, damage and
cover policy. OrthLib may validate immutable geometry/material descriptions,
prepare an opaque generation-bound representation and emit into a native sink
borrowed for exactly one host rebuild. It does not own a renderer, atlas, world,
executor, chunk request or global GL state.

Use the shipped `IBakedModel` / `BakedQuad` and
`BlockModelRenderer.renderModelFlat` / `renderModelSmooth` paths where sufficient.
They already supply native block lightmap, AO and model emission. Native BLOCK
vertices lack a normal attribute: retain face/normal semantics in the model and
use the appropriate native item format when item normals are required. Do not
silently squeeze an item format into a block buffer. A custom callback is admitted
only with explicit allowed attributes, execution thread, read footprint and cost.

R2 needs one independently expressed usage pattern as well as the real machine
face. The provisional second pattern is a small caller-defined plate with its own
material and transform, using the same exported construction/emission workflow.
It does not impose consumer cover priority or model registration policy.

## Ownership and admission

1. Capture the native request, world incarnation, atlas/resource generation and
   permitted view. A live native view is not an immutable snapshot. Classify
   native rebuild-worker callbacks separately from owner-thread callbacks.
2. Prepare immutable CPU data only. All counts/products are checked before
   allocation. Worker output/scratch has an explicit owner and bound; no global
   cache or unbounded thread-local array is permitted.
3. Recheck identities at emission/publication. A cancelled, superseded, retired
   world or changed atlas rejects before writing into a newer borrowed buffer.
4. The host begins and finalizes its buffer and owns upload/draw order. The library
   neither closes nor recycles the native buffer and performs no worker GL calls.
5. Release owned staging on success, rejection, cancellation, callback exception
   and failed dispatch. Borrowed atlas/model/world resources remain owner-managed.

The native fixture must include supersession and resource/world retirement
between capture, preparation and publication. Instrument native callback threads,
buffer writes/finalization and upload; checking an unrelated token alone does not
prove that the actual native request was rejected.

## Exploratory dynamic-kernel comparison

`verification/mesh/profile.json` is the machine-readable registration. Its private
prototype compares an ordinary immutable-record scalar reference with interleaved
and split primitive plans. All produce identical packed seven-int block-like
vertices for the admitted machine faces. The plan may precompute static UV/color
data, but instance translation, color modulation, AO and supplied light values
remain dynamic. Native AO acquisition is not benchmarked or reimplemented here.

This prototype is not the production execution path. The implemented mesh plan
uses native ITEM-format baked quads and native lighting. Consequently, no full
comparative timing of this dynamic BLOCK-like kernel is scheduled and its layout
cannot select production internals. The actual native-plan comparison is separately
registered in [`native-plan-profile.json`](../../verification/mesh/native-plan-profile.json).

Counts are 1, 6, 64 and 4096 quads with catalogs of one or 32 materials. Effective
used material diversity is the smaller of face count and catalog size. Warm emission,
preparation plus first emission, preparation alone and one-in-four invalidation
are separate equal-output workloads. One and four worker cases use independent
output arrays and share only immutable prepared input. The concurrent subset uses
6 and 4096 faces with 32 materials. State setup and returned array references
prevent constant-folding and dead-code benchmark shortcuts; there are no mandatory
per-vertex objects in the prepared hot path.

Limits are 16,384 faces, four vertices each, absolute local coordinate/UV at most
4096, local translation at most 16,384, 4 MiB primitive plan payload and
1,835,008 bytes output per worker; four workers may retain at most 7,340,032 output
bytes. Concurrent invalidation has at most five installed plans (one shared
initial plan and four worker replacements), plus four in-flight replacement plans
before assignment: nine reachable plans and a 36 MiB combined primitive-plan
payload budget including staging. These are payload bounds, not total retained heap.
Object and array headers must be accounted separately before selection. Scratch
is explicit, never a thread-local cache. Common immutable source admission and
worker output/dynamic-input construction are outside each timed operation; plan
preparation starts from the same already-admitted source. Native sink allocation,
borrowed buffer capacity and draw setup costs are reported separately before
implementation selection.

JMH 1.37 uses three independent forks, five 500 ms warmups and five 300 ms
measurements, average nanoseconds per whole operation, fixed 512 MiB G1 heaps and
the GC allocation profiler. Timings run only in an agreed quiet window; the
receipt records CPU, JVM flags, dependency/source hashes and raw JMH distributions.
The declared benefit threshold is 10% with nonoverlapping 99.9% intervals. A
registered adverse regression exceeding both 15% and 50 ns rejects a blanket
optimization. Relative errors above 20% or overlapping intervals are inconclusive.
Per-fork drift above 15% also makes a row inconclusive: compare the first-two and
last-two measurement means, relative to the first-two mean, across every fork.
Warm emission must have no vertex-count-dependent allocation; any nonzero fixed
profiler floor is explained rather than rounded away.

Before any comparative timing, a separate DIRECT warm-emission calibration runs
1, 7 and 4096 faces with a 32-entry material catalog, three forks, five 1-second
warmups and six 500 ms measurements. All three rows must have relative confidence error
at most 20% and maximum per-fork first/last drift at most 15%. A failed calibration
is retained and blocks comparison for that run. Any changed calibration protocol
must be registered before a fresh run; comparative results cannot be used to tune
these thresholds. The seven-face case includes nonunit bounds and DOWN UV
mirroring, while dynamic inputs alternate large negative-origin subtraction,
tint and heterogeneous AO/light values. This calibration was added before any R2 timing after an
independent experiment exposed a small adverse-input calibration transient. Its
cause was not established.

Correctness precedes timing: every packed output word must agree, six face
windings and channel rounding have independent oracles, large/negative origins
subtract as integer/long values before local conversion, input mutation cannot
change a plan, and invalid/stale admission must leave an output sentinel intact.
Zero numeric, identity, ownership or bounds failures are accepted. Caller lists
must remain stable during admission; bounded exact-count copying still rejects a
changed count without trusting an arbitrary caller `toArray` allocation.

The reference is independently authored on the same target. No CCL implementation
is copied or timed on a different runtime. Private CPU results do not establish
native renderer speed, whole-game improvement or a production API decision.

The preserved `r2-kernels-001` preparation passed 13 independent oracle groups,
including complete vertex-word parity, native-input conversion bounds, hostile
collection admission and concurrent distinct sinks. Its three DIRECT calibration
rows passed: relative confidence errors were 0.42%, 0.38% and 2.40%, with maximum
per-fork drift 0.38%, 0.68% and 3.93% for 1, 7 and 4096 faces. The exact source
archive and raw JMH results (run `r2-kernels-001`) were kept locally and are not
published. These are
calibration observations only, not a comparison or an optimization claim.

JMH's official [constant-folding example](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_10_ConstantFold.java),
[benchmark-mode example](https://github.com/openjdk/jmh/blob/1.37/jmh-samples/src/main/java/org/openjdk/jmh/samples/JMHSample_02_BenchmarkModes.java)
and [GC profiler](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/profile/GCProfiler.java)
are the measurement references; the prototype is not copied from those examples.

## Native completion and R3 expansion

R2 acceptance requires exported-artifact consumers, ordinary/adverse numeric
oracles, exact installed native machine-face output and lifecycle checks, and a
measured choice that includes creation and retention costs. Acceptance remains
conditional on every required native and performance gate passing. The subsequent
qualified decision below and [mesh report](../mesh-validation.md) record those
completed gates; this paragraph retains the original acceptance rule.

### Qualified native plan and implementation choice

The production implementation is documented in
[mesh execution](../mesh-execution.md). The frozen `qualification-mesh-01` build
passed 349 JVM tests and emitted 22 artifacts. Its exported MCP artifact is
`orthlib-0.5.0-dev-mcp.jar`, SHA-256
`945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b`.
The installed `mesh-native-01` fixture passed 46 checks over seven actual native
requests and retained two screenshots. Exported consumers separately passed 36
pure checks per core/embedded artifact and 12 root capture/result checks. Those
receipts establish their respective build, API and installed-native boundaries;
they are not full-pack or human acceptance.

The actual native-plan run is `native-plan-002`
([record](../../evidence/mesh/qualification-20261106/cpu/native-plan-002.json)), with exact
source, dependency, compiled-class, platform and exported-artifact identities.
Its preparation passed 434,224 oracle assertions and 22 runner admission tests.
Calibration passed all three registered rows. All 16 packing rows and both
four-worker native-quad pipe rows passed the fixed stability gates; 11 of 12
exported-plan boundary rows passed. Six-quad selection remains inconclusive:
its maximum per-fork drift was 15.91%, exceeding the registered 15% limit.
The attempt and raw measurements remain preserved without a rerun or threshold
change. Full tables and receipt bindings are in the
[native-plan result](../../verification/mesh/native/results/native-plan-002.md).

Retain shipped `UnpackedBakedQuad.Builder`/`LightUtil` construction for current
R2. The private direct ITEM candidate meets the registered construction-stage
benefit in all eight comparisons, with candidate/reference time ratios of
0.069 through 0.412 and lower temporary allocation. It is a qualified faster
stage candidate, not a measured whole-plan or game improvement. Both strategies
retain the same final packed native graph and use the same emission path.
Actual exported six-quad plan preparation measured 3.90–4.42 microseconds;
the 4,096-quad stress case measured 2.46–2.47 milliseconds. No adopter preparation
frequency or budget establishes a need to replace the sufficient shipped API.
The candidate remains available for a future explicitly scoped whole-plan
comparison if such a need appears; no production packing optimization is adopted.

Retained owned plan graphs measured 1,624 bytes for six quads, 705,152 bytes for
4,096 quads and 2,818,688 bytes at the 16,384-quad limit. The completed old/new
plan union at that limit is 5,637,376 bytes. That union is a publication-stage
observation, not maximum construction heap. Native builder, geometry scratch,
material resolution and bucket/copy staging are accounted separately in the
result. Allocation per operation is distinct from retained memory. Native
`BakedQuad.pipe` into the recording consumer allocates approximately 56 bytes per
quad; selection allocates 16 bytes per result. Neither is a zero-allocation
claim or a measurement of installed `BlockModelRenderer` emission.

The separate [native phase-cost profile](r2-native-costs.md) covers actual
borrowed-buffer flat/smooth emission, native chunk CPU work and publication
latency. Its `qualification-mesh-costs-02` / `mesh-native-costs-01` run passed all
47 collector checks after a fresh 349-test build, with unchanged production root
and MCP artifact bytes. The qualified source digest is
`dddfbfb9cbd24f68c0e72f57cd7762fd5f2d369b4be5306ddb6a10718e25a464`.
The [qualification handoff](../mesh-validation.md) binds its separate exact
receipt and collection alongside the original native/API and CPU evidence.
These native intervals are observations from a correctness workload, not a
steady-state comparison. Many short thread-CPU samples are zero because of the
coarse clock; they do not establish zero work. JMH native-class execution does
not substitute for these installed phases, and neither lane proves full-pack
acceptance.

R3 extends this same contract rather than introducing a donor operation hierarchy:
its detailed row registry is the separate [R3 coverage profile](r3-coverage.md).

| Required behavior | Required native evidence |
| --- | --- |
| Face orientation, reflection and nonuniform transform | Positions, winding, face/normal direction, UV orientation and culled output for all six directions. |
| Color, tint, alpha and rounding | Exact packed-channel arithmetic, native tint ownership, framebuffer regions including fractional alpha. |
| Flat light, AO, lightmap and emissive | Native lit neighborhood, asymmetric occlusion, lightmap words and emissive interior values; no ambient-light substitution. |
| Machine base and overlay | Consumer-composed layers, facing and material changes, atlas reload and unchanged borrowed texture lifetime. |
| Pipe body and connections | Every declared connection mask/size and end-cap policy with deterministic geometry; consumer owns connectivity. |
| Covers and facades | Consumer-selected geometry/state/material, proper render layer, occlusion/damage behavior and bounded native view callbacks. |
| Damage | Native atlas damage sprite, exact target geometry and correct depth/blend behavior. |
| Transparent ordering | Native layer/sort owner preserved; overlapping surfaces and reversed camera order with pixel/depth evidence. |
| GUI, held and dropped items | Each actual native item transform, normals, lighting and GL restoration in its own context. |
| Shader-effect rows | R1 resource/binding contract plus corresponding output/lifetime tests; ordinary block meshes do not require shaders. |
| Resource/request/world lifetime | Reload, supersession and retirement between phases; no stale publication, late write or leaked owned staging. |

Every required behavior-map row must link its exact consumer occurrence/signature,
disposition, acceptance fixture and evidence status. Native sufficiency, consumer
helper or deletion is a valid disposition only when supported by its behavior;
an occurrence scan or a passing generic cube is not R3 completion. Reloaded's
signature migration, final CCL absence and full-pack acceptance remain owner work.
