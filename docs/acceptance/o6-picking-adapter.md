# O6: picking on the game's types (piece N6)

Registered on 2026-12-13, before the code. OrthLib step O6 builds piece N6 of
the CodeChickenLib (CCL) move: picking on the game's types, on both sides. This
means collision boxes, a ray trace that returns the game's `RayTraceResult` with
the typed hit, and the player's reach (GTCEuR Handbook at tag
`edition-2026-12-22`, Chapter 33, "What OrthLib has, what the game has, and what
is new" and "The steps"; rulings R-205, R-208 and R-209). GTCEuR step G3 waits
for it.

O6 is taken ahead of O2 to O5 on the owners' decision. It depends on none of
them. It uses only the picking already in OrthLib 0.5.0 (`ShapeSet.pick`,
`ShapeHit`, `Bounds3`, `Segment3`) and O1's `Facings` and `Orientation`. Light
floors (N2), the catalog of prepared parts (N3), the plain writer (N4) and quad
clipping (N5) play no part in it.

## Decisions

The Handbook left two choices open. The owners chose these on 2026-12-13:

1. **Two reaches, named apart; the caller chooses.** The game has two values.
   The client's `PlayerControllerMP.getBlockReachDistance` is client-only. It
   takes the `REACH_DISTANCE` attribute and subtracts 0.5 outside creative. The
   server's `PlayerInteractionManager.getBlockReachDistance` returns the raw
   attribute (both **Read** in the pinned Cleanroom jar's bytecode).
   `crosshairReach(player)` computes the client's rule from data both sides hold
   (the attribute and `capabilities.isCreativeMode`). It is the one that gives
   client and server the same hit. `serverReach(player)` is the raw attribute.
   Outside creative it is 0.5 longer, so it does not give the same hit. The
   functions that trace a reach segment take the reach as an argument.
2. **Collision boxes come from the same `ShapeSet`.** GTCEuR step G2 keeps a
   collision list beside the click list, box for box. N6 lets one `ShapeSet` per
   look give both. A shape whose `Affine3` does not keep the axes (anything but
   axis permutations, signs, scales and translations) is refused for collision
   rather than boxed loosely.

The owners also accepted these smaller choices, which are OrthLib's own:

- The trace works in block-local coordinates. It subtracts the block position
  from the segment, picks, and adds the position back to the hit, as the game's
  `Block.rayTrace` does.
- The adapter does not throw into the game. A zero-length segment, or a pick the
  geometry refuses on numeric grounds, is a miss (`null`, as
  `Block.collisionRayTrace` answers a miss).
- `sideHit` is the facing of the hit's outward normal: exact for orientations,
  the nearest facing for a general affine map, with ties in `BoxFace` order.
- `hitInfo` is the `ShapeHit` and `subHit` is its shape index (R-208). The
  `ShapeHit`'s position is in block-local coordinates, while `hitVec` is in world
  coordinates.
- No type or method mirrors CCL (R-205). Its names are not reused.

## API

In the root module, common side, package `dev.orthlib.minecraft.geometry`:

| Type | Members |
| --- | --- |
| `GameBoxes` | `box(Bounds3)`, `bounds(AxisAlignedBB)`, `collisionBoxes(ShapeSet)`, `addCollisionBoxes(ShapeSet, BlockPos, AxisAlignedBB, List)` |
| `GamePicking` | `trace(ShapeSet, BlockPos, Vec3d, Vec3d)`, `shapeHit(RayTraceResult)`, `shapeHit(RayTraceResult, Class)`, `crosshairReach(EntityPlayer)`, `serverReach(EntityPlayer)`, `eyes(EntityPlayer)`, `reachEnd(EntityPlayer, double)`, `traceBlock(World, EntityPlayer, BlockPos, double)`, `traceView(EntityPlayer, double)` |

## Tests

| Claim | Oracle |
| --- | --- |
| One box: hit or miss, point and side agree with the game | `AxisAlignedBB.calculateIntercept` over random boxes and segments that start anywhere, inside or outside, at ordinary and large block positions |
| Many boxes: the nearest box wins, with its index in `subHit` | The game's intercept of every box, nearest by squared distance |
| A full block agrees with the game's block trace | `Block.collisionRayTrace` of a plain block |
| The 64 pipe connection masks | Centre plus arms built from the mask; a segment towards each face and each arm; the game's intercepts of the same boxes; collision boxes equal the list |
| Ties keep the given order (R-209) | Two equal boxes: index 0; the game's own strict comparison agrees |
| Zero-length arms are left out (R-209) | A degenerate `AxisAlignedBB` is refused by `bounds` |
| Boundary and inside starts | A start on a box face hits at that point, inward or outward, and the game agrees. A start inside reports the exit, and the game's intercept agrees. A start sliding along a face differs and is pinned: OrthLib hits at once on that face (a boundary start is a hit), while the game skips the parallel plane and reports the far face |
| No throw into the game | Zero-length segment and refused numeric input give `null` |
| Collision boxes | Offset and filtered as `addCollisionBoxToList` does; an axis-breaking map is refused |
| Reach rules | `crosshairReach`: the attribute, less 0.5 outside creative, pinned against the client's `getBlockReachDistance` bytecode. `serverReach`: the raw attribute, pinned against the server's |
| No client class or member | Each game reference in the N6 classes is resolved against the pinned game jar. None may be owned by `net/minecraft/client` or carry `@SideOnly(CLIENT)`, on the member or its class. Then the classes run under a class loader that refuses `net.minecraft.client` |
| Client and server agree | The same shapes and segment give the same hit on repeated, independent runs. The real two-sided run is GTCEuR step G3 and CCL measurement 6 |

## Not covered

- An installed dedicated-server launch. It needs the person's EULA consent, and
  the installed harness's cache route is Windows-only today.
- The order of GTCEuR's hit shapes, which is written with step G3 (R-209).
- The functions that take an `EntityPlayer` (`crosshairReach`, `serverReach`,
  `eyes`, `reachEnd`, `traceBlock`, `traceView`) are not run: a player needs a
  world. Their game references pass the common-side scan, and both reach rules
  are pinned against the game's bytecode.
- What a trace or a collision call allocates. It is not measured; CCL
  measurement 5 measures picking.

## Provenance

Written from the game's behaviour and OrthLib's own picking. CCL's sources and
decompiled bodies were not opened. Expected values in the tests come from the
game's own methods, not from the code under test.
