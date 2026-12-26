# O7: item camera transforms (piece N7)

Registered on 2026-12-13, before the code. OrthLib step O7 builds piece N7 of
the CodeChickenLib (CCL) move: standard item camera transforms, read from the
game's own models, in place of CCL's `TransformUtils.DEFAULT_BLOCK` and
`DEFAULT_TOOL` (GTCEuR Handbook at tag `edition-2026-12-22`, Chapter 33, "What
OrthLib has, what the game has, and what is new" and "The steps"; rulings R-205
and R-216). The Handbook's tests are a unit test and an item probe in a screen.
GTCEuR step G6, items as baked models with three dynamic items on the game's
item-stack renderer, waits for O7.

## What the game does

Read in the bytecode of the pinned Cleanroom jar:

- An item is posed by `ForgeHooksClient.handleCameraTransforms(model, type,
  leftHand)`, which asks the model's `handlePerspective(type)` for a matrix and,
  for a left hand, mirrors it in x on both sides. `IBakedModel.handlePerspective`
  defaults to `ForgeHooksClient.handlePerspective(model, type)`, which turns the
  model's `getItemCameraTransforms().getTransform(type)` into a matrix through
  `TRSRTransformation.from`; an identity transform gives no matrix.
- `IBakedModel.getItemCameraTransforms` defaults to `ItemCameraTransforms.DEFAULT`,
  the identity in every view. N3's `PartCatalog` model did not override it, so a
  catalog model used as an item was drawn with no pose.
- A model file's `display` block is read by `ItemCameraTransforms.Deserializer`:
  a missing left-hand view takes the right-hand one, a missing view is the
  identity. `ItemTransformVec3f.Deserializer` reads rotation in degrees,
  translation in sixteenths clamped to [-5, 5] blocks, and scale clamped to
  [-4, 4]. `ModelBlock.getAllTransforms` takes each view from the model if it
  sets it, else from its parent, up the chain.
- The game's own block items inherit `minecraft:block/block`; flat items
  `minecraft:item/generated` (whose parent, `builtin/generated`, has no file);
  tools `minecraft:item/handheld`, whose parent is `item/generated`. These files
  are in the game's client jar and a resource pack may replace them.
- `BuiltInModel(ItemCameraTransforms, ItemOverrideList)` is the game's own model
  for an item drawn by its item-stack renderer: no quads, `isBuiltInRenderer`
  true, and the transforms it is given.

## Decisions

The Handbook leaves N7's API open. The choices were put to the owner on
2026-12-13, four questions with a recommendation on each, and the owner chose
these on 2026-12-13. Each is the recommended option, and decisions 1 and 4 add to
it.

1. **The game's own value, with an `Affine3` view.** N7 stores the game's
   `ItemCameraTransforms`, which the game's default `handlePerspective`
   applies, left-hand mirror included. A read-only accessor,
   `affine(ItemCameraTransforms, TransformType)`, gives one view of a standard
   as an OrthLib `Affine3`: the matrix the game's `handleCameraTransforms`
   applies, mirrored in x on both sides for the two left-hand views. The
   `Affine3` values are made once per load, so reading one allocates nothing.
   OrthLib code can then write item-posed parts through `PlainWriter` and
   compose them with `Orientation`. Rejected: Forge's `IModelState` or
   `TRSRTransformation` map, which a consumer can still get with
   `PerspectiveMapWrapper.getTransforms`; and an `Affine3` per view as the
   stored value.
2. **Three named standards and any model.** `BLOCK` (`minecraft:block/block`),
   `ITEM` (`minecraft:item/generated`) and `TOOL` (`minecraft:item/handheld`),
   and any plain model file read the same way. Rejected: block and tool only.
3. **Read through the game's resource manager, at each reload, and refused
   before the first.** The model file and its parents are read through an
   `IResourceManager` with the game's `ModelBlock` deserializer, parents
   resolved with `ModelBlock.getParentFromMap`, and the result taken from
   `ModelBlock.getAllTransforms`. So a resource pack that changes `block.json`
   changes N7's block pose as it changes the game's own block items. OrthLib
   reads the standards at each model bake, which follows each resource reload,
   before the bake event's other handlers. `ItemTransforms.current()` answers
   that snapshot and refuses before the first bake. Rejected: one read of the
   default pack.
4. **A catalog model carries them; dynamic items take a built-in model with a
   particle sprite.** `PartCatalog.model` gains an overload that takes an
   `ItemCameraTransforms`, which the model returns from
   `getItemCameraTransforms` (an N3 change, in its own commit). The
   three-argument `model` keeps the identity, as before. The owner asked for the
   three dynamic items (toolbelt, facade cover, clipboard) to take the game's
   `BuiltInModel`, after a check of what it answers. The check found that it
   falls short, so OrthLib adds a small built-in model (below). No general
   wrapper around any `IBakedModel` is added; no caller needs one.

### The check of the game's `BuiltInModel`

Read in the pinned jar's bytecode: `BuiltInModel` answers no quads,
`isBuiltInRenderer` true, `isGui3d` true, `isAmbientOcclusion` false, the
transforms and overrides it was given, and a **null** particle sprite. Of the
game's and Forge's callers of `getParticleTexture`, the block-model ones
(`BlockModelShapes`) and Forge's wrappers, which pass the call on, never reach
an item model on their own. An item model's sprite is asked for in one place,
`ItemModelMesher.getParticleIcon`. It has three callers. `RenderFireball` and
the `Barrier` particle name fixed items, the fire charge and the barrier.
`ParticleBreaking`, the item-crack particle, asks for any item and draws with
the answer. That particle is spawned by eating (`EntityLivingBase.updateItemUse`),
by a tool breaking (`renderBrokenItemStack`) and by a thrown egg's hit; a
snowball's hit uses the snowball item. With a null sprite nothing crashes:
`setParticleTexture(null)` is accepted, and `renderParticle` falls back to
texture-index coordinates, so the particle draws a jittered piece of the first
sixteenth of the block atlas, which is some other sprite. That is the wrong
texture, so OrthLib adds `client.mesh.BuiltInItemModel`. It is the game's
`BuiltInModel` with no overrides, and it fixes only one thing: it answers a
particle sprite.

Smaller choices, OrthLib's own:

- `client.mesh.ItemTransforms` is a final class holding one snapshot of the three
  standards. It has two static `read` methods, which run on any thread that may
  read the resource manager. Forge registers its bake handler on the physical
  client only, from its annotation. A consumer that bakes at the model bake
  event, at any priority but the highest, reads the fresh snapshot.
- `affine` takes one of the snapshot's own three values, by identity, and
  refuses any other with `IllegalArgumentException`. `toAffine` converts any
  value, made on each call. The game's item renderer first moves the block
  centre to the origin, so a block-space part takes
  `Affine3.translation(-0.5, -0.5, -0.5).then(affine)`.
- A read that fails at a bake leaves no current snapshot: `current()` then
  refuses with that failure as its cause, until a later bake reads cleanly.
- A model location `ns:path` is read from `ns:models/path.json`. The chain stops
  at a model with no parent or at a `builtin/` parent, which has no file. A
  missing file is the resource manager's `IOException`; a file the game's
  deserializer refuses is its `JsonParseException`; a parent chain that returns
  to a model already read is refused with `IllegalArgumentException`.
- Forge marks `IBakedModel.getItemCameraTransforms`, `ItemCameraTransforms.getTransform`
  and `ItemTransformVec3f` deprecated, in favour of `handlePerspective` and its
  matrices. The game's own models still answer their pose there and Forge's
  default `handlePerspective` reads it, so N7 keeps the game's value and the
  catalog model overrides the deprecated method, with the warning suppressed.
- Only plain model files: Forge's other model loaders (OBJ, B3D, a blockstate's
  inline model) are not read.
- No type or method mirrors CCL (R-205): there is no `IModelState` constant and
  no item renderer interface.

## API

| Type | Members |
| --- | --- |
| `client.mesh.ItemTransforms` (client) | `BLOCK`, `ITEM`, `TOOL` (model locations); `current()`; `read(IResourceManager)`; `read(IResourceManager, ResourceLocation model)`; `block()`, `item()`, `tool()`; `affine(ItemCameraTransforms standard, TransformType view)`; `toAffine(ItemCameraTransforms, TransformType)`; the model bake handler `modelBake(ModelBakeEvent)`, called by the event bus |
| `client.mesh.BuiltInItemModel` (client) | `BuiltInItemModel(ItemCameraTransforms transforms, TextureAtlasSprite particle)`, a `BuiltInModel` |
| `client.mesh.PartCatalog` (client) | `model(IUnlistedProperty<K>, PartSelector<K>, TextureAtlasSprite particle, ItemCameraTransforms transforms)` |

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| Each standard, in all eight views, is the game's own | `ItemTransformsTest.theStandardsAreTheGamesOwn` | The game's `ModelBlock.getAllTransforms` over the model files of the pinned client jar, parents linked by hand; and, independently, the files read with plain Gson by the rules above (a view from the nearest model that sets it, a left hand from the right, sixteenths and clamps) |
| A pack that replaces a parent changes the result | `ItemTransformsTest.aPackThatReplacesAParentIsRead` | A resource manager whose `block/block.json` is replaced: the replaced views, and `thin_block`'s own views over them |
| Any model file reads the same way | `ItemTransformsTest.anyModelReadsTheSameWay` | `handheld_rod` and `thin_block` against the Gson reading |
| Refusals | `ItemTransformsTest.refusals` | A missing model, a missing parent, a parent cycle, a builtin model |
| Each view as an `Affine3` is what the game applies, the left-hand mirror included | `ItemTransformsTest.eachViewAsAnAffineIsWhatTheGameApplies` | `ForgeHooksClient.handlePerspective` of the game's `BuiltInModel`, then, for a left hand, the game's own `flipX` field applied on both sides, as `handleCameraTransforms` does: every coefficient of all nine views of the three standards |
| Asking for a view allocates nothing | `ItemTransformsTest.askingForAViewAllocatesNothing` | The thread's allocated bytes over many requests: zero; other transforms refused |
| The current snapshot | `ItemTransformsTest.theCurrentSnapshotIsRefusedBeforeTheFirstLoad` | Refused before a load; the game's values after one; refused with the read's failure as cause after a failed one; a new snapshot each load |
| The game's built-in model gives item particles no sprite; OrthLib's gives its own | `BuiltInItemModelTest` | The game's `ItemModelMesher.getParticleIcon` and a `ParticleBreaking` drawn into a buffer: with the game's model, a null sprite and UVs in the atlas's first sixteenth; with OrthLib's, the sprite and UVs inside it; every other answer as the game's model |
| A catalog model carries its transforms, and the game poses it by them | `SelectingModelTest.anItemModelCarriesItsTransforms` | `ForgeHooksClient.handlePerspective` of the game's `BuiltInModel` holding the same transforms, matrix for matrix in all eight views; the three-argument model answers `ItemCameraTransforms.DEFAULT` and no matrix |
| Pixels: a catalog item and a tool posed by N7 draw as the game's own | The `item-probe` launch (below) | The game's stone and iron pickaxe item models, drawn the same way in the same frame state |

The unit tests read the game's model files from the client jar the build's
Cleanroom Gradle plugin keeps in Gradle's cache. No copy of them is committed.

## Pixels

`[launch.item-probe]` in `project.toml` runs OrthLib and its probe jar (the
writer probe's, `src/writerProbe`, a client fixture never in a production
artifact) on `[launch.probe-world]`:

```
wb play orthlib:item-probe --tour verification/item-probe/tour.json --desktop hidden
```

The probe takes `ItemTransforms.current()`, the snapshot OrthLib's bake
handler read in the game. It draws a grid over the whole frame, a column for
each of the eight views and five rows, spaced so that no item reaches a
neighbouring cell. West of x = 50 (the `orthlib` view) each cell is posed by
N7; east of it (the `game` view), by the game's own stone or iron pickaxe item
model.

| Row | `orthlib` view | `game` view |
| --- | --- | --- |
| `catalog` | A full cube with the stone sprite on six faces, baked into a `PartCatalog`, through the catalog model with `block()` | The same model, posed by the game's stone item model |
| `stone` | The game's stone item quads, posed by `block()` | The game's stone item model |
| `plate` | Those quads projected onto a facade plate against the north face, 1/8 deep (N5), posed by `block()` | The same projected quads, posed by the game's stone item model |
| `writer` | The catalog cube written by `PlainWriter` into `ITEM` with `Affine3.translation(-0.5, -0.5, -0.5).then(affine(block(), view))`, in the GL state `RenderItem.renderItem` sets | The catalog model, posed by the game's stone item model |
| `tool` | The game's iron pickaxe item quads, posed by `tool()` | The game's iron pickaxe item model |

Every cell but the `orthlib` view of the `writer` row goes through
`ForgeHooksClient.handleCameraTransforms`, then `RenderItem.renderItem(stack,
model)`, with the left hand for the two left-hand views. The probe reads both
frames back, files them as captures and writes `item-probe.json` into the
session folder. That file holds the comparison per cell and the lit pixels on
the grid's borders. The probe sets no threshold, as the writer probe does.

Session `20261213-224005-5b1567` (kept), at 1280x720, with the final probe:

- No lit pixel lies on any border in either view, so each cell holds its own
  item only.
- The `catalog`, `stone`, `plate` and `tool` rows are identical in all 32
  cells: no pixel differs, and each cell lights the same count in both views.
  N7's poses, the left hand included, draw as the game's own.
- The `writer` row lights the same pixels in both views. 745 of them differ,
  in five cells (`GUI`, both third-person and both first-person views), each by
  one step in one channel. The `GROUND`, `FIXED` and `HEAD` cells are
  identical. The writer maps positions and normals itself and narrows a normal
  to bytes, while the game's path keeps the normal in float through the GL
  matrix, so the lit shade can round one step apart. The shapes, and so
  `affine`, agree.

Two earlier sessions are kept and superseded. `20261213-222423-f1b7e6`, of
the first probe, had three rows, and its `HEAD` cells overlapped the next row.
`20261213-223313-f8bc83`, of the second probe, drew stone in the `tool` row by a probe
error, fixed in the final probe.

## Not covered

- Whether the game's values equal CCL's `DEFAULT_BLOCK` and `DEFAULT_TOOL`. CCL's
  bodies may not be opened, so the equality is not known. GTCEuR step G6 draws
  its items in screens, in the hand and dropped against its own old captures,
  and any difference is GTCEuR's to judge.
- GTCEuR's own `ModelFactory` transforms, which are GTCEuR's and differ from the
  game's; they are not N7.
- Items in the hand and dropped in a world: GTCEuR step G6.
- The probe poses a model with `handleCameraTransforms` and draws it with
  `RenderItem.renderItem(stack, model)`. It does not register an item or draw
  through `renderItemIntoGUI`, the held-item renderer or a dropped item, which
  reach the same two calls through the item's registered model.
- A built-in item's particles in a running game: `BuiltInItemModelTest` drives
  the game's own particle code against a bare game instance, not a world.

## The ledger members N7 serves

The re-keyed ledger,
`o0-dispositions.json`, puts
N7 on eight members, all by the rule "`codechicken.lib.util.TransformUtils`". The
rule names exactly the members that serve N7, so the ledger is not edited and
the re-key tool's `STEPS` gains no N7.

| Member (paths under `gregtech/`) | What N7 offers |
| --- | --- |
| `client/renderer/handler/MetaTileEntityRenderer.getTransforms` | `ItemTransforms.block`, on the machine item's catalog model |
| `client/renderer/pipe/PipeRenderer.getTransforms` | The same, for pipe items |
| `client/renderer/handler/FacadeRenderer.getTransforms` | `block`, on the facade item's `BuiltInItemModel` |
| `client/renderer/handler/ToolbeltRenderer.getTransforms` | `tool`, on the toolbelt's `BuiltInItemModel` |
| The import blocks of the same four files | Follow their members (R-205) |

N7 gives each a part of its job; none is covered until GTCEuR's step G6 uses it
and that step's tests pass.

## Provenance

Written for OrthLib from the game's own classes and model files: the
deserializers, `ModelBlock`'s parent rule and Forge's perspective path were read
in the pinned jars' bytecode, and the tests read the game's own model files and
run its own methods. No CCL source or decompiled body was opened, and CCL's
constants were not compared. GTCEuR's members above were named from the ledger
and its `getTransforms` bodies read only for which CCL constant each returns.
