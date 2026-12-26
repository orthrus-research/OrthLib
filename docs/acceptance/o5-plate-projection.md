# O5: plate projection (piece N5)

Registered on 2026-12-13, before the projection's code. OrthLib step O5 builds
piece N5 of the CodeChickenLib (CCL) move: fitting a block's native baked quads
to a facade plate, keeping every vertex attribute (GTCEuR Handbook at tag
`edition-2026-12-22`, Chapter 33, "What OrthLib has, what the game has, and what
is new" and "The steps"; rulings R-205 and R-216). The Handbook's tests are the
existing facade oracles: six plate faces, partial and sloped models, tint, and
attributes kept. GTCEuR step G8, facades through N5, waits for O5.

## What the oracles pin

The Handbook calls N5 clipping. The existing facade oracles, OrthLib's R3
fixture (`FacadeChecks` in the coverage probe, R3-10 and C11), pin a plate
projection instead, and the ledger's R3 review says the same: facade compression
is a concrete geometry rule, not interchangeable generic clipping. A cut by the
plate box would make new vertices, three to eight of them per quad, and would
not draw what a facade draws today. N5 is the projection the oracles pin.

The input is a represented block's own model quads, usually in the game's `ITEM`
format. Catalog parts (`PartCatalog.quads`) are lists of the same type and
project the same way.

## Decisions

The Handbook leaves N5's API open. The owner chose these on 2026-12-13, each as
proposed.

1. **The operation is the oracles' projection, with its constants fixed in
   OrthLib.** Along the plate's axis, each vertex's depth is clamped into the
   plate's depth span, and 1/512 of the remainder is kept, so stacked layers
   keep their order. A quad that lies neither wholly on the block face the plate
   covers nor wholly on the opposite face is *inside*. An inside quad that is not
   flat in depth has its other two coordinates held 1/256 inside the block's
   edges, except at vertices on the covered face. An inside quad with a constant
   coordinate other than depth is a *wall*: its UVs are made again from its
   projected position, through its own sprite, and its tint index becomes -1.
   Every other word of every vertex is copied. Rejected: a geometric cut with
   interpolated attributes, and constants supplied by the caller. GTCEuR keeps
   which block, which side, the thickness, the layer and the caching.
2. **The plate is a side and a thickness.** `EnumFacing side` names the block
   face the plate lies against, and `thickness`, in (0, 1], its depth from that
   face. The projection reads only the depth span, so a box with an in-plane
   extent would carry numbers it ignores. Rejected: a `Bounds3` plate, as the
   fixture takes it, and OrthLib's `BoxFace` (client code takes the game's types,
   and `Facings` converts).
3. **Any format with float positions and a float first UV.** The position must
   be three floats and the first UV two floats, each on a word boundary, and the
   quad exactly four vertices. Every other word is copied exactly and the result
   keeps the source's format, so a `BLOCK` quad's lightmap word and an `ITEM`
   quad's normal bytes are what `PlainWriter` reads afterwards. A result in
   another format is a valid quad, which the writer reads too when it can read
   that format (since [O4's amendment](o4-plain-writer.md#amendment-any-readable-format-and-tinted-alpha)
   of 2026-12-13; before it, the writer refused it). Rejected: `ITEM` and
   `BLOCK` only.
4. **Tint stays a tint index.** N5 keeps the colour bytes and the tint index (but
   a wall's, which becomes -1). The game's block or item colour applies the tint,
   or the writer's multiplier does. The writer's arithmetic,
   `(int) (c * (m / 255f))`, equals the fixture's integer `c * m / 255` for all
   65,536 byte pairs. The writer keeps the source alpha of a tinted quad, as
   the fixture does, whatever the multiplier's alpha byte (since
   [O4's amendment](o4-plain-writer.md#amendment-any-readable-format-and-tinted-alpha)
   of 2026-12-13; before it, the writer multiplied alpha too, and a caller had
   to pass alpha `0xFF`). Rejected: baking an item tint into the colour bytes, as the
   fixture's `resolveItemTint` does.
5. **One client class, two methods.** `client.mesh.PlateProjection.project`
   takes one quad or a list and returns a new quad or an immutable list; the
   sources are never changed. Gathering a represented model's quads (the general
   list, then the six sides, with a seed), the bounded block view, caching, and
   reload stay GTCEuR's, for step G8. Rejected: a gatherer from an `IBakedModel`
   and state, and a cache for one atlas generation.

Smaller choices, OrthLib's own:

- Positions are read as floats, widened to double, projected, and narrowed once.
  A wall's UV is the sprite's `getInterpolatedU(16 u)` and `getInterpolatedV(16 v)`
  of the projected position clamped to [0, 1], with the in-plane axes taken in
  x, y, z order skipping the wall's constant one: (y, z) for x, (x, z) for y,
  (x, y) for z.
- A quad with two constant coordinates is a line, not a face. It takes the wall
  rule by its first constant coordinate other than depth, and keeps to the
  block's edges only if it is not flat in depth.
- An `ITEM` quad keeps its source normal bytes, the oracles' rule. A `BLOCK`
  quad has no normal, so the writer derives one from its projected diagonals,
  and a sloped quad's shade follows its squashed shape.
- A quad with a position that is not finite, a format without the elements
  above, data of another length, a wall without a sprite, a null argument, or a
  thickness outside (0, 1] is refused with `IllegalArgumentException` or
  `NullPointerException`.
- No type or method mirrors CCL (R-205).

## API

| Type | Members |
| --- | --- |
| `client.mesh.PlateProjection` (client) | `project(BakedQuad quad, EnumFacing side, double thickness)`; `project(List<BakedQuad> quads, EnumFacing side, double thickness)` |

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| Six plate faces, full, partial and sloped quads | `PlateProjectionTest.theFacadeVectorsOnSixSides` | The R3 fixture's hand vectors, eight cases in a face-local basis mapped to each of six sides, with expected positions as exact binary fractions, expected UVs from the sprite's bounds and a hand table of wall axes, and expected tints |
| Attributes kept | `PlateProjectionTest.everyOtherWordIsKept` | Asymmetric colour, lightmap and normal words in the fixture's eight-word format, compared word by word; face, sprite, diffuse flag and format |
| Sources unchanged | `PlateProjectionTest.theSourceIsNotChanged` | Vertex data before and after |
| A thickness other than 1/8 | `PlateProjectionTest.aThinPlate` | Hand values at 1/16 |
| The game's own formats | `PlateProjectionTest.blockAndItemQuadsKeepTheWordsTheWriterReads` | A `BLOCK` floored quad and an `ITEM` quad projected, then written by `PlainWriter`: the written light is the larger of the packed light and the source's floor, and the written normal the source's bytes |
| A list projects in order | `PlateProjectionTest.aListProjectsInOrder` | Each quad projected alone |
| Refusals | `PlateProjectionTest.refusals` | A non-finite position, a format without a float UV, a short array, a wall without a sprite, thickness 0, above 1 and NaN |
| Tint | `PlateProjectionTest.theFacadeVectorsOnSixSides`, `wallsLoseTheirTint` | Tint 3 kept on non-walls and -1 on walls |
| A projection in another format is written (since O4's amendment) | `PlateProjectionTest.aProjectionInAnotherFormatIsWritten` | The same quad in `ITEM`, projected and written with a tint and an alpha-`0x00` multiplier: equal bytes into `ITEM`, `BLOCK` and `POSITION_TEX_COLOR_NORMAL` |
| Tint applied after projection | `PlateProjectionTest.theWriterAppliesTheTintTheProjectionKeeps` | The fixture's tint oracle: lookup `0x4080c0`, written with alpha `0xFF` and with alpha `0x00` through `PlainWriter`, gives its expected words `0x80000000`, `0x40000040`, `0xc0008000`, `0xffc00000`; a wall is written unchanged |

Pixels are not among the Handbook's tests for O5. GTCEuR step G8 draws a facade
over a sloped and a tinted block. A probe that drew the projected quads two ways
would only test the writer again, which O4 did.

## Not covered

- Final lighting of a facade in a world (C11): the game's lighter, through the
  model GTCEuR builds in step G8.
- Which quads of a represented model a facade gathers, and the block view it
  reads them through: GTCEuR's policy, for step G8.

## The ledger members N5 serves

The rule: a member serves N5 if it fits a represented block's quads to a facade
plate. At GTCEuR's `b92829e02` that is these members of
`client/renderer/handler/FacadeRenderer.java` and the cover that calls them:

| Member (paths under `gregtech/`) | What N5 offers |
| --- | --- |
| `FacadeRenderer.sliceQuads` | The projection of each quad |
| `FacadeRenderer.clampF` | The depth clamp with its residual, inside the projection |
| `FacadeRenderer.renderBlockCover` | Projected quads for the block's facade, which GTCEuR's model returns |
| `FacadeRenderer.renderItemCover` | Projected quads for the facade item |
| `common/covers/CoverFacade.renderCover` | The same, for the cover that draws the facade |

Their import blocks follow them, as R-205's import rule has it. The ledger
records these with the tool, as O4 did for N4 (see the re-key):
seven members carry N5, and six of them move from consumer-first to library-first.
N5 gives each a part of its job;
none is covered until GTCEuR's step G8 uses it and that step's tests pass.

## Provenance

Written for OrthLib from the R3 fixture's recorded behaviour and its hand
vectors, which were themselves written from behaviour with no donor code. No CCL
source or decompiled body was opened, and GTCEuR's `FacadeRenderer`, whose
facade code its own comments credit to ThermalDynamics, was not opened for N5:
its members above were named from the ledger.
