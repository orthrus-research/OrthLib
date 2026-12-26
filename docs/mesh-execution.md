# Mesh descriptions and native execution

OrthLib describes bounded local geometry and prepares it for the selected
Cleanroom native model pipeline. Minecraft and the host retain the world, atlas,
lighting, rebuild requests, native buffers and upload/draw order. Core mesh data
contains no Minecraft, loader or GL classes. This is a Java 26 API.

## Pure geometry and materials

`MeshVertex` combines a finite `Point3` with local U/V coordinates. Absolute local
position and UV components are bounded by 4096. World positions remain native
integer `BlockPos` values; they are not converted to large absolute float vertices.
The native renderer performs the block/section translation.
Geometry does not register collision boxes or enlarge native chunk/renderer culling
bounds; those remain consumer and host responsibilities.

`MeshQuad.of` copies exactly four vertices and admits a convex, consistently wound
planar quad. The first three vertices establish the outward normal; the fourth's
normalized plane residual must be at most `1e-10`. Degenerate, crossed, nonfinite
or numerically unresolved geometry rejects. Native preparation separately rejects
quads that collapse or reverse when their coordinates become floats.

`MeshQuad.cuboidFace` builds one outward face and can apply the caller-selected
DOWN V mirror around the supplied Z bounds. Its UVs are in block units and run as
the game's default face UVs do, read from outside the face: on the four sides V is
`1 - y`, and U is `x` on south (MAX_Z), `1 - x` on north (MIN_Z), `z` on west
(MIN_X) and `1 - z` on east (MAX_X); up (MAX_Y) has U `x` and V `z`. Down (MIN_Y)
has U `x` and V `z`, which the mirror turns into `z0 + z1 - z`: the game's
`1 - z` on a full block. `GameFaceUvTest` compares every face with the game's own
baked face on a full block and on partial boxes. Culling is empty by default: inset
geometry does not acquire neighboring-block occlusion merely because its normal
points in one direction. `of` accepts an explicit optional cull face, independent
of the geometric light face. `transformed(Affine3)` preserves UV ownership and
outward orientation through reflections, and clears cull policy so the consumer
can choose it for the transformed geometry.

`MeshMaterial` holds a bounded namespaced sprite identifier, ARGB color
(`0xAARRGGBB`), native tint index and diffuse-light flag. Tint `-1` means no tint
callback; other admitted indices delegate to native/consumer block-color policy.
Diffuse controls native face shading. It is neither an emissive flag nor an AO
replacement. UV coordinates map linearly through the borrowed atlas sprite;
out-of-unit values do not receive automatic wrapping or clipping.

`MeshDefinition` copies one through 16,384 quads and materials, checks every
material reference and preserves supplied order. Count checks precede allocation
and traversal. Bounded copying visits exactly the admitted count, rejects a
changed count and does not trust an arbitrary caller `toArray` allocation. The
caller keeps its lists stable during admission. The resulting descriptions are
immutable and safe for concurrent reads.

## Preparing one atlas generation

`MeshPlan.bake(definition, atlasIdentity, sprites, ownerThreadCheck)` runs on the
resource owner's admitted thread while that atlas is stable. The supplied sprite
map is consulted once per declared material. Sprite bounds and every interpolated
native UV must be finite; geometry must survive conversion to native floats.
The map and sprite callbacks must be stable, bounded, nonreentrant resource
lookups. They must not replace the atlas or mutate unrelated ownership during
preparation. No hard wall-time bound is promised for arbitrary foreign callbacks.

Preparation uses the shipped `UnpackedBakedQuad.Builder` and `LightUtil` packing,
then eagerly stores ordinary native `BakedQuad` instances. The temporary builder
does not escape. This avoids publishing its mutable lazy-packing state; it does
not establish a performance advantage over another layout. There is no custom
direct-packing optimization or shader dependency.

The input format is the exact qualified native ITEM format: positions, colors,
atlas UVs, normals and padding. The final world buffer uses BLOCK format, whose
last word is lightmap data rather than the input normal/padding word. Native
`BlockModelRenderer`/Forge light processing performs that conversion and owns AO,
lightmap and native tint acquisition. ARGB material values are not packed vertex
words: native RGBA bytes appear as ABGR when viewed as a little-endian integer.

A material with a light floor (O2, [the profile](acceptance/o2-light-floor.md)) is
the exception. Its quads are packed directly in the shipped BLOCK format, also 28
bytes a vertex, with the floor as their lightmap word. Forge's flat and smooth
lighters keep the larger of that word and the light they compute, per channel.
With Forge's light pipeline off, the plain renderer overwrites the word and keeps
the rest. These quads carry no normal: drawn as an item they are shaded without
one. Quads of materials without a floor are packed exactly as before.

The plan retains owned CPU model data and borrowed sprite references. It owns no
texture, VBO, framebuffer or native world. `packedVertexBytes()` reports exactly
the native vertex-array payload, excluding object/array headers, lists, format,
model and borrowed sprites. Counts bound the construction; total retained heap and
construction cost require the separate performance receipt.

`close()` logically retires the plan on its resource owner thread. It issues no GL
call and never closes a sprite. Repeated owner-thread close is harmless. A wrong
thread rejects before retirement. Previously borrowed models return no quads after
retirement; the host must still cancel stale native rebuilds before publication.
Retired plans and borrowed model references retain their CPU data until the host
drops those references. Retirement does not promise immediate heap reclamation.

## Static native model path

`borrowModel(currentAtlas)` returns the native `IBakedModel` only for the exact
captured atlas identity while the plan is live. The returned model's native quad
arrays and vertex format are borrowed read-only data even though those native
types expose mutable methods. Consumer code must not modify them.

This method has no world or rebuild-request context. The native model callback
does not acquire such context implicitly. The host publishes/selects the model,
retires old atlas generations and cancels the corresponding actual native tasks.
The R0 worker gate proves the selected native cancellation/publication route;
an atlas token alone does not prove that a particular rebuild was cancelled.

Consumer model registration and dispatch, SOLID/CUTOUT/TRANSLUCENT selection,
side visibility, item transforms, state-dependent appearance and painting/tint
policy stay outside the plan. Separate plans may serve separate layers. Dynamic
state, position and native color callbacks remain native instance inputs.

## Part catalogs and selecting models

`PartCatalog` (O3, [the profile](acceptance/o3-part-catalog.md)) bakes many
parts for one atlas generation with the plan's own quad baking. Each part is a
`MeshPart`: a description and the layer it draws in, a game layer or a declared
layer's key. Its quads are kept as immutable lists by layer and face. Floored and
unfloored quads may share a list. `model(property, selector, particle)` returns an
`IBakedModel` that reads the consumer's key from the extended state and asks the
consumer's pure `PartSelector` for a `PartSelection`. It returns the lists for
the layer the render interface makes current. A selection of several parts is
joined once and kept, up to 65,536 joins a model. Closing the catalog retires
every model over it: they answer empty lists. A reload bakes a new catalog and
closes the old one. Selection policy, the key and the carrier block stay with the
consumer.

## The plain writer

`PlainWriter.write(quads, transform, argb, packedLight, buffer)` (O4,
[the profile](acceptance/o4-plain-writer.md)) writes baked quads, such as
`PartCatalog.quads(part)` in the game's `ITEM` or `BLOCK` format, or any other
format whose position, first UV, colour, lightmap and normal it can read, into a
`GL_QUADS` buffer the host has begun: Forge's batched block-entity buffer, an item
buffer or a contribution's. Positions and normals go through the transform, and a
reflection keeps faces outward. The colour multiplies tinted quads' red, green and
blue, and their alpha is kept; the light is written as the
larger of it and a quad's floor; where the target has no normal, the game's face
shade is applied. It allocates nothing, makes no GL call, and leaves the buffer's
format, mode and translation as it found them.

## Plate projection

`PlateProjection.project(quads, side, thickness)` (O5,
[the profile](acceptance/o5-plate-projection.md)) fits a block's own baked quads to
a plate against the face `side` names, `thickness` deep, for facades. Depth is
clamped into the plate and 1/512 of the rest kept, so layers keep their order;
quads inside the block keep 1/256 off its edges, and walls take UVs from their
projected position and no tint. Every other word of every vertex is copied and the
source's format kept, so a result goes to the plain writer as it is, in `ITEM`,
`BLOCK` or any other format the writer reads. Which block, which side, gathering and caching stay with the consumer.

## Item camera transforms

`ItemTransforms` (O7, [the profile](acceptance/o7-item-transforms.md)) reads the
game's own item poses from its model files through a resource manager, parents
resolved as the game resolves them: `block` from `block/block`, `item` from
`item/generated`, `tool` from `item/handheld`, or any plain model file. OrthLib
reads the three at each model bake; `ItemTransforms.current()` answers that
snapshot and refuses before the first. The value is the game's
`ItemCameraTransforms`: a `PartCatalog` model takes it in a four-argument
`model`, and the game poses an item drawn from that model by it. `affine` gives
one view as the `Affine3` the game applies, left-hand mirror included, made once
per load, for writing a posed part through the plain writer after
`Affine3.translation(-0.5, -0.5, -0.5)`. An item the game's item-stack renderer
draws takes `BuiltInItemModel`, the game's built-in model with the particle
sprite the game's leaves out.

## Explicit host admission and direct emission

Where the host actually has a native request and world, `MeshCapture` records
three identity objects: request, world and atlas. It also receives an emission
thread check and a supplier of the current triple. Comparison uses object identity,
not `equals`. A null current triple represents a retired/unavailable world.
Failure precedence is world, atlas, then request; plan retirement is checked
separately. The callbacks must be pure, bounded and nonreentrant. Captures are
confined to the host's admitted emission thread. The current-state supplier uses
the owning system's synchronization/publication rules so a worker observes actual
cancellation and generation changes. Incarnation identity is not a global version
of ordinary same-world block edits.

`select(capture)` returns `MeshPlan.Selection.Ready(model)` or a typed rejection.
A consumer may obtain the actual context through a sufficient native hook, such
as an owner-controlled extended-state adapter. Merely inventing a matching token
does not qualify native request ownership. No library global thread-local or
automatic world/request discovery exists.

`emit(capture, renderer, view, state, position, buffer, smooth, checkSides, seed)`
uses that same prepared model and the shipped renderer. The host must already own
an active GL_QUADS/BLOCK buffer and retain exclusive access for the entire call.
The call does not begin, finish, reset, sort, upload or close it. The host admits
the concrete native `IBlockAccess`, block/tint callbacks and their read footprint.
A live view is not an immutable snapshot, and this API confers no loaded-only
world-read guarantee. Callbacks must not issue foreign/reentrant writes into the
borrowed buffer. The per-capture reentry guard does not create global buffer
ownership or detect use through an unrelated capture.

The result distinguishes:

- `Written(vertices)`: the native renderer completed and the captured identities
  and plan remained valid at the final check.
- `Rejected(reason)`: preflight failed before any sink or renderer access.
- `Invalidated(reason, vertices)`: identity/plan validity changed during native
  work. Earlier writes remain; the host must discard the affected preparation.

Native callback exceptions propagate. There is no rollback and no claim that
failed dispatch or a returned invalidation already cancelled the actual native
task. Thread checks precede admission-state changes, and guards unwind on normal,
rejected and exceptional exits. A host that needs native publication must perform
its own actual task cancellation/admission at that publication point.

## Evidence and remaining coverage

The R2 native profile covers a machine body/overlay and
an independent plate, actual worker/native model use, explicit capture rejection,
native lighting and borrowed-buffer/resource lifetime. The
exported consumer profile separately compiles the
public API from built artifacts. Compilation, standalone checks and installed
native qualification are distinct gates.

The earlier private dynamic BLOCK-packing prototype under `verification/mesh`
passed its numeric oracles and DIRECT calibration, but it is exploratory. The
production native model path does not use that kernel, and its layout cannot
select production internals. No full comparison of that unrelated hot loop is
scheduled. The [actual native-plan registration](../verification/mesh/native-plan-profile.json)
instead measures descriptor admission, material resolution, native construction,
retention and the native quad-consumer CPU boundary. The
measured R2 decision
retains shipped native construction. Direct ITEM packing is a faster private
construction-stage candidate with the same final retained graph and emission
path; no whole-plan or game speedup is claimed. Native sink/rebuild timings remain
separate from JMH CPU results.

The R3 coverage matrix retains the required pipe,
cover, facade, emissive, damage, transparent and item-context rows. A passing
machine body is not that complete coverage. Consumer migration, final CCL absence
and full-pack/human acceptance remain separate owner-project work.
