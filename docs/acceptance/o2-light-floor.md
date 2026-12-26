# O2: a light floor and a baked format with a lightmap (piece N2)

Registered on 2026-12-13, before the code. OrthLib step O2 builds piece N2 of
the CodeChickenLib (CCL) move: a light floor on a quad, and a baked format that
carries a lightmap (GTCEuR Handbook at tag `edition-2026-12-22`, Chapter 33,
"Emissive layers", "What OrthLib has, what the game has, and what is new" and
"The steps"; rulings R-205 to R-216). It follows [O1](o1-orientations.md) and
the re-key.

Emissive parts carry a light floor of 15 for block light and sky light. The
game's lighter then keeps the larger of its own light and the floor, so the face
stays bright in the dark without any operation of the consumer's. Until now
`MeshPlan` baked every quad in the game's `ITEM` format, which has no lightmap,
so a floor had no place to go.

## What the game does

Read in the bytecode of the pinned Cleanroom jar:

- `VertexLighterFlat.processQuad` reads the quad's lightmap, computes its own
  and keeps the larger of each channel, when the quad's lightmap has two
  elements. `VertexLighterSmoothAo` overrides `updateLightmap` but not
  `processQuad`, so smooth lighting keeps a floor too. Where a quad has no
  normal, the lighter makes one from its positions.
- `ForgeModContainer.forgeLightPipelineEnabled` defaults to true. With it off,
  `BlockModelRenderer.renderQuadsSmooth` and `renderQuadsFlat` copy
  `getVertexData()` raw into the buffer, 7 ints a vertex, then overwrite the
  lightmap with `putBrightness4`. A format of another size corrupts that buffer.
  A 28-byte format with a lightmap loses its floor there and nothing else.
- The item renderer takes `LightUtil.renderQuadColorSlow` for a quad whose
  format is not the buffer's. An element the quad lacks arrives as an empty
  array.
- Quadrature's direct lighting path takes only quads whose format is
  `DefaultVertexFormats.ITEM` itself. Every other quad goes through Forge's
  lighter. `MeshPlan` bakes unfloored quads with `ITEM` itself, not a copy, so
  they take Quadrature's direct path; floored quads, in `BLOCK`, take Forge's
  lighter, which keeps the floor. O2 does not change Quadrature.

## Decisions

The Handbook left two choices open, and the owners have not ruled on them. They
were made as follows when the step was built, and are the owners' to reverse:

1. **The floor is on the material.** `MeshMaterial` gains a `LightFloor`, beside
   sprite, colour, tint and diffuse, which OrthLib already keeps per material.
   Its four-argument constructor stays and means no floor, so existing callers
   compile and bake as before. A sprite wanted both with and without a floor
   becomes two materials. The Handbook's wording is "a light floor on a quad".
   Every quad names one material, so each quad still has exactly one floor.
2. **Floored quads bake in the game's `BLOCK` format; others stay `ITEM`.**
   `DefaultVertexFormats.BLOCK` is 28 bytes: position, colour, UV and the
   lightmap as two shorts. It is the format the game's own block buffer uses. A
   quad with no floor bakes exactly as before, to the byte, so the R2 evidence
   and existing tests hold. One model may hold both formats, since the game
   reads the format per quad. The cost: drawn as an item, a floored quad has no
   normal and is shaded as if it had none. Baking an `ITEM` copy for items, or a
   longer format, is left to O3 or GTCEuR step G6 if machine items need it.
   A test pins the cost: Forge's item path keeps the position and UV of a
   floored quad and gives it a zero normal.

Smaller choices, OrthLib's own:

- `LightFloor` is a record of two levels, block and sky, each 0 to 15, with
  `none()` and `full()`. A level is the game's light level, not a packed
  coordinate. The baker packs it as the game does: each level shifted left by
  four, block in the low short and sky in the high short.
- No type or method mirrors CCL (R-205): there is no lightmap operation, only
  data on the material.

## API

| Type | Members |
| --- | --- |
| `api.mesh.LightFloor` (core) | `of(int block, int sky)`, `none()`, `full()`, `isNone()`, `block()`, `sky()` |
| `api.mesh.MeshMaterial` (core) | A fifth component `lightFloor`. The four-argument constructor stays and takes `LightFloor.none()` |
| `client.mesh.MeshPlan` (client) | Bakes a material with a floor in `DefaultVertexFormats.BLOCK`, its lightmap the floor; all else unchanged |

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| Levels are 0 to 15 on each channel; none and full | `LightFloorTest` (core) | The game's light levels by hand |
| The four-argument material has no floor | `LightFloorTest` | Record equality |
| Packed bytes of a floored quad, for all 16 levels of each channel | `LightFloorBakeTest.floorsPackAsTheGamesOwnBlockVertices` | The same vertex written through the game's `BufferBuilder` in `BLOCK` format, with `lightmap(sky << 4, block << 4)` |
| A plan with no floor bakes today's bytes | `LightFloorBakeTest.unflooredQuadsKeepTheirItemBytes` | The same vertex written through the game's `BufferBuilder` in `ITEM` format, with the quad's normal |
| Drawn as an item, a floored quad keeps position and UV and has no normal | `LightFloorBakeTest.aFlooredQuadDrawnAsAnItemHasNoNormal` | Forge's `LightUtil.renderQuadColor` into an `ITEM` buffer |
| One plan holds both formats | `LightFloorBakeTest.oneModelHoldsBothFormats` | Each quad's format by its material |
| In a dark scene the floored quad is bright and its neighbour is not, through the game's lighter, smooth and flat | `DarkSceneTest` | `MeshPlan.emit` through the game's `ForgeBlockModelRenderer`, light pipeline on, in a world with no light: the floored quad's lightmap word is the floor, the other's is 0 |
| A partial floor keeps the larger of the floor and the world's light | `DarkSceneTest.theLighterKeepsTheLargerOfFloorAndWorld` | A world lit to known levels |
| With the light pipeline off, the floor is lost and nothing else | `DarkSceneTest.thePlainRendererOverwritesTheFloorWithoutCorruption` | The plain `BlockModelRenderer`: every other vertex word is the baked word |

The last row is the Handbook's known limit, recorded rather than fixed. The
check under Quadrature's lighter belongs to Quadrature.

## The ledger members N2 serves

R-205 moves only pieces N3 to N7 to library work, so N2 changes no disposition and
`o0-dispositions.json` is not
edited. The rule: a member of the re-keyed ledger serves N2 if, at GTCEuR's
`b92829e02`, its body constructs GTCEuR's `LightMapOperation`, which sets a fixed
lightmap through CCL's `CCRenderState.brightness`, or it is that operation's own
`load` or `operate`. Ten members match; every construction is
`new LightMapOperation(240, 240)`, a floor of 15 on both channels.

| Member (paths under `gregtech/`) | Plan in Chapter 33 | What N2 offers |
| --- | --- | --- |
| `client/renderer/cclop/LightMapOperation.load`, `.operate` | Removed outright | Its job becomes `LightFloor.full()` on the emissive material |
| `client/renderer/texture/cube/SimpleOverlayRenderer.renderOrientedState` | Not settled | The emissive overlay's material with a full floor |
| `client/renderer/texture/cube/OrientedOverlayRenderer.renderOrientedState` | Not settled | The same, with O1's turns |
| `client/renderer/texture/cube/SidedCubeRenderer.renderOrientedState` | Not settled | The same |
| `client/renderer/texture/cube/SimpleSidedCubeRenderer.renderOrientedState` | Not settled | The same |
| `client/renderer/texture/cube/SimpleOrientedCubeRenderer.renderOrientedState` | Not settled | The same |
| `client/renderer/texture/custom/FireboxActiveRenderer.renderOrientedState` | Not settled | The same |
| `client/renderer/texture/custom/LargeTurbineRenderer.renderSided` | Not settled | The same, for the rotor's two emissive layers |
| `common/metatileentities/multi/MetaTileEntityPrimitiveBlastFurnace.renderMetaTileEntity` | Look data | The same, for the glowing interior |

N2 gives each a part of its job; none is covered until GTCEuR's step uses it and
that step's tests pass. Not counted: `lightMatrix.locate` and `setBrightness`,
which are CCL's second light engine. The one drawing path drops that engine for
the game's lighter (Chapter 33, "One drawing path"), with or without a floor.

## Provenance

Written for OrthLib from the game's own classes. The lighter's behaviour was read
in the pinned jar's bytecode, and the packing is tested against the game's
`BufferBuilder`. No CCL source or decompiled body was opened. GTCEuR's members
above were read for the floor they set, and no code of theirs was copied.
