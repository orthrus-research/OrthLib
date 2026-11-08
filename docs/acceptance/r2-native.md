# R2 native mesh acceptance registration

Registered on 2026-11-06 before implementation of the native fixture. This profile
uses the exact platform lock and the accepted R0 live chunk seam. Acceptance
requires the exported contract, source-bound aggregate build, exported usage
checks, installed native receipt and evidence review to pass. Private CPU
benchmark results and their selection decision are recorded separately by R2.

Closeout note, 7 November 2026: the registered R2 gates passed in the subsequent
[mesh qualification](../mesh-validation.md). The requirements below are retained
unchanged; that report identifies the accepted artifacts and execution scope.

The first scene contains a six-face machine body with a distinct overlay and a
separately constructed thin plate. The fixture owns both block/item registry IDs,
their model adapters and their caller policy. OrthLib owns the exported geometry,
preparation and execution contracts under review. No donor implementation is
copied, and no consumer repository or existing installation is modified.

The static native model path must actually be invoked by `RenderChunk` worker
emission in a fresh real world. The fixture replaces only its own model entries
through shipped registration/model-bake hooks after atlas stitching. Prepared
model input uses the correct baked-quad attributes and face normals. Native
`BlockModelRenderer` supplies final AO and packed light in the native BLOCK output
format; the fixture must not interpret baked normals as output lightmap words.
Vanilla atlas sprites are borrowed and plans are rebuilt for each actual bake.

`IBakedModel.getQuads` alone has no native request/world parameters. A static model
therefore does not claim automatic request admission. Native host cancellation
and observed publication remain separate obligations. If a fixture-owned block
uses `getExtendedState(state, view, position)` to convey a captured request from
the actual native cache, that consumer adapter and its exact origin must be
recorded. An unrelated token or ambient global/thread-local value is insufficient
proof of native request identity.

A direct-emission API, if included in the agreed slice, receives explicit capture
and current-admission identities. Its buffer tests must state whether the buffer
is the native chunk sink or a separate fixture-owned host buffer. The host begins,
finalizes and recycles its buffer. The library must not finalize, replace or close
the borrowed buffer, touch worker GL state, or write on rejected admission.
Exception paths must retain the caller's ability to release its own staging and
finish/reset its own buffer. Temporary storage bounds and cleanup ownership must
be observable rather than inferred from a passing image.

Required outputs include real machine body/overlay and independent plate geometry,
native lit/AO output in an asymmetric neighborhood, finite positions and UVs,
valid winding/face/normal semantics, and bounds/counts tied to the exported input.
Native worker callbacks, upload and publication are observed on their actual
threads. A world frame supplements numeric VBO or framebuffer checks and is
identified as a draw by Minecraft's normal renderer where applicable.

Lifecycle cases include native supersession, actual atlas reload and real world
retirement after capture/preparation. Old work must not write into a newer borrowed
buffer or publish into a replacement request. Fresh replacements must succeed.
Cancellation is explicit host work; the observer must delegate native publication
unconditionally and fail if a stale callback occurs. Every owned native buffer,
worker and temporary image must retire on its permitted thread. Empty-layer
completion is outside the nonempty upload proof unless separately exercised.

The installed launcher will use the standalone `orthlib_mesh_probe` mod, exact
`mesh-probe` artifact, `run/mesh-native/<id>` isolation, a fresh
`saves/orthlib-mesh-<id>` world and the existing platform identity envelope. The
source set needs root main output and its native compile classpath only; no
platform/chunk probe mod, MUI, Cubature or consumer artifact is required.
The agreed exported seam is `MeshPlan.bake` / `borrowModel` / `select` / `emit`,
with explicit `MeshCapture.Identity(request, world, atlas)` and typed
`MeshEmission` results. Geometry uses exported `MeshDefinition`, `MeshQuad`,
`MeshVertex` and `MeshMaterial`. Separate body/overlay/plate plans keep render
layer policy in the consumer. The exact 46-check/capture protocol is recorded in
`verification/mesh_native/profile.json`; its collector also validates every
detailed attempt and reconciles numerical summaries.

The seven actual native requests are baseline, superseded, replacement,
reload-stale, reload-current, callback-invalidated and world-retired. Requests
1/3/5 must publish; held requests 2/4/7 must reject subsequent direct emission and
never publish. Request 6 finishes native CPU rebuild, then its direct lighting
callback calls the actual native task's `finish()` before returning to the
native worker's upload-scheduling phase. Direct emission must return
`Invalidated(REQUEST_CHANGED, 24)` and the host discards that buffer; native task
cancellation must independently prevent publication.

Every direct call uses a separate caller buffer with four sentinel vertices.
Ordinary calls append 24 vertices; preflight rejections preserve all 112 original
bytes. Successful finalization/reset remains host-owned. The injected lighting
exception is followed by a successful call using the same capture, proving its
emission guard is released. A smooth/flat color comparison uses the real native
cache and asymmetric occlusion neighborhood. The main world frame shows the
normal native renderer, while VBO readback and model callback counts establish
the separately owned chunk's integration. Complete uploaded solid quads within
the machine and thin-plate bounds must each account for 24 vertices. The separate
CUTOUT VBO must contain exactly the overlay's four vertices (112 bytes), with
finite positions/UVs and valid packed lighting. Callback counts alone are not
accepted as proof of uploaded mesh output.

Each model binds its prepared generation once. Old CPU plans are retained through
reload and retired only after actual native world/worker shutdown; model bake
alone is not treated as proof that all native readers have stopped. Closed plans
remain bounded diagnostic objects until fixture exit. Buffer reset/plan close
are logical lifetime evidence, not claims of immediate garbage collection or
native-memory reclamation.

This slice does not accept the full R3 machine/pipe/cover/material/transform/item
matrix, physical input, consumer integration, a full pack or human visual review.
Native execution is not a rendering-speed or allocation-improvement measurement.
This scene uses general quads rather than face buckets, so neighbor face culling
is outside its coverage. Its inventory fallback shows the body; item overlay and
other item-context behavior remain separate R3 cases.
