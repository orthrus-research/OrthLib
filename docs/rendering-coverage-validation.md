# R3 rendering coverage qualification

The installed lifetime, items, geometry, surfaces and support profiles pass their registered cases. Lifetime
covers overlapping native workers, queued cancellation and capture failure;
items covers actual native item routes, transform and tint checks, and bounded
draw cleanup. Geometry adds the registered numeric corpus, native lighting,
world publications and finite pixel checks.
The [closure audit](acceptance/r3-closure.md) identifies fourteen supplemental
composition, output and failure cases. C01/C02/C03/C05/C06 composition,
C04/C11 world lighting, C07 tile failures, C08 nested items, C09/C10/C12 surface
lifecycle, C13 item transparency and C14 effect failures now pass. All fourteen
supplemental checks have accepted native receipts. The [final reconciliation](acceptance/r3-final-reconciliation.md) accounts for
all 4,668 source occurrences, 611 members, 16 groups and 15 gap families. Required
library operations and public native prerequisites are satisfied within their
recorded scopes; actual consumer migration remains separate.

The [summary](../evidence/rendering-coverage/qualification-20261106/summary.json)
and [file index](../evidence/rendering-coverage/qualification-20261106/index.json)
bind copied receipts, logs and captures to their original absolute paths and
SHA-256 hashes. Full launch inputs, source archive, class/native-load logs,
artifacts and isolated saves remain in
`<root>/.worktrees/qualification-coverage-lifetime-02` for lifetime and
`<root>/.worktrees/qualification-coverage-01` for items, and
`<root>/.worktrees/qualification-coverage-02` for geometry,
`<root>/.worktrees/qualification-coverage-03` for surfaces and
`<root>/.worktrees/qualification-coverage-04` for support and
`<root>/.worktrees/qualification-coverage-06` for nested items and
`<root>/.worktrees/qualification-coverage-07` for item transparency and
`<root>/.worktrees/qualification-coverage-08` for geometry composition and
`<root>/.worktrees/qualification-coverage-11` for effect failures and
`<root>/.worktrees/qualification-coverage-13` for actual-world lighting and
`<root>/.worktrees/qualification-coverage-14` for tile failures and surface lifecycle. The earlier failed
lifetime snapshot and unqualified geometry, support and surfaces runs remain
separately preserved. Each accepted profile has its own source and probe binding.

## Exact candidate

The additional [C08 profile](acceptance/r3-nested-items.md) passes **31 checks,
nine semantic cases and 20 captures** in `coverage-nested-items-02`. It records
seven actual host contexts, eleven native transactions, eighteen independently
checked native tool transforms and two explicit failure boundaries. GUI interior
pixels establish empty/A/B selection and stored-frame-last coplanar overlap;
the held/dropped cases establish actual host routes. Nine subsequent ordinary
item draws exactly match the baseline. Both atlas generations' six CPU plans
retire after world readers stop, with the borrowed atlas alive. The collector
suite passes 267 tests; the candidate aggregate build passes all 349 Java tests.

The first nested run remains failed evidence: GUI magnification scaled depth
eightfold, placing the recorded center outside the native GUI near plane. The
accepted fixture magnifies X/Y only; neither color nor coplanarity tolerance was
relaxed. See the [diagnosis](../evidence/coverage-diagnostics/nested-items-01/diagnostic.json).
C08 does not qualify item transparency, texture parity, consumer selection
policy or literal donor transform numbers. All ten production artifacts remain
byte-identical to the previously accepted candidates.

The separate [C13 profile](acceptance/r3-item-transparency.md) passes **22 checks,
32 cases and 66 captures** in `coverage-item-transparency-01`. Both inherited
item branches preserve explicit consumer order; the emissive branch splits
alternating diffuse inputs into observed native segments. Opposite views and
depth-write choices produce independently calculated overlap results. All
**700,416 checked pixels have zero channel error**, all 32 center-depth samples
pass, and all 32 subsequent ordinary items match the baseline exactly. This is
a controlled native FBO result with declared untextured lighting and blend
state. It establishes neither item camera sorting nor a consumer ordering
policy. The candidate aggregate build passes 349 Java tests and its collector
suite passes 274 tests.

The [composition profile](acceptance/r3-composition.md) passes **27 checks,
304 cases, five captures and ten data artifacts** in `coverage-composition-01`.
Its 623 native passes emit 3,612 vertices with independently checked attributes,
order, admission and retirement. All **1,661,700 checked pixels across 120
tiles have zero channel error**. This accepts the registered C01/C02/C03/C05/C06
BLOCK checker, aligned overlay, color-operation, scaled/fill and transform
compositions. The finite dark view does not qualify real-world or facade lighting;
consumer state policy and artwork remain separate. The aggregate build passes
349 Java tests, and the collector suite passes 278 tests.

The accepted snapshots use Temurin `26.0.2.1+1`, Cleanroom `0.7.14-alpha`,
CleanroomGradle `0.23.0` and the loader's LWJGL `3.4.3` artifacts. The native
runtime reports `3.4.3-snapshot`; the collection binds the actual loaded JARs and
natives. The root and probe use ordinary Java 26 classfile `70.0`. Platform lock
SHA-256 is `4548ee1a49364627e068ab2f1507a5bfd20bae342187f7f3d6bc2373be7e5240`.

The [lifetime aggregate build](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/build/build.json)
`coverage-lifetime-build-02` passes 349 tests: 255 core, 74 root/client, 11 testkit
and nine MUI, with 12 produced artifacts. Its 406 source entries remain unchanged
across the build and match the native source binding, with digest
`9bac50f051d215100d3eedcf8c96cca9c69b340ca00b39c7c48b8993284bdce7`.

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Root SRG `orthlib-0.5.0-dev.jar` | 354562 | `8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390` |
| Root development JAR | 350258 | `945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b` |
| Core JAR | 235382 | `1f0d1ed91a6fff90295b6c3896b8a5577e722bca5a7ac3f2ab3c6649b254121f` |
| Installed lifetime coverage probe | 554197 | `30a300c08cd6b636b019cef9da06f02f9eb08787f31a44b96544400362303ec6` |
| Development lifetime coverage probe | 551388 | `b0e649e32b460e0df5bd3525d9630e61f9bcb5aba3694cfcc15812c67e2f22d8` |
| Installed items coverage probe | 569488 | `02fe3e7c6edadd2aa1a54f62534c14596a72d1cb8895d743026fabb5f3e2adcc` |
| Development items coverage probe | 566585 | `463198edb1ec2736c61010670941e26c19d4e7b34e9837dd349ddbee2567dc62` |
| Installed geometry coverage probe | 569793 | `13053ca51525f63579298040bf1a1bfbb23945d1e98a3de337427938711e7eb3` |
| Development geometry coverage probe | 566898 | `6bd053c2901add7b48a9c46700ecdc780d996e63c972fcaf55a417b92c2150e5` |

The separate [items aggregate build](../evidence/rendering-coverage/qualification-20261106/profiles/items/build/build.json)
`coverage-build-01` also passes 349 tests with the same suite counts and 12
artifacts. Its 415 source entries remain unchanged and match its native source
binding, digest `908f232226e29daa8cd741064351cd1410e6306eff2f560fff2bfce8715e16aa`.
Its probe differs from the lifetime probe; all ten production artifacts are
byte-identical between these builds.

The [geometry aggregate build](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/build/build.json)
`coverage-build-02` passes the same 349 tests and records 12 artifacts. Its 415
unchanged source entries have digest
`0e67bfaabb14b9a4ada080b5c883ce9a45568aa547b03a1812d591dbb8bf1dca` and match the
geometry native source binding. Its probe is again distinct; all ten production
artifacts remain byte-identical to the items and lifetime builds.

The separately recorded [harness tests](../evidence/rendering-coverage/qualification-20261106/tooling/candidate02-tooling.json)
pass 238 Python tests. The [log](../evidence/rendering-coverage/qualification-20261106/tooling/candidate02-tooling.log)
reports 72.099 seconds inside `unittest`; the process receipt records 72.978
seconds wall time. Before/after collector source hashes agree and match the
geometry candidate. These are tooling checks, not native qualification or a
performance result.

The production root and core are byte-identical to the
[R2 candidate](mesh-validation.md). R2's separate native receipts remain evidence
for those earlier cases; they are not counted as executions of these R3 profiles.

## Lifetime profile

The [registered profile](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/profile.json)
and [installed collection](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/native/collection.json)
record 26 passed assertions, three cases executed through four attempts, two
960 by 540 captures and one lifecycle data artifact. The isolated client exits
successfully after world retirement and return to the main menu. The collection
binds source, SRG mapping, installed artifact origins, actual process and loaded
libraries. The observed graphics context is NVIDIA RTX 3060, driver `610.88`,
OpenGL 4.6 compatibility profile.

The [lifecycle data](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/native/data/lifetime-lifecycle.json)
records owner thread 3 and actual native worker threads 61 and 62. Both workers
are held concurrently with different native builder and SOLID buffer identities,
while borrowing the same baked mesh plan. The configured native budget is two
pooled builders plus one synchronous builder, three total. The two overlapping
leases are observed; use of the synchronous builder is not a tested case.

| Attempt | Observed result |
| --- | --- |
| Worker A | Worker 61 uses builder/buffer identity 1; owner 3 publishes 1,048 native vertices in a 29,344-byte SOLID VBO. |
| Worker B | Worker 62 uses builder/buffer identity 2; owner 3 publishes the same vertex count and VBO size. |
| Queued cancellation | While both workers are held, native dispatch accepts a third task; cancellation through its task handle runs one callback, releases its staging lease and prevents worker entry, model calls and publication. |
| Capture failure | A fourth attempt throws during `create_region_render_cache` before enqueue; the native finish callback runs once, staging is released, and no worker entry, model calls or publication occurs. |

The thirty recorded lifecycle events establish overlap, cancellation before
worker release, and staging release before publication. The successful workers
have no current GL context. Each invokes the model seven times and selects six
mesh quads, writing 168 words to its private staging lease. The published counts
cover the whole chunk, including terrain: 2,096 vertices and 58,688 SOLID VBO bytes
across both publications. They do not isolate the six selected mesh quads.

This profile observes native publication, vertex counts and `GL_BUFFER_SIZE`.
It does **not** read back VBO contents and has no pixel-comparison oracle. The
equal before/after packed plan hash,
`1af5a5aedef9bcd318144f16eaa53b03fea8ca691774a9010acdb07febc7f906`,
is a separate CPU immutability oracle for the measured quad words. It does not
extend to every borrowed object or prove rendered pixel equivalence.

Four private staging leases are created and released, with zero live at teardown.
Each holds 168 integer words, or 672 bytes of primitive payload; the observed peak
is three live leases, 2,016 payload bytes. This figure excludes array headers,
native builders and their retained buffers, VBO storage, the wider object graph
and process allocation. Return from rebuild does not establish return of a native
builder-pool lease. Admission before every host allocation is also unqualified.

Teardown records one baked plan retired, all 16 created VBOs deleted, zero live
VBOs, both workers stopped, and the borrowed atlas still alive. The
[world capture](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/native/screenshots/lifetime-world.png)
shows Minecraft's normal renderer with the iron-block scene and terrain still
partially rendering. It is not an image of a separately drawn fixture VBO or an
acceptance check for completed terrain rendering. The
[main-menu capture](../evidence/rendering-coverage/qualification-20261106/profiles/lifetime/native/screenshots/main-menu.png)
records the post-world screen. Visual inspection confirms the registered scene
and return state; human acceptance and physical input are not claimed.

## Items profile

The [registered items profile](../evidence/rendering-coverage/qualification-20261106/profiles/items/profile.json)
and [installed collection](../evidence/rendering-coverage/qualification-20261106/profiles/items/native/collection.json)
record 34 passed assertions, 11 actual native cases, 54 separate transform-table
cases, 36 captures and one data artifact. The process exits successfully after
returning to the main menu. Its exact source, build, installed artifacts, process,
SRG mapping and loaded libraries are bound independently of the lifetime run.

The [raw item-context data](../evidence/rendering-coverage/qualification-20261106/profiles/items/native/data/items-contexts.json)
records fixture-owned machine, pipe and facade inputs through an actual GUI
screen, first-person and third-person held rendering, and dropped-item rendering.
The eleven cases comprise GUI before reload, three host routes for each of the
three models, and GUI after reload. Recorded native caller stacks, generations,
frames and ticks establish host routing. The held routes include left/right hand
transform witnesses. These inputs are reference models, not migrated consumer
assets or consumer menu policy.

| Evidence | Passed observation |
| --- | --- |
| Native ITEM attributes | Three models, 18 quads and 72 vertices reconciled from raw quad words, with the registered positions, packed normals, faces and sprite UVs. |
| Separate transform table | Three models × nine transform types × two mirroring modes, 54 raw matrices; maximum observed error zero against independently derived matrices, within the registered `2e-6` tolerance. |
| Native tint | Two logical ARGB inputs produce the expected native color words across 48 vertices and 12 tint callbacks; all six source facade quad arrays remain unchanged. |
| Built-in dispatch | Ordinary, fast, invalid-input and deliberate-exception branches execute. Ordinary/fast output is distinct, invalid input draws no foreground, and the deliberate exception is caught with context cleanup. |
| Next unrelated item | Seventeen draws match the baseline framebuffer pixels after the registered tint, dispatch and actual-host cases. |
| Reload and retirement | Model generation advances from 1 to 2; all eight created plans close, the borrowed atlas remains alive, the world retires and the active item context is empty. |

There are 24 draws into fixture-owned 256 by 256 framebuffers: seven baseline,
tint and dispatch draws plus the seventeen next-item comparisons. Raw client
array state, atlas filters and GUI depth are reconciled before and after fixture
cleanup. The deliberate exception leaves native GUI depth at 50 before the
fixture restores it to its prior value of zero. Other declared GL/lighting state
and owner-thread checks are native fixture assertions. The next-item comparison
uses fixture-configured framebuffer state; it does not establish restoration of
arbitrary inherited GL state.

The eleven host-scene captures are 960 by 540. Their raw pixel hashes and nine
sampled pixel values bind the captured images, but do not localize an item
silhouette or prove every model visually correct. The separate 960 by 540
main-menu capture is bound by its indexed PNG file hash. The
[GUI](../evidence/rendering-coverage/qualification-20261106/profiles/items/native/screenshots/items-gui.png),
[pipe first-person](../evidence/rendering-coverage/qualification-20261106/profiles/items/native/screenshots/items-pipe_first_person.png)
and [machine third-person](../evidence/rendering-coverage/qualification-20261106/profiles/items/native/screenshots/items-machine_third_person.png)
captures were visually inspected for the registered routes. All 36 captures are
preserved; inspection of these three is not blanket visual acceptance.

This profile exercises parts of `R3-02`, `R3-04`, `R3-06` and `R3-13`. It does not
close those groups, the complete R3 matrix, consumer migration or full-pack
qualification. Its framebuffer pixel oracle is specific to items and is not
transferred to the lifetime profile.

## Geometry profile

The [registered geometry profile](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/profile.json)
and [installed collection](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/native/collection.json)
record 72 passed assertions, 53 native cases, 19 captures and 64 JSON artifacts.
The process exits successfully after returning to the main menu. The 53 cases
are six world states, six camera views, 29 direct lighting cases and twelve
framebuffer cases. The larger numeric matrices below are additional structured
input/output evidence, not thousands of separately rendered world scenes.

| Numeric corpus | Accepted registered scope |
| --- | --- |
| Geometry/color/pipe | 12 geometry cases, 1,296 native color cases and 1,280 native pipe cases, including 21,120 pipe quads. |
| Frame/machine/border | 64 frame cases, 128 full/inset machine-mask cases and 96 face/border cases. |
| Blocked connections | 32,768 input/admission rows referencing shared native templates; 338,688 border references and 172,032 full-overlay references. There is no framebuffer capture per combination. |
| Partial masks | 768 native face/bucket cases, with 4,224 quads split into 3,840 general and 384 culled quads. |
| Material policies | 20,744 distinct cable/fluid/item/optical/laser inputs; 326,472 packed ITEM quads, 15,742 nonempty plans created and retired, and 5,002 empty selections. Six material representatives are separately checked in world publications. |
| Oriented faces | 864 policy rows and 800 native ITEM-to-BLOCK emission passes, with 32 plans retired. These are finite face-local material/light branches, not bloom framebuffer composition, live-world publication or an owner composition catalog. |

The fixed data inventory includes 44 material partitions: 39 contain inputs and
five registered tail slots are empty. All 64 original JSON artifacts, totaling
139,360,411 bytes, remain in the frozen worktree and are individually hashed in
the [data index](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/data-index.json).
Nine compact files are also copied into the handoff. Empty tail slots are
inventory entries, not extra executed cases.

The six world states exercise full, inset, absent, invalid, restored and reloaded
model inputs. A fixture-owned native `GeometryChunk` dispatcher rebuilds over the
actual client world on workers 61 and 62; owner thread 3 captures and publishes.
Raw VBO bytes are read back and hash-match the worker buffers, with declared
object geometry/material/light reconciliation across SOLID, CUTOUT_MIPPED,
CUTOUT and TRANSLUCENT layers. Actual and extended state callbacks are observed.
The declared 256-cell grass-top grid is checked in CUTOUT_MIPPED. Each SOLID
publication also contains 268 background quads checked for numeric bounds and
upload integrity; complete terrain color/texture parity is not claimed.

These private native uploads are distinct from the six captures produced by
Minecraft's normal world renderer. The
[north view](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/native/screenshots/geometry-world_north.png)
was visually inspected: the actual scene is present but small. This does not
prove that the private VBOs were drawn or replace the numerical geometry oracles.
The six views and main-menu capture are 960 by 540. World teardown records both
workers stopped, all four owned VBOs deleted, all 26 world-model plans retired,
two model generations, and the borrowed atlas still alive.

The [lighting data](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/native/data/geometry-lighting.json)
contains 28 finite-view cases and one actual-world query, all through direct
native buffers. It covers tint, light axes, emissive fallback, local origins,
normal directions, asymmetric flat/smooth output and automatic lighting routes.
This lighting subsection does not prove worker publication. A deliberate tint
callback failure leaves residue when its native renderer is reused, so that reuse
is not admitted. Replacing the fixture-owned renderer restores the exact untinted
baseline; the result does not assert automatic cleanup by the native renderer.

The [pixel data](../evidence/rendering-coverage/qualification-20261106/profiles/geometry/native/data/geometry-pixels.json)
binds twelve 128 by 128 ITEM framebuffer captures: six checker directions and
alpha values 0, 1, 127, 128, 254 and 255. The registered channel tolerance is one.
Their sampled-region oracles and recorded state restoration are separate from
the world renderer and do not establish world-pixel equivalence.

The profile exercises parts of `R3-01`, `R3-02`, `R3-03`, `R3-04`, `R3-05`,
`R3-07` and `R3-08`. Newly required aligned/scaled composition inputs still need
an extended registered profile and fresh evidence. Owner adapters, composition
catalogs, CCL removal and full R3 closure remain unqualified.

## Actual-world and facade lighting

The [C04/C11 profile](acceptance/r3-world-lighting.md) passes **36 checks, 96 cases,
17 captures and 17 data artifacts** in `coverage-world-lighting-02`. Its 288
draws emit 1,152 vertices against controlled actual WorldClient light storage.
The 125-cell inputs independently account for the 27-cell native kernel and
glass neighbor-brightness reads. Flat corners match exactly; smooth corners
stay within the preregistered one-unit bound. All **2,654,208 checked pixels**
pass with maximum channel error one. Ordinary/emissive contrast, arbitrary
facade inputs, native route/query ownership, fresh sprites and retirement pass.
Natural light propagation, chunk-worker publication and donor special-lighter,
anaglyph or shader-mod parity remain separate boundaries.

The aggregate build passes 349 Java tests and the collector suite passes 351.
All ten production artifacts retain their earlier bytes. The earlier
[failed state-restoration run](../evidence/coverage-diagnostics/world-lighting-01/diagnostic.json)
remains unqualified. Two public active-texture transitions synchronize native
and cached GL unit selection before strict state restoration; no pixel or state
tolerance was relaxed.

## Effect-stage failures

The [C14 profile](acceptance/r3-effect-failures.md) passes **35 checks, four cases,
three captures and one data artifact** in `coverage-effect-failures-03`. Both
declared graph exceptions restore caller read/draw targets, viewport, program,
textures and transfer state. Borrowed pixels and texture parameters remain
unchanged. Both immediate recovery graphs match the independent channel oracle
with zero error. All nine programs, eighteen shaders and ten texture/framebuffer
pairs retire; the two injected failures complete zero and one stage respectively.
The aggregate build passes 349 Java tests and the collector suite passes 285.
All ten production artifacts remain byte-identical to the earlier candidates.

The common harness now pauses native updates, requests server shutdown on its
owner, closes the local connection, and drains its event loop into the client
task queue before releasing the world. The receipt observes server thread 50,
client thread 3, channel close at frame 22 and world release at frame 23. The
earlier [shutdown deadlock](../evidence/coverage-diagnostics/effect-failures-01/diagnostic.json)
and [queued-packet failure](../evidence/coverage-diagnostics/effect-failures-02/diagnostic.json)
remain unqualified attempts. Process exit and producer checks never substitute
for collection of a clean native run.

## Surfaces and support profiles

The [surfaces collection](../evidence/rendering-coverage/qualification-20261106/profiles/surfaces/native/collection.json)
passes 91 checks, 1,945 registered cases, 36 captures and ten data artifacts.
It covers native cover composition, facade projection, damage, world tile
dispatch and chunk transparency within the registered profile. Six extremely
thin inset-wall models keep their original geometry and use declared capture
magnification: the collector requires exactly 24 fitted 52 by 52 pixel regions
and 48 blank edge-on views. The remaining models keep their original framing.
This is a capture correction, not a change to mesh admission or geometry.
Final asymmetric facade lighting is qualified separately by C11 above.
Exceptional tile dispatch and stronger lifecycle cases are qualified by the
separate supplemental profiles below.

The [support collection](../evidence/rendering-coverage/qualification-20261106/profiles/support/native/collection.json)
passes 41 checks, 115 registered native cases, nine captures and three data
artifacts. Four programs and ten shader objects retire after explicit owner
draining; twelve owned framebuffer/texture sets retire with borrowed inputs
preserved. Fourteen independently specified blur/bloom stages pass their pixel
oracle. This does not establish donor effect algorithms or graph-stage failure
cleanup; the separate C14 profile above supplies that additional requirement.

All 98 supplied particles run through the native manager. Initial and reloaded
captures contain 944 and 77 classified particle pixels, with zero in the empty
baseline and after retirement. Six phase snapshots and seven actual client
camera observations bind admission, native updates, output and expiry. The
blocking reload is followed by a ten-tick catch-up frame and two stable frames
before the six-tick particles are admitted. Their original lifetimes, counts
and pixel thresholds remain unchanged. No optional-tint adapter is promoted.
The supplied-shape picking corpus agrees on 957 cases on each of the actual
client and integrated-server threads; this is not arbitrary world tracing,
dedicated-server qualification or a migrated consumer adapter.

`coverage-build-03b` and `coverage-build-04` each pass the aggregate 349 tests
and produce twelve artifacts. All ten production artifacts remain byte-identical
to the earlier accepted profiles. Their distinct probe and source identities
are recorded in the summary. The frozen third candidate's 248 collector tests
pass; all 24 tested collector files are identical in the fourth candidate.
The [tooling receipt](../evidence/rendering-coverage/qualification-20261106/tooling/candidate03-tooling.json)
records 74.207 seconds in the test runner, not a performance benchmark.

## Tile failures and surface lifecycle

The [C07 profile](acceptance/r3-tile-failures.md) passes **53 checks, four cases,
five captures and one data artifact** in `coverage-tile-failures-01`. Four explicit
public-dispatcher failures discard 144 staged vertices while preserving all
96 borrowed prefix vertices. Each failure is followed by the exact next automatic
world recovery frame: 384 vertices and 400 independently projected pixel samples
pass. Four plans retire after readers stop. This proves the fixture's staging
and recovery contract; it does not introduce native renderer transactions or
claim automatic traversal of the deliberately failing callbacks.

The [C09/C10/C12 profile](acceptance/r3-surface-lifecycle.md) passes **29 checks,
12 cases, nine captures and one data artifact** in `coverage-surface-lifecycle-02`.
Four opaque depth scenes check all 65,536 RGBA pixels and depth samples across
two orders and atlas generations. Actual cover absence/replacement invalidates
old captures before borrowed writes. Native damage callbacks use fresh model
and sprite identities after reload; the fixture waits three frames for an
observed ordinary callback before arming damage. Fourteen plans retire after
native world readers stop. Final lighting remains the separate C04/C11 claim.

Both runs use `coverage-build-14`: 349 aggregate Java tests, twelve artifacts and
unchanged bytes for all ten production artifacts. Its collector suite passes
370 tests in 124.651 seconds. The first surface lifecycle attempt remains
[unqualified](../evidence/coverage-diagnostics/surface-lifecycle-01/diagnostic.json):
its collector reversed the native lightmap shorts, and its fixture armed damage
before a post-reload ordinary callback. The fresh run corrects both defects
without weakening sentinel, reader, retirement, pixel or depth checks.

## Preserved failure and remaining gates

The earlier `qualification-coverage-lifetime-01` snapshot failed its
[build](../evidence/rendering-coverage/qualification-20261106/history/lifetime-build-01/build.json)
with three dispatch-fixture compilation errors and was never launched. Its
[log](../evidence/rendering-coverage/qualification-20261106/history/lifetime-build-01/build.log)
retains the missing `setLightValue(int)` call and two incompatible renderer
comparisons. The accepted snapshot overlays exactly three source paths:
`CoverageContext.java`, `TileDispatchModels.java` and `TileDispatchScene.java`,
covering the context guard and dispatch compile fixes. Its fresh aggregate build
and native run are the accepted evidence; the failed receipt is not relabelled.

The following runs remain unqualified, with original producer receipts and
process logs preserved separately from accepted profiles:

| Run | Unqualified result |
| --- | --- |
| [Geometry 01](../evidence/rendering-coverage/qualification-20261106/history/coverage-geometry-01/receipt.json) | The native producer reported success, but collection was rejected because the collector assumed the wrong exact-target atlas inset and ground layer. Fresh geometry 02 passed with the corrected collector; geometry 01 still has no accepted collection. |
| [Support 01](../evidence/rendering-coverage/qualification-20261106/history/coverage-support-01/receipt.json) | The owned-retirement assertion failed; the fixture lacked an explicit program drain. This attempt remains unqualified. |
| [Surfaces 01](../evidence/rendering-coverage/qualification-20261106/history/coverage-surfaces-01/receipt.json) | The native facade-emission assertion failed. This attempt remains unqualified. |
| [Support 02](../evidence/rendering-coverage/qualification-20261106/history/coverage-support-02/receipt.json) | Owned-effects retirement passes, but post-reload particle output fails. This attempt remains unqualified; its missing phase counters do not directly establish the cause. |
| [Support 03](../evidence/rendering-coverage/qualification-20261106/history/coverage-support-03/receipt.json) | Native checks pass, but collection rejects the initial camera. A one-sided Z readiness test admitted the original spawn before server position and ability packets arrived. Support 04 requires the complete registered pose before starting. |

The third candidate's first build receipt also remains rejected: an actively
written tooling log was placed at the checkout root and correctly detected as
changing source. Gradle itself passed. The completed log moved into evidence;
the fresh `coverage-build-03b` receipt passes with all frozen inputs unchanged.

The accepted profiles and [final semantic reconciliation](acceptance/r3-final-reconciliation.md)
close the required library scope of the [R3 acceptance matrix](acceptance/r3-coverage.md).
All fourteen supplemental cases pass, with every original source occurrence
accounted for without labelling owner members executed. Consumer binary/metadata migration is a separate
owner gate. Earlier R2 supersession, reload and retirement
cases remain separately recorded; the lifetime profile does not rerun them.

Owner migration and CCL removal require their own owner work and qualification.
No full-pack, remote multiplayer, user-installation or human-input acceptance is
inferred from this isolated profile. The matrix and implementation ledger remain
owned by the coordinating implementation task.
