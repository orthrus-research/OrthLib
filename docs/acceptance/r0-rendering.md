# R0 native rendering acceptance profile

Registered before fixture implementation on 6 November 2026. This profile is
development-only; it does not introduce a production mesh API or qualify
Reloaded's migration. The exact target is `verification/platform.json`.

## Consumer and scope

The reference workflows are Reloaded's `MetaTileEntityRenderer.renderBlock`,
`MetaTileEntityRenderer.renderItem`, and `PipeRenderer.renderBlock` plus their
cover/damage/material paths. A fresh source/member inventory records the actual
consumer revision and uncommitted file hashes. Existing CCL names identify
behavior obligations, not APIs to reproduce. Reference code is inspected;
fixture implementation is independent and uses procedural/native assets.

The first fixture exercises the shipped block-model renderer on an explicit
instrumented `IBlockAccess`, a caller-owned borrowed `BufferBuilder`, a native
damage-overlay model, a transformed native item, and a translucent cover layer.
It runs in an isolated installed client at the main menu. The fixture's finite
block view is not a claim about chunk-rebuild worker safety or a live-world
snapshot. Those thread/capture requirements stay explicit in the seam report.

## Oracles and bounds

- The host begins/finalizes each buffer; native model emission adds complete
  vertices without closing/replacing the borrowed buffer or calling GL.
- Emit a fixed block face/model set with a finite synthetic view. Record each
  state/light/side-solid read and reject any read beyond the registered radius.
  Count emitted vertices and inspect finite positions/UVs, packed colors and
  lightmap values using the native BLOCK vertex format.
- Compare ordinary and translated emission: counts match and positions differ
  by the exact requested translation within `1e-6`; UV/color/light bytes remain
  unchanged. Native BLOCK format has no per-vertex normal attribute; normal
  coverage remains an explicit R2/R3 obligation. Negative world positions are included.
- Render block, transformed item, damage and translucent-cover fixtures into
  fixture-owned framebuffer(s). Each expected interior region must differ from
  the clear color. Translucent overlap must differ from both opaque inputs.
  Record framebuffer pixels and GL state, not screenshots alone.
- Host-owned framebuffer, matrices and explicit GL enable/binding state are
  restored on success/failure. The fixture deletes only its own framebuffer;
  native atlas/models/textures and the global tessellator are borrowed.
- The fixture emits at most 4,096 vertices per case, makes at most 4,096 view
  callbacks per case, and retains at most four 256x256 framebuffers/images.
  Expected ownership/loading violations have zero tolerance.
- No timing or allocation-speedup claim is made. R2 registers measured CPU
  workloads and budgets before choosing its internal representation.

## Required evidence

Pass requires Java 26 compilation/remapping, source-bound installed SRG launch,
all numeric/state checks and image captures, exact artifact/runtime identities,
successful process exit, and no unhandled runtime error. A screenshot alone is
insufficient. The consumer behavior inventory may retain unresolved rows; R0 is
not R3 coverage or final CCL removal. Every row states its disposition and proof
status. Reloaded owns signature migration and final absent-CCL acceptance.

Accepted on 2026-11-06 for this scope: installed `rendering-native-01` passed
37 checks, including the 19 rendering assertions, with source/artifact-bound
collector acceptance. Its evidence is retained under
`evidence/capabilities/qualification-20261106/native/rendering-native-01`.
The separate live-world `chunk-native-01` profile subsequently passed 26 checks;
[its review](../chunk-native-validation.md) closes the explicit live worker,
publication and retirement boundary. R2 implementation and R3 consumer coverage
remain separate work.
