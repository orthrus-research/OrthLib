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
DOWN V mirror around the supplied Z bounds. Culling is empty by default: inset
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

The [R2 native profile](acceptance/r2-native.md) covers a machine body/overlay and
an independent plate, actual worker/native model use, explicit capture rejection,
native lighting and borrowed-buffer/resource lifetime. The
[exported consumer profile](acceptance/r2-exported.md) separately compiles the
public API from built artifacts. Compilation, standalone checks and installed
native qualification are distinct gates.

The earlier private dynamic BLOCK-packing prototype under `verification/mesh`
passed its numeric oracles and DIRECT calibration, but it is exploratory. The
production native model path does not use that kernel, and its layout cannot
select production internals. No full comparison of that unrelated hot loop is
scheduled. The [actual native-plan registration](../verification/mesh/native-plan-profile.json)
instead measures descriptor admission, material resolution, native construction,
retention and the native quad-consumer CPU boundary. The
[measured R2 decision](acceptance/r2-mesh.md#qualified-native-plan-and-implementation-choice)
retains shipped native construction. Direct ITEM packing is a faster private
construction-stage candidate with the same final retained graph and emission
path; no whole-plan or game speedup is claimed. Native sink/rebuild timings remain
separate from JMH CPU results.

The [R3 coverage matrix](acceptance/r3-coverage.md) retains the required pipe,
cover, facade, emissive, damage, transparent and item-context rows. A passing
machine body is not that complete coverage. Consumer migration, final CCL absence
and full-pack/human acceptance remain separate owner-project work.
