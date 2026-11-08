# R3 native coverage registration

Registered on 2026-11-06 before the native cases were qualified. Each profile
requires its exact source/artifact build, installed execution,
independent numerical collection and review to pass. This registration expands the
[R3 closure map](r3-coverage.md); it does not supersede its pinned source anchors,
minimum cases or owner boundaries. Production R2 APIs use the separately
[qualified representation decision](r2-mesh.md#qualified-native-plan-and-implementation-choice).

Closeout note, 7 November 2026: all five initial groups and seven supplemental
profiles have accepted native receipts. [Native coverage evidence](../rendering-coverage-validation.md)
and [final reconciliation](r3-final-reconciliation.md) identify their exact
artifacts and bounded acceptance. The requirements below remain the registered
oracles; owner migration is not inferred from their completion.

The standalone `orthlib_coverage_probe` client fixture owns only its registered
blocks/items/models, private workers/buffers, effects and test world. The source
set includes the independently authored fixtures in `verification/r3/src`; those
are development inputs, not a production dependency. No GTCEu, Signal or existing
installation is changed. The exact platform remains `verification/platform.json`.

Each group runs in a separate installed process and a fresh integrated flat world
at `run/coverage-native/<id>/client/saves/orthlib-coverage-<id>`. The root and exact
`coverage-probe` artifact are bound to source, build and runtime identities. The
launcher selects a registered group through `orthlib.coverage.group`; an
unknown group fails. The common host permits at most 600 seconds, 256 captures,
64 bounded JSON artifacts and 4,096 assertions. Its normal lifecycle must return
to a disconnected main menu and retire the native world before exit.

| Group | Matrix rows and native scope |
| --- | --- |
| `geometry` | R3-01/02/03: geometry/UV/winding/normal, color/tint and native flat/AO/emissive behavior. R3-04/05: dynamic MODEL dispatch, immutable state inputs, machine layers/masks and independent composition. R3-07/08: pipe/frame/border inputs with all numeric cases and representative six-direction native views. |
| `items` | R3-06 and built-in R3-04 route: real GUI, equipped first/third-person and server-spawned dropped-item paths; all nine transform enums as additional cases; independent next-item and exception cleanup checks. |
| `surfaces` | R3-09 covers, R3-10 native facade projection/attributes, R3-11 collision-selected damage geometry and R3-12 actual native chunk transparency/sort behavior. |
| `support` | R3-14 independently declared R1 effect composition; R3-15 native sprites/particles; R3-16 G1/native policy mapping on actual client and integrated-server threads. |
| `lifetime` | R3-13 gaps beyond the earlier R2 proof: two actual worker/builder leases sharing immutable plans, bounded staging, cancellation before worker execution and native capture failure before queue admission. |

The exact per-group inventories, capture dimensions and artifact schemas belong
to `verification/coverage_native`. Their qualification required module authors
and independent collector authors to agree the complete contract before
enablement. A passing subset does not close its entire matrix row. Standalone numeric enumeration and representative
native output are reported separately; one native sample is not called exhaustive
native enumeration of every pipe or cover combination.

The [closure reconciliation](r3-closure.md) subsequently registered fourteen
additional obligations, C01–C14. They were implemented and qualified in separate
bounded profiles so accepted baseline receipts and the geometry profile's
64-artifact inventory remain intact. Their accepted group names are listed below.
Each has its own receipt; baseline results alone do not qualify a supplement:

| Supplemental group | Registered obligations |
| --- | --- |
| `composition` | C01 native BLOCK checker/edges, C02 aligned UV table, C03 nonwhite color operations, C05 turbine/fluid scaling and C06 ordered multiblock/miner transforms. |
| `nested_items` | C08 selected-item override and retained-model nesting through actual native contexts. |
| `item_transparency` | C13 fixed-order translucent item output. |
| `world_lighting` | C04 actual-world lighting and C11 facade output lighting. |
| `tile_failures` | C07 ordinary/FastTESR callback failures and subsequent automatic recovery. |
| `surface_lifecycle` | C09 frame/border depth, C10 cover-state replacement and C12 post-reload damage. |
| `effect_failures` | C14 graph-stage failures. |

Each supplement must bind independent input, output and lifecycle oracles before
enablement. Native vanilla tool transforms replace any inferred promise of the
legacy tool transform table. No new production API or Mixin is justified by
these identified proof obligations.

## Native ownership and independent oracles

Registry/model handlers are installed before native registration. Model bake
borrows the current native atlas and each resulting model binds its generation.
Old CPU plans remain valid only under the explicit host lifetime; resource bake
alone is not treated as proof that all native readers have stopped. The host
performs world shutdown before the scenario's final model-retirement hook.

Actual native chunk and item callbacks must identify their originating route.
Hotbar GUI callbacks cannot satisfy first/third-person or dropped-item evidence.
Item transform enum calls supplement real equipped/entity rendering rather than
standing in for it. ITEM input normals and final BLOCK lightmap fields are checked
in their own formats. Native block tint and item tint have separate rounding and
alpha oracles; one shared logical-color rule is insufficient.

Geometry and pixels have independent expected outputs. The Python collectors
validate serialized numerical cases against the registered input tables and
validate complete native PNGs, frame dimensions, stage order and ownership counts.
Images come only from actual framebuffer readback. State assertions enumerate
the state actually touched by each case; `CoverageState` is the qualified R0
subset, not a universal OpenGL restoration contract. Cases touching lights,
polygon offset, additional texture units/matrices or vertex/client-buffer state
must extend their own guard and compare actual native state. Cached native state
must use the corresponding `GlStateManager` route. A subsequent unrelated draw
is required where stale native state/cache data could otherwise be missed.

## Explicit representation and behavior boundaries

OrthLib's `MeshDefinition` describes planar, convex quads with a uniform material.
Foreign native facade quads can contain per-vertex colors/lightmaps and can become
nonplanar or clipped under piecewise plate projection. The facade fixture therefore
uses a consumer-owned public `BakedQuad`/`LightUtil` adapter for those cases and
independently checks attribute preservation, projection and declared degenerate
omissions. It must not claim every facade passed through `MeshDefinition` or add
a lossy generic import API merely to share appearance.

Full-bright/emissive selection remains native/consumer policy. Native BLOCK output
light cannot be inferred from ITEM normal words. Self-lit AO selection must use
the actual dispatch route; an explicitly chosen smooth/flat emitter is a separate
path. Native callback failure recovery is checked by a real next draw, not by
assuming the inherited renderer uses a `finally` block internally.

Collision-specific damage geometry can differ from ordinary visual geometry.
The fixture may use the shipped breaking-progress tile renderer route and borrowed
destroy sprites; it must observe actual destroy-stage callbacks. Native chunk
sorting is tested through its real dispatcher/upload path. Fixed-order translucent
item rendering is recorded as such, with explicit consumer ordering policy; it
is never renamed native item sorting.

The support effects use explicitly declared stage graphs with their own CPU
oracles. They do not claim donor LOG/Unity/Unreal algorithm parity, a generic bloom
engine, or a consumer migration. Native atlas/particle ownership is retained.
Picking parity covers identical supplied geometry/policy on the real client and
integrated server, not arbitrary world tracing or a dedicated-server adapter.

R2's existing seven-request receipt is evidence for its exact unchanged artifact
and post-CPU cancellation cases. The lifetime group targets additional phases and
concurrent ownership; it may reference inherited proof only with truthful artifact
and source binding. Pure selector/thread tests remain separate from actual native
worker, task, publication and builder-lease observations.

The lifetime profile registers exactly two admitted rebuilds, one queued request
cancelled while both workers are occupied, and one capture failure inside the
native dispatch call before queue admission. The native finish callback provides
cleanup evidence for the failed request; no inaccessible task state is invented.
Its owned primitive staging has four created leases, at most three live leases
and 672 payload bytes per lease. That is a bound on the fixture's owned payload,
not on native allocations or JVM memory. The dispatcher owns two pooled worker
builders and one separate synchronous builder, for three native builders total.
Each worker's real builder and buffer
identity, successful nonempty publication, VBO bytes and final resource deletion
are collected independently.

The native tint exception case preserves the actual failed tinted draw followed
by an untinted draw through the same renderer/provider. Its collector classifies
clean reuse, stale tint residue or another failure from callback counts and raw
output; the observation is not a promise that inherited renderer internals are
exception-safe. A fresh privately owned renderer must separately recover the
untinted baseline. No global renderer replacement or Mixin is involved.

The source occurrence audit also registers pipe material branches separately
from their geometry: restrictive item-pipe overlays, untinted optical bases with
normal/active tinted overlays and animation policy, and layer/activity/config
gating for lasers with omitted open terminal faces. Connection-mask and blocked-
side admission records cover all 32,768 combinations across eight widths; shared
native templates avoid repeating identical packed vertices. Representative
framebuffer views do not turn that complete admission enumeration into 32,768
independent native draws. Ordinary world TESR/FastTESR body-and-cover dispatch is
registered separately from inventory built-in rendering and damage-only TESRs.

The owner collision list has a separate full-width-pipe edge case: it can retain
zero-extent indexed arm boxes after the body. OrthLib's positive-volume `Bounds3`
does not represent those planes; moving the full-width cover edge inward can
also reverse that source interval. Omitting degenerate rendered faces therefore
does not establish collision ordering, tie or payload parity. A consumer can keep
native boxes with a declared endpoint-normalization policy and indexed meaning,
or adopt an explicitly revised collision oracle; that owner decision remains
pending. The supplied G1 client/server picking corpus does not close it.

## Completion boundary

The first bounded lifetime qualification passed on 2026-11-06: the corrected
`qualification-coverage-lifetime-02` candidate passed the aggregate 349 tests and
installed `coverage-lifetime-01` passed all 26 checks, three cases and two captures.
Its [independent collection](../../.worktrees/qualification-coverage-lifetime-02/run/coverage-native/coverage-lifetime-01/evidence/collection.json)
binds root JAR SHA-256
`8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390`
and probe SHA-256
`30a300c08cd6b636b019cef9da06f02f9eb08787f31a44b96544400362303ec6`.
Independent review rechecked all recorded candidate/installed artifact, receipt,
source archive, data and image hashes, and matched all ten common/lifetime Java
files against the archived source.

Workers 61 and 62 held distinct real builders and SOLID buffers concurrently,
then published 1,048 vertices / 29,344 bytes each on client thread 3. The queued
request and capture-failure request had no worker or publication callback. All
four staging leases, all sixteen private VBOs and the one shared plan retired;
both workers stopped and the borrowed atlas survived. The world image shows the
ordinary native world model; the private VBO publication evidence consists of
native vertex counts and upload sizes, not a pixel or byte-content oracle.
Native builder-pool return and
admission before every host allocation are not claimed. The other groups
subsequently passed their own exact-artifact qualification; the final
reconciliation links those receipts and preserves their separate scope.

Every accepted row must link its pinned inputs, complete declared cases, native
receipt, independent collector and the precise library/native/consumer-helper
disposition. New mandatory behavior is added before claiming closure. The 4,668
source occurrences and historical binary inventory are not automatically closed
by this matrix. Actual owner adapters, catalogues, addon signatures, dependency
removal, full-pack/multiplayer delivery, physical input and human visual acceptance
remain separately authorized and qualified work.
