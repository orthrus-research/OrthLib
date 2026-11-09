# R2 mesh qualification

The mesh candidate qualifies the registered R2 machine/body-overlay and independent
plate slice. Aggregate builds, structural audit, exported consumers, installed
correctness and native cost observations pass; common-server, R1 and MUI
regressions pass on the same production artifacts. The measured selection retains
the shipped native builder. This report preserves the original R2 checkpoint;
subsequent [R3 reconciliation](acceptance/r3-final-reconciliation.md) and the
[Master Plan 2 handoff](master-plan-2-completion.md) record the later library
closure and exact current qualification boundaries.

The [summary](../evidence/mesh/qualification-20261106/summary.json) and
[file index](../evidence/mesh/qualification-20261106/index.json) retain copied
receipts, logs and captures with their original paths and hashes. Full source
archives, launch inputs, class/native-load logs, native save and artifacts were
kept in the qualification snapshot `qualification-mesh-01` and the separate
instrumentation snapshot `qualification-mesh-costs-02`, both retired on 8 November 2026 and archived outside the repository ([workspace notes](workspace.md)).
Raw CPU measurements and their source archive were kept locally and are not
published; [native-plan-002](../evidence/mesh/qualification-20261106/cpu/native-plan-002.json)
records their identities.
No earlier `0.5.0-dev` artifact's native qualification is transferred by its
version label.

## Exact candidate and passed gates

This generation uses Temurin `26.0.2.1+1`, Cleanroom `0.7.14-alpha`,
CleanroomGradle `0.23.0` and the loader's LWJGL `3.4.3` artifacts. Production
classes use ordinary Java 26 classfile `70.0`, without preview flags. The initial
correctness generation's 271 source entries have digest
`2e97b2ad2691723aad3f23b3e0d7ea7d596c3d7595a47b8c19669585cfc16dad`.

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Root SRG `orthlib-0.5.0-dev.jar` | 354562 | `8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390` |
| Root development JAR | 350258 | `945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b` |
| Core JAR | 235382 | `1f0d1ed91a6fff90295b6c3896b8a5577e722bca5a7ac3f2ab3c6649b254121f` |
| Initial installed mesh probe | 59196 | `ceb20fae3ffd02d8728b741d27608dc76d54346e15109059d30d72a4942059e0` |
| Installed native-cost probe | 67268 | `59fd790f85ee1c595925495440419fb44575309b46a6f4e21550a8c1bb509b5e` |

The [forced build](../evidence/mesh/qualification-20261106/build/build.json)
passes 349 tests: 255 core, 74 root/client, 11 testkit and nine MUI. It records
22 freshly produced artifacts, executed test tasks and unchanged source. The later
[instrumentation build](../evidence/mesh/qualification-20261106/native-costs/build/build.json)
repeats those 349 tests and 22 artifacts against 274 source entries, digest
`dddfbfb9cbd24f68c0e72f57cd7762fd5f2d369b4be5306ddb6a10718e25a464`.
The twelve changed source paths are confined to the mesh fixture and its harness.
Only the two mesh-probe archives change; every production artifact is byte-identical.
The earlier source snapshot, tests and native receipts remain preserved. The
[Class-File API audit](../evidence/mesh/qualification-20261106/classfiles/receipt.json)
passes structural policy checks over 479 archive class entries. That audit does
not initialize game classes, perform full JVM verification or prove runtime
absence of dynamic reflective dependencies.

The [exported consumer receipt](../evidence/mesh/qualification-20261106/consumer/receipt.json)
passes 36 pure geometry/material checks against each of the standalone core and
embedded-core exports, then 12 independent root data checks. Its separately
compiled native workflow covers baking, model borrowing, selection, flat/smooth
emission and retirement using exported APIs and admitted native compile JARs.
The executed root stage only exercises public capture/emission data constructors;
it does not execute baking, identity assessment or native writes. Native compile
dependencies are absent at runtime, and no Minecraft/Forge/LWJGL classes load in
these three standalone stages.

## Installed scene and native output

The [installed collection](../evidence/mesh/qualification-20261106/native/collection.json)
passes all 46 registered assertions and retains two captures. The fixture installs
only the root and its standalone mesh probe into a fresh isolated integrated
world. Actual process, source, SRG mapping, artifact origins and loaded libraries
match the admitted inputs. The client ran on Windows 11 x64 with an NVIDIA RTX
3060, driver `610.88`, and OpenGL `4.6` compatibility profile.

The scene uses a six-face machine body, one overlay quad and an independently
constructed six-face thin plate. The fixture owns registry IDs, model adapters,
layer selection and the asymmetric stone/light neighborhood. OrthLib prepares
the exported descriptions through shipped native model builders; native
`BlockModelRenderer` supplies BLOCK output, AO and packed light. ITEM input
normals/padding are never interpreted as BLOCK lightmap words.

VBO readback identifies 24 machine-body vertices and 24 plate vertices within
their respective geometry bounds. The separate CUTOUT overlay is exactly four
vertices, 112 bytes. The recorded 31,584 uploaded bytes and 1,128 lit vertices
describe the whole tested SOLID chunk, including surrounding terrain; they are
not the OrthLib mesh's retained size or isolated output cost. The smooth/flat
direct-emission comparison finds 15 differing vertex colors in the asymmetric
native neighborhood.

The [world capture](../evidence/mesh/qualification-20261106/native/screenshots/mesh-world.png)
shows Minecraft's normal renderer drawing the body, plate and neighborhood.
It is not a draw of the fixture-owned private VBO. Separate VBO readback, model
callback and lifecycle evidence establish that native chunk's integration.
Screenshots supplement numerical oracles and do not establish performance or
human visual acceptance.

## Request, atlas and world lifetime

All seven attempts capture on client thread 3 and prepare on actual native
workers 60 or 61 without a current GL context. The observed publication callback
delegates unconditionally to the native implementation; it does not hide stale
publications. Actual host task cancellation is independent of OrthLib's typed
admission result.

| Request | Native case | Direct-emission result after invalidation | Publication |
| --- | --- | --- | --- |
| 1 | Baseline | Initial and post-exception recovery calls each write 24 vertices | Publishes on client thread |
| 2 | Superseded after CPU completion | `Rejected(REQUEST_CHANGED)`; all 112 sentinel bytes unchanged | None |
| 3 | Current replacement | Writes 24 vertices | Publishes on client thread |
| 4 | Old atlas after real reload | `Rejected(ATLAS_CHANGED)`; all 112 sentinel bytes unchanged | None |
| 5 | Current atlas generation | Writes 24 vertices | Publishes on client thread |
| 6 | Native lighting callback cancels its actual task | `Invalidated(REQUEST_CHANGED, 24)`; host discards written buffer | None |
| 7 | Retired native world | `Rejected(WORLD_CHANGED)`; all 112 sentinel bytes unchanged | None |

Every direct call uses a separate caller-owned buffer, initially containing four
sentinel vertices. Ordinary calls append 24 vertices and preserve that prefix.
The library does not begin, finalize, reset, sort, upload or close this buffer.
The injected callback exception is followed by successful emission with the same
capture, proving the emission guard unwinds. Recorded cache-read totals include
the auxiliary direct, AO and exception calls; they are not isolated rebuild costs
and do not imply loaded-only observation.

Actual resource reload advances the atlas generation from 1 to 2. Six prepared
plans are eventually retired, with zero live plans after the native world and
workers stop. Four fixture-owned VBOs are deleted on the context thread, with
zero live VBOs; both workers stop and the client returns to a disconnected main
menu. Retiring plans leaves Minecraft's borrowed atlas alive. Plan retirement
and buffer reset are logical lifetime evidence, not immediate garbage-collection
or driver-memory reclamation guarantees.

## Ownership limits and remaining gates

The [mesh contract](mesh-execution.md) keeps model registration, render layers,
world/view validity, tint policy, native request cancellation, buffer lifetime,
upload and draw order with the consumer or native owner. `borrowModel` has no
world/request context. Explicit captures require real host identities; matching
tokens alone cannot qualify native publication. The current-state supplier must
use the owner's synchronization/publication rules so a worker observes actual
cancellation and generation changes. World incarnation is not a global version
of ordinary block edits. Mid-call invalidation and native callback exceptions do
not roll back earlier writes. This contract clarification is documentation-only;
the frozen artifact sources are unchanged.

This fixture uses general quads, so neighbor face-culling behavior remains outside
its native coverage. Empty-layer completion, arbitrary live-view snapshot
semantics and general native epoch handling are also outside this result. The
inventory fallback shows the body only; item overlay and held/dropped contexts
remain R3 cases. No consumer repository migration, remote multiplayer behavior,
full pack or human acceptance is claimed.

## Exact-artifact regressions

All four additional runs bind the same 271-entry source snapshot and root SHA-256
as the mesh build and native fixture. Each process exits successfully and its
final collector accepts the complete registered assertion/capture inventory.

| Profile | Result | Evidence |
| --- | --- | --- |
| Dedicated server | 15 assertions pass | [Collection](../evidence/mesh/qualification-20261106/regression/mesh-server-01/collection.json) |
| R1 programs | 50 assertions and four captures pass | [Collection](../evidence/mesh/qualification-20261106/regression/mesh-programs-01/collection.json) |
| MUI present | 48 assertions and eight captures pass | [Collection](../evidence/mesh/qualification-20261106/regression/mesh-mui-01/collection.json) |
| MUI absent | Five assertions and one capture pass | [Collection](../evidence/mesh/qualification-20261106/regression/mesh-base-01/collection.json) |

MUI uses the same exact external `3.1.6` archive and adapter baseline recorded in
[capability validation](capabilities-validation.md). Intentional missing/malformed
image cases retain their expected diagnostics in the logs. These passes do not
claim error-free startup or physical-input/human acceptance.
Agent inspection of the mesh world/returned-menu, initial MUI and program full-image
captures agrees with the registered fixture output. That inspection is separate
from human visual acceptance, which remains false.

## CPU measurements and representation selection

The [final CPU report](../evidence/mesh/qualification-20261106/cpu/native-plan-002.md)
and [bound result data](../evidence/mesh/qualification-20261106/cpu/native-plan-002.json)
measure the actual exported development artifact above on the pinned JDK using
JMH 1.37, three independent forks and registered confidence/drift gates. These
are headless MCP-native CPU workloads on the recorded i9-13900K Windows host,
not installed rendering or game-frame measurements.

The private direct ITEM constructor passes 434,224 exact parity assertions and
all eight registered construction-stage benefit gates. Its stage time/native
time ratios range from 0.0688 to 0.4124; allocation ratios range from 0.1823 to
0.5410. These favorable results remain recorded. They do not measure a complete
direct `MeshPlan` replacement or change the final retained graph and emission
path. The separate dynamic BLOCK-packing prototype is unused by production.

**Retain the shipped native builder for current R2.** The native API is sufficient,
actual six-face preparation is about four microseconds on this measured host,
and there is no adopter preparation-frequency or budget evidence requiring its
replacement. The direct ITEM candidate remains private verification code. This
decision is not a claim that the direct candidate is slower or incorrect.

| Actual exported/native boundary | Recorded result and limit |
| --- | --- |
| Six-quad `MeshPlan.bake`, catalogs 1 / 32 | 3.896 / 4.423 microseconds; 13,264 / 15,120 B/op |
| 4,096-quad `MeshPlan.bake`, catalogs 1 / 32 | 2.461 / 2.473 milliseconds; about 7.85 MB/op |
| Selection | 16 B/result. The six-quad timing is inconclusive: 15.91% fork drift exceeds the registered 15% limit. |
| Native `BakedQuad.pipe` into recording sink | About 56 B/quad, including 336 B for six quads and 229,397 B for 4,096. No zero-allocation or fixed-floor claim. |
| Four-worker piping | Both measured cases are stable; no scaling improvement is inferred from their higher ns/op. |

All three calibration cases and sixteen packing rows pass stability. Eleven of
twelve actual-boundary rows pass; the inconclusive selection row is preserved.
The two concurrent rows pass. Native piping here is distinct from installed
`BlockModelRenderer` lighting, AO, borrowed-buffer emission and upload.

Bounded identity traversal with `Instrumentation.getObjectSize` records complete
owned plan graphs, including real headers/alignment and explicit borrowed/global
exclusions: 1,624 bytes for six quads, 705,152 for 4,096 and 2,818,688 at the
16,384-quad/material limit. Two completed maximum-size generations at publication
retain 5,637,376 owned bytes. That overlap is not construction peak. Separately
recorded builder/scratch/container staging components overlap and cannot be summed
into a peak; allocation B/op is not live retention. No total construction peak or
immediate reclamation claim is made.

## Installed native phase observations

The [registered cost profile](../evidence/mesh/qualification-20261106/native-costs/r2-native-costs-registration.md)
was frozen before execution and bound separately from the source archive. The
[new installed collection](../evidence/mesh/qualification-20261106/native-costs/collection.json)
passes all original 46 correctness checks plus `mesh_native_costs`. It records
two atlas generations, six component plan bakes, 15 direct calls, seven whole-chunk
rebuilds and three publications. The first native run remains correctness evidence;
its timeout clocks are not reused as cost observations.

| Observed phase | Labeled wall-time samples |
| --- | --- |
| Initial body / overlay / plate bake | 4,829.8 / 47.9 / 80.0 microseconds |
| Reload body / overlay / plate bake | 99.2 / 27.0 / 69.5 microseconds |
| Ten successful direct emissions | 29.1–227.0 microseconds; first observed call 170.4 microseconds |
| Three rejected direct emissions | 5.7–1,192.9 microseconds; no output changes |
| One invalidated / one exceptional direct call | 74.3 / 40.1 microseconds; partial output and host cleanup retain their recorded outcomes |
| Seven whole-native-chunk rebuilds | 3.137–35.0733 milliseconds |
| Worker return to publication completion, requests 1 / 3 / 5 | 54.5700 / 56.4243 / 37.7591 milliseconds |
| Artificial held waits, requests 2 / 4 / 7 | 104.9025 / 2,072.3068 / 14.6637 milliseconds |

These are individual labeled observations and ranges, without warmup, confidence
intervals, steady-state estimates or speedup claims. Initial class initialization,
JIT, caches and clock/counter overhead remain in the observations. Preparation
excludes atlas stitching and source-definition setup. Direct emission excludes
its separately recorded setup, inspection and host finalization/reset phases.
The direct host buffer requests 4,096 ints and has 16,384 bytes capacity; its
ordinary 784 used bytes include the 112-byte sentinel prefix.

Whole-chunk rebuild intervals bracket native `rebuildChunk` only, including terrain,
lighting, counters and layer processing. They exclude subsequent direct-oracle
calls, deliberate waits and publication. Native staging capacities are 8 MiB SOLID,
512 KiB each CUTOUT_MIPPED/CUTOUT and 1 MiB TRANSLUCENT. Those capacities are not
mesh-only allocation measurements. Worker-return-to-publication includes native
scheduling, owner frame/queue waiting and upload completion; it is neither isolated
GPU time nor upload-call CPU time. Unpublished attempts retain null publication
latencies. Artificial holds are never treated as ordinary renderer cost.

Thread CPU counters have coarse resolution in this run: 76 of 81 phase durations
report zero, and nonzero samples are 15.625 or 31.25 milliseconds. Zero means
resolution-limited observation, not zero work. A coarse CPU sample can exceed its
shorter wall span; no microsecond CPU cost or wall/CPU ratio is inferred.

Together these records close the first R2 qualification and explicit representation
selection. They do not qualify a general optimization, total construction peak,
GPU execution cost or whole-game improvement. The
[R3 coverage matrix](acceptance/r3-coverage.md) remains an independent set of
required behavior and owner-migration obligations.
