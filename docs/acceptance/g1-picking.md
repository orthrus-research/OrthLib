# G1 local picking acceptance profile

Registered before implementation on 6 November 2026. Target: the exact Java 26
platform in `verification/platform.json`; ordinary classfile 70.0, no preview.

## Consumer and scope

Reference checkout: `<gtceur>`, observed HEAD
`e966fcccd423444fb38dd90a61b142eb9f448f6c`. The working-tree source is authoritative.
`src/main/java/gregtech/api/cover/CoverRayTracer.java` SHA-256:
`cfe1bb66a948aa968baf53069e6f3a43b183ff3cad0a39241238dc7e3dd90618`.
Its `traceCoverSide` consumes both shape payload and geometric side. `CoverHolder`
emits positive-thickness cover boxes; `BlockPipe.getCollisionBox` orders optional
tool/grid bounds, body, connections, covers and specialized geometry. The library
does not own those choices, held-item policy or cover priority. No donor algorithm
is copied and no consumer source is modified.

G1 supplies finite bounded **surface** picking over a complete, immutable ordered
set of positive-volume boxes. Boxes may have an invertible affine map into query
space. Core has no Minecraft, loader, GL or JOML dependency. Native vectors/AABBs
are sufficient for native ownership but cannot enter this pure exported API;
the small double-valued point/map types exist only for this operation.

## Frozen semantics

- All coordinates and transform coefficients are finite. Box minima must be
  strictly below maxima on every axis. Degenerate boxes are rejected.
- A segment includes both endpoints and has parameter `t` in `[0,1]`. Zero-length
  segments and nonfinite endpoint differences are rejected. No implicit reach or
  unbounded ray exists. A ray factory requires a finite positive reach.
- The operation reports the first boundary crossing. A strictly inside origin
  selects the first exit in the segment; a wholly contained segment misses.
  An origin already on the closed boundary hits at `t=0`, including outward and
  tangent motion. This is explicit surface semantics, not volume overlap.
- Exact equal-distance shape ties retain supplied list order. Exact face/edge/
  corner ties use X before Y before Z and lower before upper face. No epsilon may
  let a farther shape win. Consumers reorder geometry for their own priorities.
- Parallel axes, including either signed zero, reject only when the origin is
  outside that closed slab. Division uses the actual direction, not a reciprocal
  that may overflow for tiny nonzero directions.
- Affine maps preserve the original segment parameter; the local ray is never
  normalized. Singular/nonfinite inverses and inverses whose computed identity
  residual exceeds 1e-10 reject before picking. This residual rule is not a
  general condition-number guarantee. A map that collapses a represented nonzero
  query segment, overflows conversion, or requires a nonzero intersection fraction
  that underflows to zero rejects instead of claiming a miss or a zero-distance hit.
- Hit normals are outward, unit-length query-space vectors from inverse-transpose
  transformation. The local box face is retained separately from the normal and
  opaque typed consumer payload. Payload lifetime/mutability stays consumer-owned.
- Results are definitive only for the complete supplied geometry. This API makes
  no world availability, residency, loading, snapshot or callback guarantee.

## Bounds and oracles

Admission accepts an explicit maximum shape count, at most 65,536. Count rejection
precedes copying/traversal; copying visits exactly that admitted count and rejects
a changed reported size. The caller keeps the source list stable during admission.
A query visits at most the admitted shape count, uses
constant scalar intersection scratch and calls no consumer callback. No cache,
executor or thread-local retention is introduced. Geometry is safe for concurrent
read-only queries; mutable payloads are outside that guarantee.

Deterministic fixtures cover six faces, endpoint inclusion, signed zero,
parallel miss, tangent contacts, interior exit/contained miss, exact shape and
face ties, all six reflection/orientation directions, shear/nonuniform scale,
singular/unstable transforms, tiny nonzero directions, negative coordinates,
translations at plus/minus 30 million and 2^40, overflowing differences, caller
list mutation, shape-budget rejection and shared read-only use. Numeric fixtures
use exact comparisons where representable; transformed positions/normals use
absolute error <= 1e-12 in local-scale examples. An independent enumerated-face
oracle checks randomized ordinary boxes/segments; parity failures block acceptance.

The exported consumer compiles against the built core JAR and repeats typed
payload, inside, tie, large-translation and rejection workflows. JVM tests and
that executable consumer are required for the pure claim. Native adapter/side
parity is **incomplete** until an installed fixture uses identical supplied
geometry on both sides; this contribution does not add a native adapter.

This first implementation makes no speedup claim. Algorithm choice is a linear
slab scan for the consumer's small ordered box lists. Any acceleration structure,
vectorization or packed retention needs a separate registered comparison across
tiny and large sets, cold/warm use and construction cost before replacement.
