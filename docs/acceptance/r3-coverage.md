# R3 rendering coverage and closure map

Registered on 6 November 2026 before R3 qualification. This document turns the
reviewed consumer workflows into executable acceptance obligations; it introduces
no production API and claims no consumer migration.

Closeout note, 7 November 2026: [final reconciliation](r3-final-reconciliation.md)
accounts for all required shared operations and accepted supplemental checks.
The original machine-readable map and its proof states remain historical;
current library-scope acceptance is recorded in that separate reconciliation.
Consumer migration, ABI and CCL-removal gates remain separate.

The machine-readable [coverage map](../../verification/rendering/r3-coverage.json)
maps all **13 primary workflows** to **16 behavior groups**. Its 45 source anchors
come from 30 current Reloaded files, whose bytes were rechecked against the
[R0 inventory](../../evidence/rendering-obligations/r0-inventory-20261106-03/obligations.json).
The consumer HEAD is `e966fcccd423444fb38dd90a61b142eb9f448f6c`, but that checkout
is dirty: the recorded file hashes, rather than HEAD alone, identify the reference.
The platform remains the exact Java 26 target in `verification/platform.json`.

The inventory's 4,668 source rows, 2,866 historical binary rows and four metadata
files remain preserved. Mapping reviewed semantics does not close every occurrence
or turn the historical JAR into a current source build. Each pinned file in the
coverage map links its source occurrence IDs; unreviewed references retain their
existing incomplete status.

## Gate and ownership rules

R0's finite-view output is qualified separately in
[capabilities validation](../capabilities-validation.md). Its real chunk-worker
capture/publication fixture is a further prerequisite. Neither proof establishes
machine dispatch, pipe policy, facade projection or held/dropped-item behavior.
[R2](r2-mesh.md) must then qualify its exported mesh contract and select its
internal representation using the registered measurements before R3 expands it.

An OrthLib fixture can express a consumer workflow using independently authored
inputs derived from the pinned source. It must execute the actual native seam
and provide numeric, framebuffer and ownership evidence. It does not need to
migrate Reloaded or make GTCEu a mandatory dependency. The actual owner adapter,
tile lookup, addon signatures and installed consumer behavior remain separate
owner gates. A generic cube or renamed item-transform argument cannot substitute
for a missing workflow fixture.

Native APIs retain model/atlas ownership, lighting, layer sorting and item
contexts. Consumers retain machine validity, connectivity, cover eligibility,
paint/material choice, catalogues and effect composition. OrthLib supplies only
the demonstrated reusable geometry/material/plan/emission behavior. A
`consumer helper` disposition still requires the new library primitives to
express the declared inputs correctly; it is not permission to skip coverage.

## Required mesh behavior matrix

The IDs below are stable acceptance-group identifiers, not implemented test names.
Their fixture IDs, exact references, minimum cases, dependencies and output
oracles are recorded in the coverage map. Every row began incomplete at
registration. The final reconciliation supplies each row's bounded library/native
evidence without relabelling the original map or claiming owner execution.

| Group | Required fixture and important cases | Ownership and disposition |
| --- | --- | --- |
| R3-01 Geometry and UV | `r3_geometry`: six face windings, nonunit bounds, DOWN V mirroring, reflected/nonuniform transforms, singular rejection, negative seams and large origins before local float conversion. Check positions, UV corners, culling and ITEM normals. | OrthLib geometry with native formats. BLOCK has no normal attribute; do not claim ITEM normal proof from BLOCK bytes. |
| R3-02 Color and tint | `r3_color`: asymmetric RGBA, channel boundaries, multiply versus replace, alpha extremes/fractions, native block/item tint and successive draws. Verify logical inputs separately from native vertex bytes, format and byte order. | Library encoding; consumer paint/tint choice; native color providers. Donor logical `RRGGBBAA` and native logical tint `AARRGGBB` are distinct; little-endian RGBA vertex bytes read as `ABGR` through an int view. |
| R3-03 Light and emissive | `r3_lighting`: asymmetric actual neighborhood, flat/AO paths, self-lit states, independent sky/block components, `(240,240)` overrides and emissive-disabled fallback. Check native reads, packed light, AO corners and pixels. | Native lighting/AO; consumer emissive/layer policy. No second light engine. |
| R3-04 Dynamic dispatch | `r3_dispatch`: fixture-owned native MODEL block, dynamic immutable inputs, actual/extended state, bake replacement, invalid input, world and built-in item routes. | Prefer sufficient public model/state/item hooks. Record a concrete missing behavior before any Mixin or enum injection. Actual Reloaded registration is owner work. |
| R3-05 Machine composition | `r3_machine`: base/overlay and independent plate consumer; all 64 side masks, boundary versus inset faces, allowed/rejected layers, independent covers and material changes. | Consumer selects policy; library emits admitted descriptions. Throwing callbacks must clear transient state. |
| R3-06 Item contexts | `r3_items`: machine-like, pipe-like and facade-like inputs; actual GUI, held first/third-person and dropped paths; all nine transform values as additional transform-level cases; optional fast geometry and exceptions. | Native item context; consumer represented-stack/fast-render policy. Verify ITEM attributes and state restoration, including the next unrelated item. |
| R3-07 Pipe geometry | `r3_pipe_connections`: all 64 connection masks over the frozen distinct thicknesses; opposite openings, caps, covered ends, cable layers and wood/material variants. | Consumer shape/connectivity selection using library emission. Check all numeric cases plus representative native views in six directions. |
| R3-08 Frames and borders | `r3_pipe_frame_restrictor`: frame bounds `0.001..0.999`, all 64 cover masks and six faces × 16 border masks. Blocked-but-disconnected directions must not add a restrictor. | Consumer frame/border/texture policy. Independent 96-case orientation table, overlay order and depth/reload checks. |
| R3-09 Covers | `r3_covers`: six sides; positive/zero thickness; front/back eligibility and reversal; plate paint versus cover tint; independent layers and replacement. | Consumer cover policy; reusable supplied transforms/materials. No plate/collision face for zero thickness. |
| R3-10 Facades | `r3_facades`: general/per-face native quads, partial/sloped/tinted models, six-axis projection, edge/UV/tint handling, flat/AO paths, overrides and reload. | Native model/state/color callbacks; consumer appearance view/projection/cache policy. A missing reusable quad operation remains unresolved until R2 establishes the sufficient seam. |
| R3-11 Damage | `r3_damage`: non-cubic machine and cover collision geometry; pipe base plus actual connection bits; all destroy stages; six views; negative positions and failures. | Consumer chooses damage geometry, which may differ from visual geometry. Native destroy sprite remains borrowed. |
| R3-12 Transparency | `r3_transparency`: overlapping surfaces viewed in opposite orders; opaque/cutout/translucent composition; native camera-sorted chunks and fixed-order baked items with explicit consumer ordering; reload/supersession. | Native chunk sorting/upload owner; native items retain ordered model quads/lighting segments, with consumer layer/offset and item-order policy. Verify blend/depth output and state against each declared policy. |
| R3-13 Lifetime | `r3_mesh_lifetime`: reload, supersession and world retirement between phases; rejected/failed dispatch, cancellation and exceptions; concurrent bounded scratch. | Host owns request capture, explicit cancellation, finalization and upload. Library releases only owned staging. Observe actual native publication and writes. |

The first consumer chain remains
`MetaTileEntityRenderer.renderBlock` → `MetaTileEntity.renderMetaTileEntity` →
`Textures.renderFace`. Pipe evidence separately preserves actual connection bits,
visual/neighbor/cover bits and blocked-border policy. In particular, smaller-neighbor
caps and covered-end offsets take different branches; testing only a straight pipe
cannot close them. Before execution, freeze the fixture's thickness/material set
from the pinned owner definitions. A convenient sample is not evidence for every
owner pipe type.

The facade case needs its own independent numeric oracle. Native quad lookup
alone does not prove the reference's plate-axis projection, soft bounds, side UV
remapping, tint treatment or lightmap conversion. Foreign model/state callbacks
must declare their permitted thread and read footprint. A finite or live rendering
view does not automatically grant strict nonloading or immutable-snapshot semantics.

## Existing prerequisites and conditional support

| Group | Current scope | Further proof required |
| --- | --- | --- |
| R3-14 Programs and effects | R1's program contract is qualified in [capabilities validation](../capabilities-validation.md). GUI source/cache policy and FBO composition stay consumer-owned. | Each separately declared bloom/blur/effect requires its own stage order, dimensions, uniforms, output, resize/reload and attachment-lifetime proof. A solid-color program fixture does not migrate those effects. Ordinary meshes do not depend on R1. |
| R3-15 Sprites and particles | Existing native `TextureMap`/sprite and `ParticleManager` ownership is preferred. There is no demonstrated need for a second sprite registry or particle engine. | Qualify missing/animated/reloaded sprite behavior. If a small particle adapter is needed, prove deterministic count, six hit faces, thin/full bounds, tint, absent sprite, actual rendering and retirement. Consumer landing rays do not become W1 nonloading queries. |
| R3-16 Cover picking | G1's pure indexed-hit contract is qualified. Shape order, cover/grid meaning and world tracing remain consumer-owned. | An added native adapter needs identical supplied client/server geometry and cover/pipe/primary/unknown-payload policy fixtures. Pure G1 tests do not establish side parity. |

## Primary workflow accounting

Every row of the reviewed primary workflow table maps as follows. The source
anchors and original dispositions are preserved in the JSON.

| Primary workflow | Coverage groups |
| --- | --- |
| MTE-DISPATCH | R3-04, R3-06 |
| MTE-WORLD | R3-01, R3-02, R3-03, R3-05, R3-09, R3-13 |
| MTE-ITEM | R3-06 |
| MTE-DAMAGE | R3-11 |
| PIPE-WORLD | R3-03, R3-04, R3-07, R3-08, R3-09, R3-12, R3-13 |
| PIPE-ITEM | R3-06, R3-07 |
| PIPE-CONNECTIONS | R3-07 |
| PIPE-FRAME | R3-08 |
| PIPE-RESTRICTOR | R3-08 |
| GUI-PROGRAM, GUI-UNIFORMS, FULL-IMAGE | R3-14 |
| COVER-HIT-POLICY | R3-16 |

## Owner gates and intentional differences

Actual Reloaded adapters, catalogs, exported addon signatures and final dependency
removal stay in its own project. The source records several behaviors requiring
explicit revised oracles if changed: transient item stacks and render-layer/thread-local
state are not always cleared on exceptions; `FacadeBlockAccess` compares some
`BlockPos` objects by identity; facade item caching keys block/meta while visual
overrides or tint may depend on more inputs. OrthLib need not reproduce those
limitations. They must not be silently counted as legacy parity or repaired in the
owner repository by this task.

The current occurrence inventory has no CCL config, packet/network, model-loader
or ASM API dependency in those package groups. This supports **no demonstrated
shared capability to implement**. It does not establish reflective absence or
authorize deleting arbitrary donor facilities. Actual native packet scheduling,
particle policy and shader reload packets remain consumer-owned.

The CCL description-only Mixin and its conditional connector receive a conditional
deletion disposition for the later owner migration. They need no replacement
OrthLib description service. Their present files/configuration are unchanged.
CCL dependency metadata, binary/exported signatures, reflection candidates and
Fugue's conditional path remain subject to fresh scans and an actual CCL-absent
owner run. Full-pack, multiplayer, physical-input and human visual acceptance
remain separate claims with their own evidence.

Facade source explicitly credits ThermalDynamics-derived code, and the particle
helper records copied `CustomParticleHandler` material with a color addition.
This mapping uses those as behavior references only. Future implementation must
remain independently authored or preserve truthful adaptation provenance and
applicable notices; a new namespace alone does not establish independence.

## Closing R3

Each required fixture must bind source, exact target, artifact, input cases and
numeric/framebuffer/lifecycle output to a collected receipt. Thresholds and
tolerances are registered before execution. Missing evidence is incomplete;
parity failure invalidates performance claims. Screenshots supplement numerical
and state oracles and do not constitute human acceptance.

The final matrix must account for newly discovered mandatory behavior before
claiming completion. It must link each reviewed workflow to its implemented,
native or consumer disposition and accepted fixture. Unreviewed source/binary
occurrences cannot be silently closed by a passing generic fixture. Library R3
coverage and the separate owner CCL-removal gate remain distinct results.
