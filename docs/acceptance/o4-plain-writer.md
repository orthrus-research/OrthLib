# O4: a plain writer (piece N4)

Registered on 2026-12-13, before the writer's code. OrthLib step O4 builds piece
N4 of the CodeChickenLib (CCL) move: a plain writer, which writes a prepared
part into a borrowed buffer with a transform, a colour and a packed light,
allocating nothing (GTCEuR Handbook at tag `edition-2026-12-22`, Chapter 33,
"One drawing path: describe, bake, select", "What OrthLib has, what the game
has, and what is new" and "The steps"; rulings R-205 and R-216). The Handbook's
tests are bytes for each transform, pixels, and state restored. It follows
[O3](o3-part-catalog.md). GTCEuR step G7, per-frame parts through the writer and
contributions, waits for O4.

The writer serves what a model selected by state cannot: geometry drawn every
frame (a block-entity renderer), geometry outside its own block by a length a tile
holds (the miner's pipe), dynamic item drawing, and previews. The prepared part is
the same baked quads a `PartCatalog` model returns, so a part looks the same
through either path.

## What the game does

Read in the bytecode of the pinned Cleanroom jar:

- Forge's batched block-entity pass (`TileEntityRendererDispatcher.preDrawBatch`)
  begins the batch buffer in `GL_QUADS` with `DefaultVertexFormats.BLOCK`, and
  hands it to each `renderTileEntityFast`. Batched renderers set the buffer's
  translation and write positions relative to it; `drawBatch` sets the GL state
  and draws.
- `BufferBuilder.pos`, `color`, `tex`, `lightmap` and `normal` each write the
  current element of the buffer's format, by that element's type, and move to the
  next element, skipping padding; `pos` adds the buffer's translation. They must
  be called in the format's element order. `endVertex` reserves room for the next
  vertex and allocates only when the buffer must grow.
- `color` does nothing and does not move to the next element while the buffer's
  colour is disabled (`noColor`), so a format with colour cannot be written
  element by element then.
- `lightmap(sky, block)` writes `block` in the first short and `sky` in the
  second, the layout of the game's packed light (`getCombinedLight`): the block
  level shifted left by four in the low short, the sky level in the high one
  (the O2 bake test already writes its oracle so).
- Forge's `LightUtil.diffuseLight(x, y, z)` is the face shade the flat lighter
  multiplies into a quad's colour when the quad asks for diffuse lighting.

## Decisions

The Handbook leaves the writer's API open. The owner chose these on 2026-12-13,
each as proposed, and confirmed render interface 1.1 for O3's open edge (below).

1. **Input: any list of the game's baked quads in its `ITEM` or `BLOCK` format.**
   `PartCatalog.quads(int part)` gives every quad of one part, in its
   description's order, as one immutable list made at bake, and the empty list
   once the catalog is retired. So catalog parts, `MeshPlan` quads and other
   lists in those two formats all write. Rejected: a writer that takes only a
   catalog and a part number. *Widened on 2026-12-13, see
   [the amendment](#amendment-any-readable-format-and-tinted-alpha):* any
   format whose elements the writer can read.
2. **Targets: any `GL_QUADS` buffer whose elements are among position (three
   floats, required), colour (four unsigned bytes), texture (two floats), lightmap
   (two shorts), normal (three bytes) and padding.** That is `BLOCK` (the batched
   block-entity buffer), `ITEM` (item drawing), `POSITION_TEX_COLOR` and
   `POSITION_COLOR` (contributions), `POSITION_TEX_LMAP_COLOR` and
   `POSITION_TEX_COLOR_NORMAL`. Vertices go through `BufferBuilder`'s own element
   methods, so the buffer's translation applies as it does for the game's batched
   renderers. Elements the target lacks are not written. Rejected: raw copies
   into `BLOCK` and `ITEM` only, which ignore the translation.
3. **Transform: an `Affine3`.** Positions are mapped by it; normals by its inverse
   transpose, renormalised; a reflection reverses the vertex order, as
   `MeshQuad.transformed` does. The camera offset is the buffer's translation;
   repeated offsets, such as up to 256 pipe segments, use precomputed maps.
   `Affine3.coefficient(int)` reads the map without a copy (an N1 change, in its
   own commit). Rejected: a map and three loose translation numbers per call.
4. **Colour: an ARGB multiplier for tinted quads.** A quad with a tint index takes
   it, all four channels, as the game takes a block colour for tinted quads; an
   untinted quad keeps its baked colour. `-1` changes nothing. Rejected: a
   multiplier on every vertex, and a colour per tint index. *Amended on
   2026-12-13, see [the amendment](#amendment-any-readable-format-and-tinted-alpha):*
   the multiplier's red, green and blue only; a tinted quad keeps its alpha.
5. **Light and shade.** The light is the game's packed light. Where the target has
   a lightmap, each channel is the larger of it and the quad's own light floor
   (a `BLOCK` quad's lightmap, as O2 bakes it), which is what Forge's lighter
   keeps. Where the target has no normal, a quad that asks for diffuse lighting
   has its red, green and blue multiplied by the game's face shade of its
   transformed normal, as the flat lighter does; a target with a normal is left to
   the host's lighting. Rejected: no shading.
6. **Buffer only.** The writer writes vertices into a buffer the host began. It
   never begins, finishes or draws a buffer, makes no GL call, and leaves the
   buffer's format, mode and translation as it found them. It checks everything
   before it writes the first vertex, so a refused write leaves the buffer as it
   was. Rejected: a draw helper that sets and restores GL state.

Smaller choices, OrthLib's own:

- `client.mesh.PlainWriter`, a final class with one static `write`, on whatever
  thread owns the buffer. It answers the number of vertices written.
- The arithmetic, which the tests' oracle repeats independently:
  - a position is the source float widened to double and mapped as
    `Affine3.toQuery` maps it, then handed to `BufferBuilder.pos`;
  - the source normal is the quad's normal bytes, or for a quad without a normal
    (a `BLOCK` quad), and a quad whose normal bytes are all zero, the cross
    product of its diagonals, (v2 - v0) x (v3 - v1); it is mapped by the
    cofactor matrix of the map's linear part, times the sign of its determinant,
    and normalised in double, then narrowed to float;
  - a colour channel is `(int) (c * (m / 255f) * shade)` for tinted red, green and
    blue, `(int) (c * shade)` for untinted, and alpha `c`, tinted or not, where
    `c` is the baked byte (255 for a quad without a colour) and `m` the
    multiplier's (amended on 2026-12-13; alpha was `(int) (c * (m / 255f))`
    tinted);
  - the light floor is the quad's lightmap, where its format has one, and none
    otherwise;
  - UVs are copied.
- A buffer with colour disabled, a mode other than `GL_QUADS`, a format element
  outside the list above, or a quad in a format the writer cannot read or not
  four vertices of its format is refused with `IllegalArgumentException`
  (amended on 2026-12-13; it was a quad in a format other than `ITEM` or
  `BLOCK`, or of another length).
- No type or method mirrors CCL (R-205): there is no render state, no operation
  pipeline and no mutable matrix.

## API

| Type | Members |
| --- | --- |
| `api.geometry.Affine3` (core) | `coefficient(int)`: one row-major coefficient, no copy |
| `client.mesh.PartCatalog` (client) | `quads(int part)`: the part's quads, in its description's order; empty once retired |
| `client.mesh.PlainWriter` (client) | `write(List<BakedQuad> quads, Affine3 transform, int argb, int packedLight, BufferBuilder buffer)` |

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| Bytes for each transform, into each target format | `PlainWriterTest.bytesForEachTransform` | The same vertices written by hand through the game's `BufferBuilder` from the parts' descriptions, with the arithmetic above: positions, winding and normals from `MeshQuad.transformed`, UVs through the sprite, shade from the game's `LightUtil.diffuseLight`. The identity, a translation, the 24 orientations about the block centre with and without a translation, a scale and reflections, into `BLOCK`, `ITEM`, `POSITION_TEX_COLOR`, `POSITION_COLOR`, `POSITION_TEX_LMAP_COLOR` and `POSITION_TEX_COLOR_NORMAL` |
| Through the identity into `BLOCK` and `ITEM`, a part's baked bytes come back, but for the light and the shade | `PlainWriterTest.theIdentityWritesTheBakedWords` | The catalog's own `BakedQuad` vertex data |
| A reflection keeps the face outward | `PlainWriterTest.aReflectionReversesTheWinding` | The right-hand normal of the written positions against the mapped normal |
| Tint and colour; light against the floor | `PlainWriterTest.colourMultipliesTintedQuadsOnly`, `lightIsTheLargerOfPackedAndFloor` | Hand values |
| A tinted quad keeps its alpha, whatever the multiplier's alpha byte | `PlainWriterTest.aTintedQuadKeepsItsAlphaWhateverTheMultipliersAlpha` | The baked alpha byte |
| Other formats are read by their offsets | `PlainWriterTest.otherFormatsAreReadByTheirOffsets` | The oracle above, from the catalog's quads packed by hand into Forge's `POSITION_TEX_COLOR_NORMAL` (no lightmap, so no floor), a format with every element in another order and a padding byte after the normal, and one whose normal starts a byte into its word, for every transform and target |
| Formats past the writer's 16 are read again when they come back; a format changed after it was read is read again | `PlainWriterTest.manyFormatsAndAChangedFormatAreReadAgain` | The first format's bytes; a quad of the format's old length refused |
| A quad without a colour is white | `PlainWriterTest.aQuadWithoutColourIsWhite` | Hand values, from a `POSITION_TEX` quad |
| The buffer's translation applies, and the writer leaves it, the format and the mode as they were | `PlainWriterTest.theBuffersTranslationAppliesAndStateIsKept` | `BufferBuilder`'s own fields read back |
| A refused write leaves the buffer as it was, for each format the writer cannot read | `PlainWriterTest.aRefusedWriteWritesNothing` | Vertex count and bytes before and after; the unreadable quad last in the list |
| Writing allocates nothing | `PlainWriterTest.writingAllocatesNothing` | The thread's allocated bytes over many writes into a buffer with room, the game's formats and two others: zero |
| No GL call | `PlainWriterTest.writingMakesNoGlCall` | The writer's class files (its own and its layout's) reference no `org.lwjgl` or `GlStateManager` member |
| A shear, whose normal is not exact in float | `PlainWriterTest.aShearIsWrittenWithinOneStepOfEachByte` | The same oracle: positions and UVs exact, every other byte within one |
| The catalog's per-part lists | `PlainWriterTest.partQuadsAreTheDescriptionsInOrderAndEmptyOnceRetired` | The parts' descriptions; the empty list after `close` |
| Pixels: the writer draws what the game draws | The `writer-probe` launch and its tour (below) | The game's own path in the same frame state |

## Pixels

The owner chose an OrthLib launch and tour for the pixels. `[launch.writer-probe]`
in `project.toml` runs OrthLib and its writer probe (`src/writerProbe`, a client
fixture built by the `probe` check and never in a production artifact) on
`[launch.probe-world]`, a flat local world:

```
wb play orthlib:writer-probe --tour verification/writer-probe/tour.json --desktop hidden
```

The probe draws one part, six faces with six materials (two tinted, one of them
with a sprite that is mostly transparent, and one floored, whose quad bakes in
`BLOCK` and so is drawn from `BLOCK` into each other target), as a grid over the whole frame: a
row for each target format, `BLOCK`, `ITEM`, `POSITION_TEX_COLOR` and
`POSITION_COLOR`, and a column for each transform: the identity, four
orientations about the block centre, a scale with a translation, a reflection and
a shear. The tour's `writer` view draws every cell through `PlainWriter.write`;
its `game` view draws the catalog's same quads through the game's own path: the
transform as a GL matrix, Forge's `LightUtil.renderQuadColor` with the tint as its
colour, and a reflection drawn with the front face turned. The projection, the
cell's place and tilt, the atlas and the GL state are the same for both. The probe
reads both frames back, files them as the tour's captures and writes
`writer-probe.json`, the comparison per cell, into the session folder.

The launch records this comparison and sets no threshold: a session ends `ok`
whatever the pixels show, so read `writer-probe.json` and the captures, not the
session's outcome.

Session `20261213-211401-6728ba` (kept), at 1280x720, with the probe of an earlier commit (the same
result in two earlier sessions): of the 921,600 pixels of the frame, 2
differ, both in the `BLOCK` x shear cell, by at most 12 in one channel. Every
other cell of the 32 is identical, the reflections and the tint included, and
each cell lights the same pixel count in both views. Both pixels are inside a
face, not on its edge, and each takes the colour of the next texel, which the
other view shows beside it: a texel-sample flip, on the shear's top face and its
`MAX_Z` face, both unfloored. In the `BLOCK` row the game's path sends those
quads through `renderQuadColor`'s converting path; the same pixels in the
`ITEM` row, where they go through its direct path, and in the
`POSITION_TEX_COLOR` row are identical. The cause is not established: the
writer maps a position in double and narrows it once, the GL matrix maps it in
float, which can move a sample across a texel boundary.

## Amendment: any readable format, and tinted alpha

Approved by the owner before step O7, as an improvement to N4, and made on
2026-12-13.
Decisions 2, 3, 5 and 6 are unchanged.

**Why.** O5's `PlateProjection` keeps a quad's source format. A represented
block whose model bakes in another Forge format (`POSITION_TEX_COLOR_NORMAL`,
or a mod's own) therefore projects correctly, but the writer refused it. And
the writer multiplied a tinted quad's alpha by the multiplier's, where the
game's block colours, and the facade fixture O5 pins, keep the quad's alpha;
so every caller had to pass alpha `0xFF`.

**Input (decision 1).** A quad may be in any format whose elements the writer
can read: a position (three floats) and a first UV (two floats), both
required; a colour (four unsigned bytes), a lightmap (two shorts) and a normal
(three bytes), each optional; and padding. Each element appears once; the
floats, colour and lightmap start on a word boundary, and the normal's three
bytes lie inside one word, so each is read by its offset in the format. A
missing colour is white, a missing lightmap is no light floor (the packed
light still applies), and a missing or all-zero normal comes from the
geometry, as an earlier change did for an unnormalled `ITEM` quad. Any other element (a
float normal, a float lightmap, another first UV), a format that is not whole
words, and a quad that is not four vertices of its format are refused before
anything is written, as before. `ITEM` and `BLOCK` read as they did, so their
bytes are unchanged. The writer keeps each format's layout by identity: `ITEM`
and `BLOCK` always, and up to 16 others, newest first, in an array it replaces
rather than changes; a format seen before is read without allocating. A layout
records the format's size and element count, and is read again if the
(mutable) format has changed.

**Colour (decision 4).** The tint multiplies red, green and blue; a tinted
quad keeps its own alpha, as the game's block colours do. The multiplier's
alpha byte is ignored. Untinted quads keep their baked colour, as before.
Against the first profile, only the tinted quads' alpha bytes move, and only
under a multiplier whose alpha is not `0xFF`. The pixel probe passes
`0xFF60C0FF` and draws `ITEM` and `BLOCK` quads, so by the arithmetic its
captures do not change; the launch was not run again for this amendment.

The API is unchanged: the same `write` signature, with a wider input and the
alpha rule above.

## Not covered

- Face shade in pixels: the probe's materials are unshaded, because the game's
  `renderQuadColor` path shades nothing; shade is pinned in bytes against Forge's
  `LightUtil.diffuseLight`.
- Packed light and the light floor in pixels: the probe turns the lightmap off,
  so neither shows in its captures; both are pinned in bytes
  (`lightIsTheLargerOfPackedAndFloor`, `bytesForEachTransform`).
- An item drawn through the writer with the game's GL lighting, and a contribution
  drawn through it by the absence drawing: the host's, through GTCEuR step G7.
- What the per-frame pass costs: CCL measurement 3.

## The ledger members N4 serves

The rule: a member serves N4 if it draws geometry the frame asks for rather than
the chunk, or draws outside its own block, through CCL's drawing state. At GTCEuR's
`b92829e02` that is the per-frame drawing hook and its overrides, and the miner's
pipe with its box:

| Member (paths under `gregtech/`) | What N4 offers |
| --- | --- |
| `api/metatileentity/IFastRenderMetaTileEntity.renderMetaTileEntityFast` | Per-frame parts written into Forge's batched buffer |
| `common/metatileentities/MetaTileEntityClipboard.renderMetaTileEntityFast` | The same, for the clipboard's board |
| `common/covers/CoverDigitalInterface.renderMetaTileEntityFast` | The same, for the cover's screen frame |
| `api/capability/impl/miner/MinerLogic.renderPipe` | Each segment a precomputed translation of one prepared part, with the light of its own position |
| `api/capability/IMiner`, field `PIPE_CUBOID` | The segment's box becomes that part's description, off the common side (R-343) |

Their import blocks follow them, as R-205's import rule has it. The ledger records
these with the tool, as described in the re-key: ten
members carry N4, and eight of them move from consumer-first to library-first. N4 gives
each a part of its job; none is covered until GTCEuR's step uses it and that step's
tests pass.

## Provenance

Written for OrthLib from the game's own classes: `BufferBuilder`'s element order
and Forge's batched pass and face shade were read in the pinned jar's bytecode, and
the tests write through the game's own `BufferBuilder`. No CCL source or decompiled
body was opened. GTCEuR's members above were read for the jobs they do, and no code
of theirs was copied.
