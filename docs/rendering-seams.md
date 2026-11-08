# Native rendering seams and R0 fixture

This is the original R0 implementation record, against the exact Java 26 and
Cleanroom target in `verification/platform.json`. The
[acceptance profile](acceptance/r0-rendering.md) was registered before the
fixture. Subsequent [finite native qualification](capabilities-validation.md)
and [live chunk qualification](chunk-native-validation.md) pass their registered
scopes. The later [R3 report](rendering-coverage-validation.md) records expanded
coverage. Source inspection alone remains distinct from installed qualification.

## Consumer evidence

The fresh [source/binary inventory](../evidence/rendering-obligations/r0-inventory-20261106-03/obligations.json)
records GTCEuR HEAD `e966fcccd423444fb38dd90a61b142eb9f448f6c` plus hashes of all
1,746 Java files and relevant dirty-state metadata. Its 186 CCL-importing files
match the transferred handoff by file hash. Additional selected metadata/string
references include the mod dependency and CCL Mixin connector. The inventory
contains 4,668 source rows (including 662 exported-signature occurrences), 2,866
historical binary rows and four metadata files. The binary lane retains its
original exact JAR identity; it is not asserted to be a current source build.

The [13 reviewed primary workflows](../evidence/rendering-obligations/r0-inventory-20261106-03/primary-workflows.json)
state inputs, outputs, ownership, intentional fixes, proposed target and required
fixture. Their original proof states remain historical; the
[final R3 reconciliation](acceptance/r3-final-reconciliation.md) accounts for
subsequent shared-operation evidence without claiming owner migration. Occurrence counts and a
proposed disposition do not establish a port, a complete call graph, reflection
absence or parity. Source and binary signatures remain accounted for separately.
The tooling uses Java 26 javac trees and the Class-File API without initializing
consumer/game classes; [reproduction](../verification/rendering/README.md) records
its limits and tests.

## Shipped APIs available to the implementation

The current stripped compile artifacts were inspected directly with the pinned
JDK's `javap`. Relevant artifact hashes:

| Compile input | SHA-256 |
| --- | --- |
| `minecraft-patched.jar` | `934fabe632d355de5e9074f01f81e824b7364e771c2ea8946ed227755643e5ec` |
| `cleanroom-userdev.jar` | `9f49f3805d79a1b3dd4b30c0dd2adebc6804285b2040fb91e1922aecbbdbc020` |

| Requirement | Available native seam | Ownership and current proof boundary |
| --- | --- | --- |
| Lit world-model vertices | Public `BlockModelRenderer.renderModelFlat` / `renderModelSmooth`, accepting `IBlockAccess`, `IBakedModel`, concrete state/position and `BufferBuilder` | CPU-side native emission borrows the view and active buffer. The finite-view fixture passed numeric/state checks; a separate real-world native chunk fixture passed capture, worker emission and nonempty upload/publication checks. Arbitrary mod models remain unqualified. |
| Ordinary native dispatch | `BlockRendererDispatcher.renderBlock`, `getModelForState`, model bake registry and the normal `MODEL` route | A consumer can choose a normal baked model/extended state instead of inventing a new enum value. Machine/pipe dispatch and actual-state/extended-state callbacks need a separate real-owner fixture before this replaces existing custom dispatch. |
| Damage retexturing | Public `SimpleBakedModel.Builder(state, model, damageSprite, position)` and `BlockRendererDispatcher.renderBlockDamage` | Native atlas sprite and model remain borrowed. The fixture exercises the builder and native model emitter; exact collision/cover damage geometry remains consumer/R3 coverage. |
| Native item transform | Public `RenderItem.renderItem(stack, TransformType)` | The context-thread item renderer owns its native draw path and model transforms. The fixture qualifies GUI output only; held, dropped and special built-in/fast-machine contexts remain R3 cases. |
| Transparent cover output | Native `BufferBuilder` color attributes and caller-ordered draws with documented blending | Fixture verifies a translucent plane and blend values. Consumer ordering, cover eligibility, facades and interpenetrating mesh sorting remain explicit later obligations. |
| Output and resource lifetime | Native `Framebuffer`, atlas textures, `WorldVertexBufferUploader` | The host creates/deletes only its own FBO attachments. Model/atlas objects are borrowed. Buffer begin, finish, upload and reuse belong to the caller, never an OrthLib geometry description. |

These public seams justify an initial mesh emitter without a Mixin, renderer
replacement or enum injection. They do not prove that every inspected Reloaded
callback can use an ordinary baked-model route unchanged. Those unresolved
dispatch obligations remain in the behavior map.

## Executable fixture

`src/renderProbe` is a development-only ServiceLoader provider for the shared
platform probe. It contributes no mod entrypoint or production API. The build
packages it together with the platform probe into a separately remapped SRG
fixture; the production root/core/testkit and optional MUI artifacts exclude it.
The provider name is `rendering`, and all assertion IDs start `rendering_`.

The finite view exposes only native stone/air, biome and deterministic light
values. It holds no `World` or provider, rejects wrong-thread use, counts every
callback, and rejects a radius or call-budget overrun. Flat and smooth emissions
are checked against the native BLOCK format. Negative-position emission must
change only XYZ, preserving UV/color/light bytes. The native AO path must produce
a color difference in the deliberately asymmetric neighborhood. BLOCK does not
carry vertex normals; the fixture explicitly reports that limitation.

Four 192x192 native framebuffer captures cover a lit block, GUI-transformed item,
native damage overlay and transparent cover. Numeric assertions check foreground,
damage differences and alpha-blended RGB values. All captures come from actual
`glReadPixels`; there is no generated substitute. Each fixture FBO is deleted and
queried for logical GL-object retirement before its owner returns.

The host restores and compares its explicit state set on normal and injected
exception exits: separate draw/read FBOs, renderbuffer, viewport, program,
projection/modelview matrices and depths, texture bindings/enables on default and
lightmap units, cached lightmap values, blending factors/enables, depth
function/mask/clear value, alpha function/reference, lighting, rescale normal,
culling mode/enable, fog, scissor, framebuffer sRGB, shading, pixel alignment and
current/clear colors and color mask. Cached native state changes use
`GlStateManager`/`OpenGlHelper` where those APIs own the corresponding state.
This is a fixture-host contract, not an unrestricted production GL-state wrapper.

## Live native chunk fixture

`src/chunkProbe` is a separate client-only development mod, with its registered
profile in `docs/acceptance/chunk-rendering.md` and isolated launcher/collector in
`verification/chunk`. It creates a disposable real integrated world and owns one
native `RenderChunk` plus one native `ChunkRenderDispatcher`; it does not replace
Minecraft's world renderer or dispatcher. The source-bound aggregate build and
installed execution passed; [the exact review](chunk-native-validation.md)
records 316 build tests and 26 native checks with the qualification limits.

The selected native `RenderChunk.makeCompileTaskChunk` calls the public/protected
cache hook synchronously before the dispatcher offers the task to its worker
queue. The fixture captures request ID, actual world identity/incarnation and
resource generation at that boundary. Its `ChunkCache` subclass delegates actual
block/light answers and counts bounded native worker reads. A real live cache is
explicitly not an immutable snapshot, and capture may access the native provider.

The native rebuild runs unchanged on a native worker. A bounded latch after CPU
preparation gives the host time to supersede, reload resources or retire the
world. Native cancellation occurs before reload/retirement; replacement requests
capture new identities. `setCompiledChunk` records admission identities and
delegates unconditionally. A stale callback therefore fails the fixture rather
than being filtered by its observer. Vanilla publication itself supplies no
general world/atlas revision check; this responsibility remains with the host.

For a nonempty solid layer, the fixture pumps native upload futures on the
context thread, checks actual uploaded BLOCK-format bytes and packed light, then
records publication. Empty-layer completion scheduling is outside this proof.
Only the private render chunk's four VBOs and dispatcher workers are retired.
The normal world renderer supplies the separately captured world frame. The
fixture also records successful return through native world shutdown to the main
menu. Neither a screenshot nor a successful synthetic view substitutes for these
worker, identity and retirement assertions.

## Accepted gate and remaining work

The finite rendering and live chunk profiles passed their exact installed
acceptance checks on 2026-11-06. R0's feasibility gate is closed for these native
seams. R2 can use the demonstrated capture, borrowed-buffer, nonempty upload and
explicit host cancellation protocol while developing its own execution API.
The finite main-menu view is not evidence of live-world coherence; the live cache
also remains mutable and does not supply a general world revision.

R3 still owns the wider machine/pipe/cover/damage/material and item-context matrix.
No CPU allocation or rendering-speed improvement is claimed by R0; R2 compares
registered same-target kernels before selecting packed layouts, fusion or scratch
retention. No CCL facade, Reloaded migration, final dependency removal or full-pack
qualification is included here.

## Provenance

The native fixture is independently authored around public shipped APIs. Consumer
source is inspected to define behavior obligations; no CCL/Reloaded implementation
is copied into OrthLib. The original handoff and CCL LGPL-2.1 attribution context
remain preserved. Native Minecraft textures/models are resolved from the running
game's own atlas and are not embedded in the fixture artifact.
