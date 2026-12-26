# CodeChickenLib replacement

Decided 2026-12-11 and 2026-12-12. The project owners directed that whatever our
mods use CodeChickenLib (CCL) for is handled by OrthLib, with no mixin into CCL.
The design is chapter 9.5 of the GTCEuR Handbook (GTCEuR-Handbook,
`handbook/part-9-software/905-rendering.md`). The Handbook's `records/decisions.csv`
gives the section of that chapter for each of the decisions R-205 and R-207 to
R-213, and marks R-206 and R-214 to R-216 as steps of the conversion, which are not
part of the design. The decisions as first recorded, and the conversion steps, are
in the Handbook at tag `edition-2026-12-22`: `handbook/00-front/rulings.md` and
Chapter 33 (`handbook/part-6-redesign/33-content-system-design.md`), each in its
section "CodeChickenLib into OrthLib, decided on 2026-12-11 and 2026-12-12". This
file records the points that bind OrthLib. GTCEu: Reloaded (GTCEuR) still owns its
signature migration and the final CCL removal (master plan 2).

## What OrthLib does

OrthLib handles each job through its own contracts, plus thin adapters where the
game already does the job. It builds no CCL-shaped API: no type or method mirrors
CCL, which also keeps OrthLib's Apache-2.0 code clear of CCL's LGPL-2.1 code.
OrthLib adds no mixin into CCL (R-205).

Mechanism moves into OrthLib; policy stays in GTCEuR. Which block glows, which
cover wins a hit and what a machine looks like remain GTCEuR's. These pieces
change from consumer work to library work (R-205):

| Piece | What |
| --- | --- |
| N3 | A catalog of prepared quad lists and a model that selects them through a part selector, by a key in the extended state |
| N4 | A plain writer: a prepared part into a borrowed buffer with a transform, a colour and a packed light, allocating nothing |
| N5 | Fitting native baked quads to a facade plate, keeping every vertex attribute: a projection, which the Handbook calls clipping (O5) |
| N6 | Picking on the game's types, on both sides: collision boxes, a ray trace that returns the game's `RayTraceResult` with the typed hit, and the player's reach |
| N7 | Standard item camera transforms, read from the game's own models |

## Hits

Tool clicks in GTCEuR take a hit value GTCEuR owns, built from OrthLib's typed
`ShapeHit`. OrthLib's picking adapter (N6) hands the game a `RayTraceResult` with
the `ShapeHit` in `hitInfo` and the shape's index in `subHit`; GTCEuR converts it
there. The game's `RayTraceResult` stays at the game's boundary, and GTCEuR's API
exposes no generic type of a library (R-208).

Pipe arms of zero length are left out of hit shapes. `Bounds3` keeps refusing
degenerate boxes, so OrthLib boxes stay non-empty. `ShapeSet.pick` breaks ties by
the order it is given; GTCEuR writes that order down (R-209). See
[local picking](local-picking.md).

## The model and Cubature

OrthLib's model reads no block word and takes any extended state. GTCEuR reads the
word in its block's `getExtendedState`. OrthLib keeps its optional
[Cubature adapter](cubature-integration.md) (R-213).

## Order of work

OrthLib step O0 comes before any other OrthLib step. It re-keys OrthLib's
member ledger of GTCEuR's uses to GTCEuR's
redesign line, keeping its reviewed entries and dispositions and marking members
the redesign removes. A new list is not started. As the dispositions are carried
over, the members that N3 to N7 serve change from consumer to library work
(R-216).

O0 is done (O0). The ledger is re-keyed to
GTCEuR's redesign line at `31428c135`, in
`o0-dispositions.json`. The R3
ledger stays frozen as the record of `e966fcc`.

Before O2 the ledger was re-keyed again, to `b92829e02`, after GTCEuR steps G0 to
G2. The same pass corrected the R-205 pieces of eight members that the rule had
put on N6 although their work is drawing (R-210, R-343). See
the re-key to `b92829e02`.

O1 is done ([O1](acceptance/o1-orientations.md)). Piece N1 adds composition and
inverse to `Affine3`, the 24 orientations (`Orientation`), UV turns (`UvTurn`) and
two quad operations (`MeshQuad.oriented`, `MeshQuad.turnedUvs`), with a common-side
adapter to the game's facings (`Facings`). O2 (piece N2, [O2](acceptance/o2-light-floor.md))
and O6 (piece N6, [O6](acceptance/o6-picking-adapter.md)) followed. Each piece has a
[provenance note](provenance/codechickenlib-replacement.md).

O3 builds piece N3 ([O3](acceptance/o3-part-catalog.md)). Core gains the part
description (`MeshPart`, `PartLayer`), the selection (`PartSelection`) and the
pure selector (`PartSelector`). The client's `PartCatalog` bakes parts for one
atlas generation, and its models select them by the consumer's key in the
extended state. Once warm, they answer requests with no world read and no
allocation. They answer through the current layer, and stop drawing when the
catalog retires. The six ledger members that carry N3 keep their dispositions.
`IMiner.PIPE_CUBOID` goes to N4, the plain writer.

O4 builds piece N4 ([O4](acceptance/o4-plain-writer.md)). `PlainWriter.write`
writes the game's baked quads, such as a catalog part's (`PartCatalog.quads`), into
a buffer the host has begun, with an `Affine3`, a colour for tinted quads and a
packed light, allocating nothing and making no GL call. It closes O3's open edge
with render interface 1.1's `isMeshing()`. The ledger gives N4 to the per-frame
drawing hook, the miner's pipe and its box. An amendment before O7 lets it read
quads in any format whose elements it can read, so N5's projections of other
formats write too, and keeps a tinted quad's alpha
([the amendment](acceptance/o4-plain-writer.md#amendment-any-readable-format-and-tinted-alpha)).

O5 builds piece N5 ([O5](acceptance/o5-plate-projection.md)). The facade oracles the
Handbook names pin a projection, not a cut: `PlateProjection.project` fits a block's
own baked quads to a plate against one face, keeping every other vertex word and the
source's format. The ledger gives N5 to the facade members that fit a represented
block's quads to the plate.

O7 builds piece N7 ([O7](acceptance/o7-item-transforms.md)). `ItemTransforms.read`
reads the game's own item camera transforms from its model files through the
resource manager, parents resolved as the game resolves them: `block` from
`block/block`, `item` from `item/generated` and `tool` from `item/handheld`, or any
plain model file. A `PartCatalog` model can carry them, and the game poses an item
drawn from it by them. `ItemTransforms.current()` is the snapshot OrthLib reads at
each model bake, and `affine` gives a view as the `Affine3` the game applies. Dynamic
items take `BuiltInItemModel`, the game's built-in model with the particle sprite the
game's leaves out. The eight
ledger members that carry N7 keep their dispositions.
