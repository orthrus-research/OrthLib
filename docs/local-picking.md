# Local indexed-shape picking

`dev.orthlib.api.geometry` supplies pure surface picking over a complete ordered
set of boxes. It is independent of Minecraft, Cleanroom, graphics and consumer
policy. `ShapeSet<T>` copies admitted geometry; hits retain a typed consumer value
and its stable input-list index. The value remains consumer-owned and is never
called, copied or mutated by the picker.

```java
enum Meaning { COVER, BODY }

var cover = new IndexedShape<>(Meaning.COVER,
    Bounds3.of(0, 0, 0, 1, 0.125, 1));
var body = new IndexedShape<>(Meaning.BODY,
    Bounds3.of(0, 0, 0, 1, 1, 1));
var geometry = ShapeSet.of(List.of(cover, body), 32);
var segment = Segment3.ray(new Point3(0.5, -2, 0.5), new Point3(0, 1, 0), 5);

switch (geometry.pick(segment)) {
    case PickResult.Hit<Meaning>(var hit) -> {
        Meaning meaning = hit.value();
        BoxFace localFace = hit.localFace();
        Point3 outwardNormal = hit.normal();
        // Consumer decides the interaction from meaning, face and hit position.
    }
    case PickResult.Miss<Meaning> ignored -> { }
}
```

The `maximumShapes` admission budget must be between zero and 65,536; the source
list must stay stable while it is copied. Over-budget input is rejected before
traversal or copying. Empty geometry is valid and always misses. Geometry can be
shared between read-only queries; that statement does not make mutable payloads
thread-safe. Queries call no consumer code, keep no caches and acquire no resources;
`shapes()` makes its immutable list once, on first request.

## Surface and ordering contract

Both segment endpoints are included. A zero-length segment rejects. A strictly
inside origin selects the first exiting surface within the segment; a segment
wholly inside the box misses because it crosses no surface. Starting on a box
boundary hits at parameter zero, even when moving outward or tangent to it.
Parallel axes, including signed zero, use closed slab membership.

The smallest segment fraction wins. Exact equal fractions retain supplied shape
order; there is no distance epsilon or hidden cover preference. At an edge or
corner, all incident faces use X before Y before Z, then minimum before maximum.
This includes a parallel face that the segment lies on. A geometric face is not
necessarily the cover side or interaction selected by the consumer.

`PickResult.Miss` is definitive only for the supplied complete geometry. No native
block trace, world availability, chunk loading, collision callback or snapshot
consistency is implied. The caller supplies the finite reach and geometry. Client
and server parity requires identical admitted geometry and segment; a held-item
policy may intentionally select different geometry in the consumer.

## Affine boxes and numeric admission

Each indexed box may have an `Affine3` local-to-query map. The twelve coefficients
are row-major, with translation in the fourth column. Arrays are defensively
copied. `identity`, `translation` and `scale` are convenience constructors; the
type does not replace a native/general-purpose math library.

Picking maps endpoints into box space without normalizing the resulting segment,
so its original fraction remains comparable across differently scaled shapes.
Translation is subtracted before inverse multiplication, preserving small local
differences at ordinary large world coordinates. Hits report their position on
the original query segment. The local face is retained; the outward query-space
normal is transformed by inverse transpose and normalized, including shear,
nonuniform scale and reflection.

Coordinates, endpoints and coefficients must be finite; boxes must have positive
extent. Segment endpoint differences must be representable. Inverse admission
requires nonzero pivots, a finite inverse, and an absolute identity residual no
greater than 1e-10. This is a declared floating-point admission check, not proof
that every admitted matrix is well-conditioned. Overflowing conversions,
represented-segment collapse and nonzero slab fractions that underflow to zero
raise `IllegalArgumentException`, including after an earlier shape appeared to
hit. They never turn incomplete numeric work into a successful nearest result.
Floating-point conversion cannot recover precision already lost by the caller.

`Segment3.ray` also rejects a nonzero direction component that becomes zero when
divided by the largest direction magnitude. A later large reach can make that
component's displacement representable again, so silently dropping it could turn
a real box crossing into a miss. Such a ray throws `IllegalArgumentException`;
ordinary zero and signed-zero components remain valid. A nonzero subnormal
component that survives this scaling is still admitted. Direct finite segments
retain their existing crossing rules.

The algorithm is a bounded linear slab scan suited to the initial consumer's
small ordered box lists. It claims no benchmarked speedup. Acceleration structures
and vectorized kernels require their own registered comparison before adoption.
Because a consumer may build a set for each trace, a trace is kept cheap when its
code is cold: a pick allocates nothing per shape with the identity map, finds the
face once for the nearest shape, and gives the normal of a map that keeps the axes
without a square root.
A hit's point and face read each coordinate directly, never through a switch
by axis. A set of one shape with the identity map keeps that shape's box
coordinates itself and picks it without the loop, inside `pick`, so that the
code is shared with every other pick and compiled with it.
`PickingEquivalenceTest` holds the picking to its results from before that work,
bit for bit.

## On the game's types

`dev.orthlib.minecraft.geometry` adapts this picking to the game, on both sides,
with no client class or member ([O6](acceptance/o6-picking-adapter.md)).
A block gives one `ShapeSet` in its own coordinates and uses it for both jobs:

```java
@Override
public RayTraceResult collisionRayTrace(IBlockState state, World world, BlockPos pos, Vec3d start, Vec3d end) {
    return GamePicking.trace(shapesAt(world, pos), pos, start, end);
}

@Override
public void addCollisionBoxToList(IBlockState state, World world, BlockPos pos, AxisAlignedBB entityBox,
        List<AxisAlignedBB> boxes, @Nullable Entity entity, boolean actualState) {
    GameBoxes.addCollisionBoxes(shapesAt(world, pos), pos, entityBox, boxes);
}
```

The result carries the `ShapeHit` in `hitInfo` and its shape index in `subHit`;
`GamePicking.shapeHit(result, Part.class)` reads it back typed. A miss, a segment
of no length and a pick refused on numeric grounds are all `null`, as the game
answers a miss. `sideHit` is the facing of the hit's outward normal.
`GamePicking` offers two reaches, named apart. `crosshairReach` is the client
crosshair's rule (the reach attribute, less 0.5 outside creative), computed from
data both sides hold: it gives client and server the same hit. `serverReach` is
the raw attribute that the server's own `PlayerInteractionManager` uses. Outside
creative it is 0.5 longer, so it does not give the same hit. `reachEnd`,
`traceBlock` and `traceView` take the reach the caller chose and trace from the
player's eyes: `traceBlock` through one block's own trace, `traceView` through
the world. Both find the eyes once, for the start and for the end, which is
`reachEnd`'s to the bit. Collision boxes need shape
maps that keep the axes; any other map is refused for collision.

## Evidence and provenance

The [acceptance profile](acceptance/g1-picking.md) was registered before code.
`PickingTest` supplies deterministic, randomized independent-face, rejection and
concurrency oracles. `verification/GeometryConsumerProbe.java` uses only the
exported core API and supplies eight checks; it must be compiled against the
built core artifact with `--release 26` and executed on the pinned JDK.
The separate `verification/RayAdmissionProbe.java` checks the normalization
admission repair through exported APIs across axis and sign permutations,
including direct-segment crossings and admitted subnormal controls. It does not
change the historical eight-check consumer or its frozen experiment inputs.

This implementation was independently authored from the mathematical surface
contract and inspected consumer requirements. No CCL algorithm source was copied.
The reference `CoverRayTracer` workflow retains typed cover/connection/body
meaning, while `BlockPipe` supplies geometry according to its own interaction
policy. Their migration remains in Reloaded. No native adapter or installed
side-parity claim follows from these pure contracts; qualification results belong
to the parent implementation checkpoint's exact source/artifact receipts.
