# R3 occurrence and behavior gap audit

The registered 16-group map is **not yet an occurrence-complete R3 closure**.
The read-only audit on 6 November 2026 found concrete dispatch, composition and
owner-policy details missing from its executable cases. No source occurrence is
closed by this report. The original inventory and coverage map are unchanged.

The [audit JSON](../../verification/rendering/r3-closure-audit.json) retains all
**4,668 source occurrence IDs exactly once**, grouped by their 188 files, with
incomplete review/proof states. Of the map's 30 source pins, 25 have direct scan
rows: those account for 1,198 occurrences. Another **3,470 rows in 163 files**
still need member-level reconciliation. The remaining five map pins are
transitive behavior references without direct CCL scan rows. These are accounting
counts, not numbers of independent missing features.

The audit binds 26 examined source files to the inventory's exact hashes. The
consumer checkout remains dirty; its HEAD alone does not identify these inputs.
The 2,866 historical binary rows remain separate evidence, without current-source
reachability or CCL-absence claims. The four metadata files retain their separate
owner dependency/conditional-deletion gate.

## Concrete additions to the shared-seam fixtures

These cases exercise declared reusable/native behavior with independently
authored consumer inputs. They do not require migrating the owner repository or
adding a production API by default. Exact source paths, hashes and occurrence
sets are in the JSON.

| Audit | Missing concrete behavior | Required reconciliation |
| --- | --- | --- |
| AUD-01 | `MetaTileEntityTESR` ordinary and fast world routes; machine-position versus neighboring-cover brightness; partial ticks; fast/nonfast callback order. Representative IDs S01211, S01225, S01239, S01253. | Add actual native world TESR and FastTESR body/cover cases with borrowed buffer ownership, asymmetric light and failure/next-render state. Item fast rendering is insufficient. |
| AUD-02 | `AlignedOrientedOverlayRenderer` side/front translation and quarter/half-turn table, S01650–S01690. | Add independent six-side by six-front orientation expectations and textured output. Base oriented overlays do not establish this table. |
| AUD-03 | Item-pipe uncolored restrictive overlay; optical active/config overlay; laser painted and gated emissive sides excluding openings; blocked-arm overlay on four lateral faces after other side overlays. S01383–S01385, S01390–S01411, S01498–S01502. | Add ordered material/color, active/config/layer, terminal exclusion and blocked-arm count cases. The existing 64 connection and 96 border selections remain narrower. |
| AUD-04 | `LargeTurbineRenderer` threefold face scale and offset, white/full-light background versus tinted rotor; `QuantumStorageRenderer` different gas/liquid fill planes and fluid color. S01916–S01999. | Add bounded supplied composition cases across axes, base/rotor switches and empty/partial/full liquid/gas. Keep catalogs and fluid lookup consumer-owned. |
| AUD-05 | `ToolbeltRenderer.renderItem` draws an overridden selected native item followed by its stored belt model. Its five direct CCL rows mostly describe the interface/default transform. | Add nested model/override rendering, selected-stack absence, native contexts and callback-failure/next-item state. A scan of only CCL expressions misses this behavior. |
| AUD-10 | `CoverBase` retains both attachment-axis faces but suppresses laterals with neighboring covers; `CoverDigitalInterface` adds vertical spin/mode transform and a separate offset FLUID glass face. S00103–S00106, S02283/S02286/S02289/S02292. | Add six attachment sides by 64 neighbor masks and explicit spin/mode composition. The glass face uses CUTOUT_MIPPED plus optional emissive routing; its name is not evidence of translucency. |

The frozen numeric corpus remains unchanged. These additional cases need their
own registration and evidence; neither numeric run003 nor generic native cubes
retroactively qualifies them. Findings and exact input policies were sent to
the active native fixture authors.

## Explicit owner and native dispositions still needed

| Audit | Behavior | Boundary |
| --- | --- | --- |
| AUD-06 | `TextureArea` rotates non-square GUI rectangles, compensates extents and truncates integer coordinates; `WorldSceneRenderer` computes camera vectors. | Consumer math/native drawing. Record quarter-turn/rounding/polar-input policy for migration. Do not infer that removing a vector type requires a shared scene renderer. |
| AUD-07 | `ToolEventHandlers` draws grid lines, occupied-side marks and oriented rotation hints. | Native BufferBuilder/RenderGlobal plus consumer predicates and math. G1 hit selection does not prove overlay output. Six faces, thin bounds, flipped hints and state restoration belong to owner acceptance. |
| AUD-08 | Camera-facing/crossed laser beams with heads/tails and scrolling UV; expanded pipe cuboid bloom shells with temperature, insulation and frustum policy. | Conditional effect migration under R3-14. Native sprite hit/destroy particles and generic blur/bloom graphs do not cover these effects. No new particle engine follows from this audit. |
| AUD-09 | Clipboard interactive face GUI, quantum chest borrowed item/count display and other dynamic cover displays. | Consumer UI/input/catalog policy using native dispatch. Actual integration must verify lightmap/transform/callback lifetime. The static cover plate oracle remains narrower. |
| AUD-11 | Facade anaglyph/opaque tint, special lighter input-color reset, maximum incoming/computed light and shader-dependent diffuse/AO behavior. | Explicitly retain or replace owner semantics with revised oracles. Prefer sufficient native lighting; do not infer another OrthLib light engine or shader-mod support commitment. |

Library sufficiency and owner migration are different gates. A native/consumer
disposition may be correct without a new library primitive, but it still needs a
specific capability rationale and an explicit acceptance owner. A broad label
does not permit the occurrence to disappear from the final ledger.

## Repetition and remaining work

There are 2,182 import, typed-declaration or exported-signature rows. They retain
dependency/addon-ABI significance but are not automatically 2,182 distinct
rendering behaviors. For example, `ICubeRenderer` contributes 96 rows largely
from forwarding overloads and its six-face loop; `PipelineUtil` appends the
already-declared opaque color multiplier. Many machine/cover methods only choose
sprites and forward the same rendering operation. Those still require explicit
member review and linkage rather than name-based bulk closure.

The 518 `ToolEventHandlers` rows mostly repeat vector expressions inside a small
number of draw routines. S01439–S01441 likewise represent overlapping scanner
views of one registration call. Conversely, `CoverBase`'s neighbor-culling branch
has no direct CCL call: its enclosing signature is the relevant occurrence
anchor. Semantic review must inspect the whole workflow in both directions.

Pipe flag producers and collision order remain owner policy: connected-only
cover/smaller-neighbor flags do not make every abstract frame mask reachable;
grid-first shapes, framed full-cube substitution and public collision hooks
require the R3-16/G1 and owner signature gates. The existing damage registration
already identifies collision geometry and actual pipe connection bits; this
audit found no additional damage family.

Next, reconcile each remaining member to a reviewed behavior or explicit
native/consumer/deletion decision, then attach accepted fixture receipts to the
required shared seams. Preserve unreviewed rows, current binary/exported
signatures and actual CCL-absent owner execution as separate incomplete work.
