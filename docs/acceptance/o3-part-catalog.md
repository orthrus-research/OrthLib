# O3: a catalog of prepared parts and a model that selects them (piece N3)

Registered on 2026-12-13, before the code. OrthLib step O3 builds piece N3 of
the CodeChickenLib (CCL) move: a catalog of prepared quad lists, and a model
that selects them through a part selector by a key in the extended state (GTCEuR
Handbook at tag `edition-2026-12-22`, Chapter 33, "One drawing path: describe,
bake, select", "What OrthLib has, what the game has, and what is new" and "The
steps"; rulings R-205, R-207, R-211 and R-213). It follows
[O1](o1-orientations.md) and [O2](o2-light-floor.md). GTCEuR step G4 waits for
O1 to O3.

The Handbook's path has three steps. A look is a list of parts, each an OrthLib
mesh description (describe). At the model bake event the consumer adds every
part to a catalog once for each orientation it can take, as immutable lists of
the game's own `BakedQuad` (bake). The carrier block has render type `MODEL`,
puts its key in the extended state, and the model hands the key to a pure
selector that returns part numbers. The model then returns the cached lists,
with no world read, no tile call and no allocation (select).

## What the game does

Read in the bytecode of the pinned Cleanroom jar:

- `BlockRendererDispatcher.renderBlock` takes the actual state, asks
  `getModelForState` for the model, then asks the block for `getExtendedState`,
  and hands both to `BlockModelRenderer.renderModel`. The model is chosen by the
  plain state, and its quads are asked with the extended one.
- The dispatcher's constructor builds a `BlockFluidRenderer`, which reads
  `Minecraft.getMinecraft().getTextureMapBlocks()`. The dispatcher cannot be made
  without a game instance.
- `ExtendedBlockState`'s `getValue` reads an `ImmutableMap` of `Optional`s and
  throws for a property the state does not have. Reading the map itself does
  neither.
- Quadrature's mesher (`terrain/CubeMesher.java`, `terrain/QuadWalk.java` in
  Quadrature) sets Forge's layer for each claimed game layer and asks the
  dispatcher, or walks the model itself with the extended state. It meshes a
  declared layer inside OrthLib's `meshing` scope, with Forge's layer null.
  `distant/DistantMaterials.java` asks a model with a plain state and no layer.

## Decisions

The Handbook left three API choices open. The owner chose these on 2026-12-13,
each as proposed:

1. **The selector returns a selection of part numbers, and the model memoizes
   joins.** `PartSelection` is an immutable, ordered list of part numbers that
   the consumer interns, for example in a table by block word. A selection of
   one part returns the catalog's own lists. A selection of several parts is
   joined once and kept in a bounded cache keyed by the selection, so the steady
   state allocates nothing and the first sight of a selection allocates once.
   Past the bound (65,536 joins per model), a new selection is joined on each
   request and not kept. Rejected: one catalog entry pre-joined for every
   answer, since covers on six sides times kinds explode; and a join on every
   call, which allocates.
2. **The layer tag is on the part.** `MeshPart` is a `MeshDefinition` with a
   `PartLayer`: a game layer, or a declared layer named by its `RenderKey`. The
   catalog resolves each key to the live `DeclaredLayer` handle when it bakes.
   Rejected: a layer on `MeshMaterial`, beside the O2 floor, and a layer on each
   quad. A part is the unit the Handbook tags.
3. **The key is the consumer's unlisted property.** The model is built with the
   consumer's `IUnlistedProperty<K>` and a `PartSelector<K>`. The selector is
   pure and lives in core, with no game type. When the state is not extended,
   lacks the property or holds null (an item request, or a plain state as
   Quadrature's distant materials ask), the selector receives null and the
   consumer's policy answers. Rejected: a selector that takes the extended
   `IBlockState`, which would keep it out of core.

Smaller choices, OrthLib's own:

- **Which quads a request gets.** The model asks OrthLib's render interface
  which layer is current. Inside a provider's `meshing(layer)` scope it is that
  declared layer's quads. With Forge's layer set it is that game layer's quads,
  plus the quads of declared layers that fall back to it when they are current
  there (outside any provider scope). With no layer at all, as for items, the
  breaking overlay and plain previews, it is every quad, game layers first in
  the game's order and then declared layers. A layer with no quads answers the
  shared empty list (R-211: a kind returns nothing for a layer it draws nothing
  in). Within a layer, quads keep the selection's part order.
- **Baking is `MeshPlan`'s own.** The catalog bakes each quad with the same code
  as `MeshPlan`: unfloored quads in the game's `ITEM` format and floored quads in
  its `BLOCK` format, each the shared `DefaultVertexFormats` object itself. One
  part, and one list, may hold both.
- **Retirement.** A catalog belongs to one atlas generation, as a `MeshPlan`
  does. Closing it, on the owner's thread, retires it: every model over it
  answers empty lists from then on, on any thread, and it refuses new models. A
  reload bakes a new catalog and closes the old one.
- **The particle sprite** is passed to the model; the game's `IBakedModel` asks
  for it with no state.
- **No unfloored `ITEM` copy of floored quads** for item requests (option A2 of
  O2). Drawn as an item, a floored quad still has no normal. GTCEuR step G6
  decides whether machine items need the copy.
- No type or method mirrors CCL (R-205).

## API

| Type | Members |
| --- | --- |
| `api.mesh.PartLayer` (core) | Sealed: `Game(GameLayer)`, `Declared(RenderKey)`; `game(GameLayer)`, `declared(RenderKey)` |
| `api.mesh.MeshPart` (core) | Record `(MeshDefinition mesh, PartLayer layer)` |
| `api.mesh.PartSelection` (core) | `MAX_PARTS` (4,096), `of(int...)`, `none()`, `size()`, `part(int)`, value equality |
| `api.mesh.PartSelector<K>` (core) | `select(@Nullable K key)`, pure |
| `client.mesh.PartCatalog` (client) | `MAX_PARTS` (65,536), `MAX_JOINS` (65,536), `bake(List<MeshPart>, Object atlas, Map<String, TextureAtlasSprite>, Map<RenderKey, ? extends DeclaredLayer<?>>, Runnable ownerThreadCheck)`, `model(IUnlistedProperty<K>, PartSelector<K>, TextureAtlasSprite particle)`, `model(IUnlistedProperty<K>, PartSelector<K>, TextureAtlasSprite particle, ItemCameraTransforms transforms)` (added in O7), `isUsable(Object atlas)`, `partCount()`, `quadCount()`, `close()` |

## Tests

| Claim | Test | Oracle |
| --- | --- | --- |
| Selections are values; part numbers are kept in order; a negative part is refused | `PartSelectionTest` (core) | Record-style equality by hand |
| The same key gives the same lists, and a join is made once | `SelectingModelTest.selectionIsPureAndJoinsOnce` | List identity across requests, and a count of selector calls |
| Selection allocates nothing once warm | `SelectingModelTest.selectionAllocatesNothingOnceWarm` | The thread's allocated bytes over many requests, for single and joined selections, every face and every game layer: zero |
| Each layer gets its own quads; an empty layer gets the empty list; no layer gets all | `SelectingModelTest.eachLayerGetsItsOwnQuads` | The parts' quads by hand |
| A declared layer's quads: in its fallback outside a provider, alone inside `meshing`, never inside `providing`; a retired layer is not drawn | `SelectingModelLayerTest` | OrthLib's currentness table (`docs/render-interface.md`) |
| The declared-layer paths allocate nothing once warm: the joined fallback list and the `meshing` lookup | `SelectingModelLayerTest.theDeclaredLayerPathsAllocateNothingOnceWarm` | The thread's allocated bytes, with and without the model's requests, over the same scopes: equal |
| A plain state, a missing property and an item request reach the selector as null | `SelectingModelTest.noKeyReachesTheSelectorAsNull` | The selector's argument |
| One part holds floored and unfloored quads, in `BLOCK` and `ITEM` by identity, with `MeshPlan`'s bytes | `SelectingModelTest.oneListHoldsBothFormats` | A `MeshPlan` baked from the same description |
| The model runs through the game's dispatcher on a worker thread | `DispatcherWorkerTest.theGamesDispatcherDrawsTheSelectedParts` | The game's own `BlockRendererDispatcher.renderBlock`, on a thread that is not the test's, with Forge's layer set there, flat and smooth: the vertex count and the position and UV words, against each selected part baked alone by `MeshPlan`, from a hand table of key to parts and part to layer |
| A reload retires the old catalog | `DispatcherWorkerTest.aReloadRetiresTheOldCatalog` | A worker holding the old model draws nothing through the dispatcher after the old catalog closes; the new catalog draws; the old one refuses new models and the new atlas |

The dispatcher test builds the game's real `BlockRendererDispatcher` in a unit
test. Its constructor needs a game instance for the fluid renderer's sprites, so
the test makes a bare `Minecraft` with `Unsafe.allocateInstance`, as
`RenderFixture` already does for an entity, and gives it a texture map. The
model is looked up through a `BlockModelShapes` that answers the test's model in
place of the game's bake. The installed in-game harness is Windows-only today,
so no installed run is part of this step.

## Not covered

- What a rebuild costs per block, and the empty answers of R-211: CCL
  measurement 1.
- The check that Quadrature notes the quads of a `MODEL` carrier chosen by word,
  which belongs to Quadrature.
- Machine items: N7 (transforms) and GTCEuR step G6. **Closed in O7**
  (2026-12-13) for OrthLib's part: the three-argument model answered the
  identity pose, so an item drawn from it had none; a four-argument `model`
  takes the game's `ItemCameraTransforms` from `ItemTransforms` and answers
  them (`SelectingModelTest.anItemModelCarriesItsTransforms`,
  [O7](o7-item-transforms.md)). The items themselves are GTCEuR step G6.
- A declared layer retired while the provider is meshing it. The render
  interface makes nothing current then, and the model could not tell that scope
  from no layer at all, so it answered every quad into the retired layer's
  buffer. **Closed in O4** (2026-12-13): render interface 1.1 adds
  `RenderInterface.isMeshing()`, and the model answers nothing inside a meshing
  scope whose layer is retired
  (`SelectingModelLayerTest.aLayerRetiredWhileTheProviderMeshesItGetsNothing`,
  `theRetiredMeshingPathAllocatesNothingOnceWarm`; `CurrentnessTest`).
- A fallback layer where some, but not all, of the declared layers that fall
  back to it are live (one was retired during the catalog's generation). The
  model joins that request's list afresh, which allocates.

## The ledger members N3 serves

The re-keyed ledger,
`o0-dispositions.json`, puts
N3 on six members, all by the rule "CCL block or item dispatch hook". All six are
shifted at `b92829e02`, and the ledger is not edited: their dispositions already
carry N3.

| Member (paths under `gregtech/`) | Pieces | What N3 offers |
| --- | --- | --- |
| `client/renderer/handler/MetaTileEntityRenderer`, imports | N7, N3 | The machine block drawn by a selecting model, render type `MODEL`, in place of CCL's block render type |
| `client/renderer/handler/MetaTileEntityRenderer.preInit` | N3 | Removed outright (Chapter 33); the bake-event listener becomes a catalog bake |
| `client/renderer/pipe/PipeRenderer`, imports | N7, N3 | The same, for pipes drawn from the word (GTCEuR step G5) |
| `client/renderer/pipe/PipeRenderer.preInit` | N3 | Removed outright; a catalog bake |
| `client/renderer/handler/FacadeRenderer`, imports | N7, N3 | The facade's item and block model as a catalog model; clipping is N5 |
| `client/renderer/handler/ToolbeltRenderer`, imports | N7, N3 | An item model from the catalog where the toolbelt is static; its dynamic part stays on the game's item-stack renderer (GTCEuR step G6) |

N3 gives each a part of its job; none is covered until GTCEuR's step uses it and
that step's tests pass.

**`IMiner.PIPE_CUBOID`** is settled here: it goes to N4, not N3. The re-key left
it with no piece until O3 and O4 decided (re-key).
`MinerLogic.renderPipe` draws up to 256 segments below the miner, with a length
read from the tile, and a model selected by the state at one position cannot
draw outside its block by a length it does not know. The segment can be a
prepared part in a catalog, but drawing it is the plain writer's job (N4). O4
records it ([O4](o4-plain-writer.md)): library, consumer.

## Provenance

Written for OrthLib from the game's own classes and OrthLib's mesh plan. The
dispatcher's order of calls was read in the pinned jar's bytecode, and the tests
draw through the game's own dispatcher. No CCL source or decompiled body was
opened. GTCEuR's members above were read for the jobs they do, and no code of
theirs was copied.
