# R3 closure reconciliation

This is the closure checklist for the **4,668 source occurrences, 611 member
groups, 16 coverage groups and 15 open gap families** in the
[disposition ledger](../../verification/rendering/r3-dispositions.json).
It does not change that ledger's acceptance states. The
[companion record](../../verification/rendering/r3-closure.json) binds this
review's inputs, bounded accepted receipts and conditional-plan decisions.

**Passing the five existing native profiles is not sufficient by itself.**
Independent review found declared composition and output oracles that those
profiles do not yet exercise. The additions below concern reusable contracts
and public native seams. None currently demonstrates a need for a new production
API, donor compatibility layer or Mixin.

## Evidence available at this review

Update: surfaces (91 checks, 36 captures), support (41 checks, nine captures)
and supplemental C08 nested items (31 checks, 20 captures) have since passed
independent native collection. Their exact receipts are now bound in the
companion record. [C08 acceptance](r3-nested-items.md) covers the requested
nested composition, host routes, reload and failures. [C13 acceptance](r3-item-transparency.md)
also passes 22 checks and 66 captures: both native item branches, explicit
orders, opposite views, depth writes and 700,416 independently checked pixels.
The [composition profile](r3-composition.md) additionally passes C01/C02/C03/C05/C06:
27 checks, 304 cases, 623 native passes and 120 pixel tiles.
[C14 effect failures](r3-effect-failures.md) passes 35 checks, two injected
failures and two immediate recoveries, with borrowed state preserved and all
owned graph objects retired. [C04/C11 world lighting](r3-world-lighting.md) also
passes 36 checks, 96 actual-world cases and 2,654,208 independently checked
pixels. [C07 tile failures](r3-tile-failures.md) now passes 53 checks and four
failure/recovery pairs; [C09/C10/C12 surface lifecycle](r3-surface-lifecycle.md)
passes 29 checks and 12 cases. All fourteen supplemental checks have accepted
native receipts. The [final semantic reconciliation](r3-final-reconciliation.md)
now closes the required library scope and records every original member and ID,
while preserving owner migration and conditional-service boundaries.
The earlier review narrative below is retained as context for
the original checklist and does not supersede these later receipts.

The installed item collection passes **34 checks and 36 captures**. It covers
the declared GUI, first/third-person, dropped-item, transform, tint, built-in
dispatch and bounded next-item/state cases. It does not contain selected-item
override composition or translucent-item blend/order cases.

The installed lifetime collection passes **26 checks and two captures**. It
proves concurrent native worker/builder leases, shared immutable plans, queued
cancellation, capture failure, bounded owned staging and cleanup. It does not
claim admission before every native allocation, native builder-pool return or
VBO-content/pixel equality.

The later installed geometry collection also passes its bounded registration:
**72 checks, 53 native cases, 19 captures and 64 data artifacts**. Its detailed
packed/material corpus and its native case count remain distinct. This accepts
that baseline and leaves C01–C07/C09's stronger declared oracles visible.

All three use OrthLib SRG JAR SHA-256
`8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390`.
Their probes, source archives and input fingerprints differ and remain
separately bound. The same production JAR has accepted R2 and R1 regression
receipts, allowing narrowly stated inheritance of their unchanged contracts.
Numeric run003 remains CPU/exported-artifact evidence, without GL or Minecraft.
At the initial review, surfaces, support and all supplemental cases needed
fresh passing runs and independent collection. A failed or superseded attempt remains historical
evidence.

## Required additions before the shared matrix can close

Register exact inputs, expected outputs, bounds and failure points before each
addition runs. Reuse cases across rows where they prove the same operation;
do not duplicate an entire Cartesian product merely to increase counts.

| Check | Exact missing behavior and minimum useful fixture |
| --- | --- |
| C01 BLOCK UV output | Draw the asymmetric six-face/nonunit checker and edge markers through native **BLOCK** output, including DOWN V orientation. Compare projected interior/edge pixels and packed UVs. Existing checker pixels use ITEM only. |
| C02 Aligned overlay table | Independently declare all six sides × six front directions from the pinned aligned renderer's translation/quarter/half-turn policy. Verify UV corner positions and representative asymmetric native output. Simple-oriented sprite-role selection is a different table. |
| C03 Color operations | Use nonwhite asymmetric source colors and distinguish replacement from multiplication, with zero/fractional/full alpha and exact channel rounding. Verify immutable source arrays, actual native words and a subsequent differently colored draw. The scaled-composition fixture may supply these cases. |
| C04 Real-world lighting | Emit the same body/overlay through actual flat/AO dispatch in a controlled asymmetric real neighborhood, including opaque/translucent neighbors, zero/self-lit states, dark/lit changes and emissive enabled/fallback. Record query/thread footprint and independently expected or predeclared bounded corner RGB/light; compare ordinary/emissive interior pixels and fresh sprite use after reload. Current detailed asymmetry uses a finite view; the actual-world row only bounds the output. |
| C05 Scaled/fill composition | Turbine: six axes, threefold scale/offset, base/rotor switches, white full-light background and independently tinted rotor. Quantum: six fronts, empty/partial/full gas and liquid fill, distinct fill planes/colors, shell/rim bounds and face-request counts before admission. Verify submitted and emitted attributes/order separately. |
| C06 Transform composition | Extended multiblock: base first, then front-axis quarter turns and the special DOWN/Z-up adjustment for later overlays. Miner: DOWN inlet followed by lengths 0/1/several with cumulative Y-minus-one translation and fixed .25–.75 lateral bounds. Compare independent matrices, vertex/normal/UV output and absence/count boundaries. Actual state production and pipe-length policy remain owner work. |
| C07 Tile callback failures | Inject ordinary and FastTESR body/cover failures at declared points, including before borrowed-buffer append. Observe real dispatcher callbacks, preserve any preexisting prefix, restore the state the fixture touched, and render a subsequent valid ordinary/fast frame. Current tile cases execute successful frames and inspect cleanup code; that does not execute the exceptional path. |
| C08 Nested items | Empty and distinct A/B selected stacks; native override resolution with null world/entity; selected model before a retained base/frame model; one outer transform and no inner reapplication. Exercise actual GUI, both-handed first/third-person, dropped and reload paths; add override and post-selected-draw failures with immediate cleanup/next-item output. Pin native tool-model transforms and 18 raw transform rows. Literal CCL `DEFAULT_TOOL` numeric compatibility is an owner choice, not an OrthLib API. |
| C09 Frame/border depth | Explicit overlapping base/frame/border/cap scenes with depth enabled and independent visible/occluded pixel regions, before/after reload. Make stale sprite use observable through changed resource content/layout or verified fresh sprite identity. Nonblank/distinct six-view images do not prove depth or coplanar-artifact behavior. |
| C10 Cover state replacement | Capture a concrete present cover; change it to absent and to a distinct immutable cover input. Reject old captured input before writes, then admit absence/replacement with the expected output. Changing an otherwise unrelated request token alone does not establish the cover-state cases. |
| C11 Facade lighting | Preserve the native per-vertex input attributes, then independently verify final flat/AO per-corner RGB and sky/block light using asymmetric inputs/neighborhoods. Current visible facade draws whiten/fullbright their display inputs, and the collector explicitly leaves final AO color unqualified. State that inherited native lighting replaces the donor's special lighter; do not imply anaglyph/ShadersMod/custom-lighter parity. |
| C12 Damage after reload | After actual atlas reload, perform a destroy-stage draw with fresh sprite/model admission; reject stale-generation emission. Record bounded retirement of old plans after native readers stop. Reconcile the original “not retained across generation” wording with safe reader lifetime: no stale admitted use, rather than claiming old CPU references instantly disappear. |
| C13 Item transparency | Overlapping fractional-alpha baked-item quads with explicit consumer traversal/segment order, opposite views and independently calculated interior blend/depth pixels; verify the next ordinary item. Native chunks camera-sort; both native item branches preserve ordered model quads/lighting segments. An opaque item capture does not prove this case. |
| C14 Effect-stage failure | Throw after a graph target is bound or an intermediate stage has drawn; immediately verify the declared FBO/viewport/program/texture state, borrowed inputs and owned-target retirement, then run a successful graph. Existing failed shader replacement and an exception inside a program binding do not execute this graph cleanup path. |

For R3-15, the prepared particles all use one explicit tint. The original
absent/default-tint clause is conditional on promoting an adapter. **No production
particle adapter is promoted.** Record that scope explicitly. If the handoff
claims a reusable optional-tint adapter contract, add neutral/absent tint and a
tinted-to-untinted native sequence; otherwise do not claim that contract.

The composition review also checked the exact pinned CCL3.3.10 bytecode:
`ColourMultiplier` shares one operation slot, and its white multiplier declines
to load. The last successful multiplier replaces an earlier one. Therefore a
colored rotor cannot blindly be described as multiplying an earlier paint
multiplier; a white rotor can leave that earlier multiplier selected. Supply
explicit effective pass materials for AUD-04 and keep C03's independently
declared raw-color multiply/replacement operation separate. This source review
does not adopt or reproduce the donor operation hierarchy.

## All 16 groups

“Prepared” below means source and collector design are present, not that the
native result passes. Each group needs its exact registered evidence and relevant
cross-links; an accepted item or lifetime subset never accepts the whole row.

| Group | Closure requirement | Consumer boundary |
| --- | --- | --- |
| R3-01 geometry | Numeric003 plus prepared native attributes/origins, C01/C02/C05/C06 and exact R2 rejection/sentinel evidence. | Supplied shapes and transform choices; no broad vector-library compatibility. |
| R3-02 color | Numeric bytes, prepared block/item tint and blend cases, accepted item subset, C03. | Color-operation selection; native block/item rounding rules remain distinct. |
| R3-03 lighting | Prepared light axes/full-bright/material policies plus C04; cross-link C11 for facade output. | Layer/config/activity choices; no replacement light engine or bloom-layer ownership. |
| R3-04 dispatch | Prepared MODEL/actual/extended-state/rebuild replacement cases, accepted built-in items and actual tile dispatch. No extra MODEL semantic gap found. | Actual Reloaded registrations, lookup and addon contracts. |
| R3-05 machines | Prepared full/inset masks and independent composition plus C02/C05/C06/C07. | Catalog, paint/front state and owner admission producers. |
| R3-06 items | Accepted bounded item profile plus C08; C13 for the transparent subset. | Selected-stack/catalog choice and legacy transform preservation. |
| R3-07 pipes | Numeric widths/all 64 masks, smaller/covered precedence, prepared specialization/material cases and six-view native representatives. Execute/collect AUD-03; no further geometry/material case gap found. | Connectivity producers, actual bloom hook and zero/reversed collision carriers. |
| R3-08 frames/borders | Prepared64 frame masks,96 border cases and32,768 blocked admission rows with shared templates, plus C09. | Reachable producer configurations; numeric enumeration is not that many native draws. |
| R3-09 covers | Prepared2,304 inputs/576 native draws and callback cleanup, C10 and AUD-10 composition. | Cover selection, state production and interactive display behavior. |
| R3-10 facades | Prepared projection/UV/tint/input preservation/bounded callbacks/reload plus C11. The six inset-wall camera correction must retain geometry and visibility requirements in a fresh receipt. | Represented-state lookup, native override policy and donor-specific lighter features. |
| R3-11 damage | Prepared collision-only selections, all stages/views, invalid/empty/failure cases plus C12. | Which owner collision shapes and actual connection bits are supplied. |
| R3-12 transparency | Prepared chunk ordering/upload/blend/depth/reload/supersession plus C13. Apply the preserved corrected item-order oracle. | Item order and layer/offset policy; no global OrthLib sorter. |
| R3-13 lifetime | Bind unchanged R2 preflight/mid-call/post-CPU invalidation and accepted lifetime concurrency/queued-cancel/capture-failure. Complete C07/C08/C10/C12/C14 in their specific helper paths. | Host synchronization, request cancellation, publication and native allocations outside OrthLib control. |
| R3-14 effects | Exact same-artifact R1 workflow receipt, prepared14 independent blur/bloom stage outputs at two sizes, and C14. | Declared fixture algorithms only; donor beam/bloom algorithm migration remains conditional. |
| R3-15 sprites/particles | Prepared native missing/animated/reloaded sprite ownership,98 supplied particles, output and retirement; fresh support receipt. Resolve optional-tint scope as stated above. | Spawn/temperature/beam policy; no parallel particle engine or strict world-query claim. |
| R3-16 picking | Link accepted pure G1 and prepared957 supplied-policy cases on actual client/integrated-server threads. | No owner adapter, arbitrary world trace, dedicated-server side claim or DIS-03 degenerate-carrier parity. |

R3-13 inheritance is a **composition of named proofs**: pure preflight/thread
tests before OrthLib work; actual native queue cancellation before worker
execution; R2 typed rejection before sink access; mid-emission invalidation with
explicitly discarded writes; actual host cancellation before publication after
supersession/reload/retirement; and bounded cleanup. Do not rename this an
exhaustive live event-by-phase Cartesian test or admission before all host
allocation. If the public handoff promises either stronger contract, add its
missing cases instead of reusing this narrower proof.

## All 15 gap families

| Gap | Library closure decision | Remaining owner work |
| --- | --- | --- |
| AUD-01 | Mandatory actual ordinary/FastTESR seam and C07. | Actual holder/cover registration, global-renderer and brightness-selection policy. |
| AUD-02 | Mandatory C02; sprite-role tables do not substitute. | Catalog/front/side state. |
| AUD-03 | Mandatory prepared pipe material/blocked-arm cases; await exact result. | Connectivity/activity/config production and installed bloom integration. |
| AUD-04 | Mandatory C03/C05. | Fluid lookup/capacity, tier/catalog and dynamic item/count display. |
| AUD-05 | Mandatory C08 through sufficient public native item APIs. | Toolbelt inventory selection and old transform-table compatibility. |
| AUD-06 | Explicit native/consumer math disposition; no missing shared service demonstrated. | GUI rounding/quarter-turn policy and preview-camera inputs. |
| AUD-07 | Explicit native line/buffer disposition; no MeshQuad line contract is promised. | Grid predicates, marker transforms, per-vertex line color and overlay cleanup. |
| AUD-08 | Conditional donor effect migration, outside the two independently declared R3-14 fixture algorithms. | Beam endpoints/fade/scroll/heads, temperature/insulation/frustum policy and custom manager retirement. |
| AUD-09 | Native UI/display policy is owner work; shared dispatch and failure/lifetime proof remain mandatory in R3-04/13. | Interactive text/catalog/input behavior, partial-tick displays, selected side and actions. |
| AUD-10 | Mandatory prepared six attachments ×64 neighbor masks and six attachments ×four spins ×six modes; qualify separate FLUID base/glass. Cross-link optional emissive routing to R3-03 if claimed. | Mode/slot updates, invalidation and dynamic display. FLUID glass is cutout, not a transparency result. |
| AUD-11 | Document inherited native lighting as the supplied adapter route and pass C11. | Retain/revise donor anaglyph, special lighter resets/max-light and shader-mod semantics explicitly during migration. |
| DIS-01 | Mandatory C06 extended orientation. | Multiblock state/front/up production. |
| DIS-02 | Mandatory C06 repeated segment composition. | Length/world-state policy. |
| DIS-03 | Positive `Bounds3` scope and explicit native-carrier alternative/owner decision; no new shared API justified by this source carrier alone. | Choose normalization/omission or native zero/reversed bounds, then test six directions, indexed ties and payloads on both sides. |
| DIS-04 | Explicit native `POSITION_COLOR` disposition; textured mesh support is unnecessary. | Six preview faces, centered1.01 scale, additive state, monitor alpha100 versus JEI alpha255. |

Owner-only means that the operation's semantics come from an owning mod's data,
actions, catalog or extension contract and the needed primitive is already
available. It **does not** mean that a missing shared rendering, nesting,
exception, lighting or buffer-lifetime proof can be relabelled policy. The
tables above apply that distinction member-by-member through the ledger.

## Closing an occurrence without claiming migration

For each member, separate its dependency/signature, reusable operation and owner
policy aspects. Attach a passing, exact-case receipt to each promised shared
operation, or a source-backed sufficient public-native route with its required
seam proof. Record a specific owner/deletion disposition for the remaining
aspects. Mixed members may therefore have a qualified library prerequisite and
an unimplemented owner workflow simultaneously.

The final reconciliation must account for every original ID and every mandatory
case, with no unresolved required library behavior. Imports, fields and
overlapping scanner matches inherit the reviewed member's dependency rationale;
they do not become independently implemented features. Keep separate statuses
for **library capability satisfied**, **native public seam sufficient**,
**owner migration pending**, and **conditional deletion pending**. Do not turn
all 4,668 `proofStatus` fields into `passed` because a small set of fixtures passed.

The 2,866 historical binary references, four metadata files, addon ABI, actual
consumer dependency removal, Fugue path and CCL-absent installed run remain the
separate Reloaded migration gate. Their incomplete state does not require
OrthLib to reproduce donor APIs. Conversely, recording them is not evidence
that CCL has been removed. Full-pack, physical-input and human visual acceptance
remain distinct claims.

## Conditional master-plan obligations

W3 and U1 explicitly do not block rendering handoffs. The current conditional
decisions are evaluated scope decisions, not implemented or native-qualified
services.

| Obligation | Condition evaluated | Work actually required now |
| --- | --- | --- |
| W3 arrival | W1 is qualified. The refreshed owner still lacks a request-scoped application/completion/cancellation protocol, and no Riven arrival adopter is identified. Queue presence, timeout or position polling cannot establish authoritative effects. | Retain unpromoted status and exact owner/adopter evidence. If both missing conditions arrive, implement the defined at-most-once transition protocol and installed client/server failure-ordering cases. No speculative movement wrapper. |
| U1 text | The selected shipped Kirino sources supply paired measurement/drawing and paragraph/styled APIs. No named consumer demonstrates an unmet requirement. Lack of shaping/bidi alone is not demand. | Retain unpromoted status. If a concrete gap appears, prove the exact native seam and paired metrics/draw/reload with host presence/absence. No parallel font engine now. |
| GC/AOT | The final [X5 experiment](../experiments/x5-runtime-startup.md) completes 90 registered startup measurements with stable baseline, exact artifacts, actual cache admissions, six invalidation checks and output parity. Mapped and streamed caches benefit that exported-consumer process; streamed versus mapped does not meet its registered benefit gate. | Retain default production policy. The native launcher's final-field debug mode and custom loader prevent promoting the experiment's AOT-linked cache. Existing native CDS remains separately observed. No JEP 522 attribution, cross-collector or whole-game benefit is established. |

All 25 world families retain individual dispositions in the companion record:

| Families | Current condition and implementation boundary |
| --- | --- |
| W01/W15 | Minimal domain/bounds/full-coordinate contracts are promoted within qualified W0/W1 scope. |
| W02/W03/W04 | Only the selected bounded provider observation is promoted. The diagnostic needs no retention/tickets; arbitrary collision callbacks are not admitted. |
| W08/W14/W17/W19/W20 | Only the named finite vertical support query is promoted. Landing, sparse traversal, region/world rays and native collision generalizations need their own refreshed caller/gap/budget. W19 fill/clone repair stays owner work. |
| W05/W06/W07/W09/W10 | Conditional W3 protocol/owner compositions; authoritative completion and adopter conditions remain unmet. Existing incarnation values alone do not promote arrival. |
| W11/W12/W16/W22 | Targeted owner investigations/repairs, outside OrthLib's current implementation. Historical candidates are not proof of a current defect or authorization to patch the owner. |
| W13/W18/W21/W23/W24/W25 | Deferred until a named consumer demonstrates missing semantics. No promoted caller/owner-seam reproduction exists in the current handoff for these families. This is absence of promotion evidence, not a fresh proof that every historical owner issue disappeared. |

Before promoting any deferred family, apply the catalogue's six gates: named
consumer, refreshed owner revision/gap, sufficient public API check, isolated
native reproduction, budget/thread/incarnation/cancellation/lease contract and
exact optional-runtime qualification. The present finite observation/query
receipts do not satisfy those gates for all 25 families.

The final library handoff can close once required shared cases and this explicit
accounting pass, the exact candidate/build/platform/regression evidence is
bound, and conditional decisions are recorded. It must continue to state the
unpromoted and owner-migration boundaries above.
