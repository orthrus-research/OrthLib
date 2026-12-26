# O1: composition, the 24 orientations and UV turns (piece N1)

Recorded on 2026-12-13 and committed before the code, though written alongside
it. OrthLib step O1 builds piece N1 of the CodeChickenLib (CCL) move:
composition of `Affine3`, exact quarter turns, the 24 block orientations, and
turning and mirroring a quad's UVs (GTCEuR Handbook at tag `edition-2026-12-22`,
Chapter 33, "What OrthLib has, what the game has, and what is new" and "The
steps"; rulings R-205 to R-216). It follows O0.

## Decisions

The owners chose these on 2026-12-13, where Chapter 33 left the choice open:

1. **Orientations have no frame of their own.** An orientation is named by where
   it sends faces, and is built from quarter turns about a face or as the one
   rotation that takes two perpendicular faces to two others. There is no
   front-and-up factory and no public ordinal. GTCEuR keeps its own reference
   frame and how it packs an orientation into its block word, which R-207 leaves
   open.
2. **A UV turn moves the existing UVs around the four corners**, by quarter turns,
   with an optional mirror of U within the quad's own U range. The face keeps its
   sprite region. The rule is tested against the game's own `BlockFaceUV`
   rotation.
3. **Orienting a quad turns its positions about the block centre and carries its
   cull face.** It does not turn the UVs: which faces turn their texture stays
   GTCEuR's policy. The existing `MeshQuad.transformed(Affine3)` still clears the
   cull face.

## API

In `core`, with no game dependency:

| Type | Members |
| --- | --- |
| `api.geometry.Affine3` | `then(Affine3)`: this map first, then the argument. `inverse()`. Results are admitted maps and reject as `of` does. Negative zero coefficients are stored as zero. `coefficient(int)`, added in O4: one coefficient without the copy `coefficients()` makes, for code that applies a map per vertex |
| `api.geometry.Orientation` | `identity()`, `all()` (24, identity first), `quarterTurn(BoxFace, int)`, `of(BoxFace, BoxFace, BoxFace, BoxFace)`, `apply(BoxFace)`, `apply(Point3)`, `then`, `inverse`, `affine()`, `aboutBlockCentre()`, `about(Point3)` |
| `api.mesh.UvTurn` | A record of quarter turns (0 to 3) and a mirror flag: `none()`, `of(int, boolean)`, `all()` (8), `then`, `inverse` |
| `api.mesh.MeshQuad` | `oriented(Orientation)` and `turnedUvs(UvTurn)` |

In the root module, common side: `minecraft.geometry.Facings`, converting
`BoxFace` to and from the game's `EnumFacing` and the game's horizontal
`Rotation` to an `Orientation`. `MeshPlan` now uses it in place of its private
face table.

Turns follow the right-hand rule: a quarter turn about a face is counterclockwise
as seen from outside that face. The game's `EnumFacing.rotateAround`,
`EnumFacing.rotateY` and `ModelRotation`'s 90 degree turns are a quarter turn by
-1 in this convention. The tests pin that.

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| The 24 are exactly the rotations of the cube, each once | `OrientationTest.allIsExactlyTheTwentyFourRotationsOnce` | Every 3x3 matrix of -1, 0 and 1 that is a signed permutation with determinant +1 |
| Closure: composition is the matrix product and stays in the 24 | `compositionIsClosedAndIsTheMatrixProduct`, `compositionIsAssociativeWithAnIdentity` | Integer matrix product |
| Inverses are the transposes, exactly | `everyOrientationHasItsTransposeAsInverse` | Integer transpose |
| Quarter turns are right-handed and of order four | `quarterTurnsFollowTheRightHandRule`, `quarterTurnsCountModuloFourAndAgreeOnOppositeFaces` | Rodrigues' formula |
| The three axis turns generate the 24 | `theThreeAxisTurnsGenerateAllTwentyFour` | Closure from the identity |
| Two face pairs name one orientation | `twoPerpendicularFacePairsNameOneOrientation` | Each orientation's own face images |
| Turns about the block centre are exact | `blockCentreTurnsMapTheUnitBlockOntoItselfExactly` | Integer matrix about (0.5, 0.5, 0.5) |
| `then`, `inverse`, `aboutBlockCentre` and `apply(BoxFace)` allocate nothing | `composingAndInvertingAllocateNothing` | The thread's allocated bytes over 200,000 calls |
| `Affine3` composition and inverse residuals | `Affine3CompositionTest` | Sequential application, 1e-12 relative; exact maps compose and invert exactly |
| Agreement with the game's `EnumFacing` | `FacingsTest`: the six facings, `rotateAround` on each axis, `rotateY` and `rotateYCCW`, and the 24 generated from the game's own turns | The game's methods |
| Agreement with the game's `Rotation` and `ModelRotation` | `FacingsTest.theGamesHorizontalRotationsAreTurnsAboutUp`, `GameOrientationTest.theGamesModelRotationsAreOrientations` | The game's `rotate` and `rotateFace` |
| An oriented quad's positions, normal, light face and cull face | `OrientedQuadTest.orientedQuadsTurnPositionsAboutTheBlockCentreAndKeepUvs`, `orientingComposesAndKeepsAnEmptyCullFaceEmpty` | Turned corners from the face images |
| UV turns are a group of eight; they move only UVs | `OrientedQuadTest.uvTurnsFormAGroupOfEight`, `uvTurnsMoveTheExistingUvsAndKeepEverythingElse` | Composition by application |
| A quarter turn turns the picture clockwise as seen from outside | `aQuarterTurnTurnsThePictureClockwiseAsSeenFromOutside` | Where the top-left texel shows, by hand |
| Agreement with the game's face rotation and a reversed UV region | `GameOrientationTest.theGamesFaceRotationIsTheUvTurn`, `aReversedUvRegionIsTheMirroredTurn` | The game's `FaceBakery` with `BlockFaceUV` on full and partial boxes |

The root build runs all of these (`rootBuild`, then `build`).

## The ledger members N1 serves

R-205 moves only pieces N3 to N7 to library work, so N1 changes no disposition and
`o0-dispositions.json` is not
edited. The rule: a member of the re-keyed ledger serves N1 if, at GTCEuR's
`31428c135`, it uses CCL's `vec.Rotation`, `vec.Transformation`,
`vec.TransformationList`, `uv.UVTransformation` or `uv.UVTransformationList`, or
calls `Matrix4.rotate` or `Matrix4.apply`, other than by an import. Eighteen
members match, both through the ledger's re-keyed occurrences and directly in the
inventory of `31428c135`; no new use or new member matches. N1 gives each a part of its job; none is covered until GTCEuR's
step uses it and that step's tests pass.

| Member (paths under `gregtech/`) | Plan in Chapter 33 | What N1 offers |
| --- | --- | --- |
| `api/cover/CoverHolder`: fields `REVERSE_HORIZONTAL_ROTATION`, `REVERSE_VERTICAL_ROTATION` | Not settled | Half turns about the block centre: `quarterTurn(..., 2).aboutBlockCentre()` |
| `api/cover/CoverHolder.renderCovers` | Not settled | Composing those turns with a translation: `Affine3.then` |
| `api/metatileentity/multiblock/MultiblockControllerBase.renderMetaTileEntity` | Look data | The front and upwards facing of a multiblock as one of the 24, about the block centre |
| `client/renderer/cclop/UVMirror` (two members) | Removed outright | Its one use mirrors V; see `Textures.drawFace` |
| `client/renderer/texture/Textures.drawFace` | Not settled | Mirrors V between the box's Z bounds: the existing `cuboidFace(..., mirrorDownV)`, or `UvTurn.of(2, true)` on a face whose UVs are a rectangle's corners |
| `client/renderer/texture/cube/OrientedOverlayRenderer.getRotation`, `.renderOrientedState` | Not settled | Turning top and bottom overlays to the front facing: `oriented` and `turnedUvs` |
| `client/renderer/texture/cube/AlignedOrientedOverlayRenderer`: field `DEF_ROT`, `getRotation` | Not settled | The same, for side overlays |
| `client/renderer/texture/custom/ClipboardRenderer.renderBoard` | Not settled | Quarter turns about up, at the block centre |
| `common/covers/CoverDigitalInterface.renderCover` | Look data | Quarter turns about up, for the cover's spin |
| `common/ToolEventHandlers.renderGridOverlays`, `.drawRotationMarker`, fields `ROTATION_MARKER_TRANSFORM_CENTER`, `ROTATION_MARKER_TRANSFORMS_SIDES_TRANSFORMS`, `ROTATION_MARKER_TRANSFORMS_CORNER` | Not settled | The side turns as orientations taking up to a face. GTCEuR step G2 turns the tool overlay's transforms into constants, and may use these or not |

The ledger has since been re-keyed to GTCEuR `b92829e02`
(the re-key). There, GTCEuR step G2 has removed the CCL
uses of the `ToolEventHandlers` members above.

Not counted: `Vector3.rotate` by arbitrary angles in particles and effects, which
GTCEuR step G2 moves to the game's `Vec3d`, and `Matrix4.translate`, `scale` and
`copy`, which `Affine3` already covered.

## Provenance

Written for OrthLib from the geometry of the cube and from the game's own classes.
The 24 are generated from axis quarter turns, never typed in as a table; the
face-to-facing table is read from the game's `EnumFacing.getFacingFromAxis`. No
CCL source or decompiled body was opened. GTCEuR's members above were read for
the behaviour they need, and no code of theirs was copied. Expected values in the
tests come from the oracles in the table above, not from the code under test.
