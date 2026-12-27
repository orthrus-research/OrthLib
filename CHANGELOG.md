# Changelog

## 0.7.1 (2026-12-26)

This section lists what OrthLib has gained since 0.6.0; there is no 0.7.0 release. A mod that needs any of it asks for
`[0.7.1,)`. Builds named 0.7.0-dev, 0.7.0-dev.1 and 0.7.1-dev can lack parts of it, and Cleanroom takes a 0.7.1-dev
build to meet that line too, so replace such a build with this release.

Render interface 1.2 ([connected textures](docs/render-interface.md#connected-textures)), final with this release:
- Connection rules: `RenderInterface.declareConnectionRule` and `maxConnectionRules()` (256), `ConnectionRule`,
  `ProviderHandle.connectionRules()`, and in the core `DeclaredRule` and `RuleSnapshot`.
- Block appearance: `BlockAppearance`, in `dev.orthlib.minecraft.appearance` on the common side, with the guarded
  resolver `BlockAppearance.shown`.
- [Layers by position](docs/render-interface.md#layers-by-position): a block that implements `LayersByPosition` removes
  from a `LayerSet` the layers it draws nothing in at one position. Providers ask through `LayersByPosition.narrowed`.
- `RenderCapability.CONNECTED_TEXTURES`. It only adds, so providers built against 1.0 and 1.1 are still admitted.

Environmental challenges:
- The contract of a new API, `dev.orthlib.api.challenge`, version 0.1, which may still change
  ([environmental challenges](docs/environmental-challenges.md)): challenge keys with `orthlib:air` and `orthlib:heat`,
  readings, covers, stages, the load arithmetic and a registry for sources and answers.
- Its game side, `dev.orthlib.minecraft.challenge`: other mods register sources and answers with `Challenges`, and OrthLib
  steps each player once a second, saves the loads with the player, applies effects, damage, messages and sounds, and
  tells the player's client. Without a source nothing happens to a player.
- A pack can let an item answer in `config/orthlib/challenge-answers.json`, which OrthLib now creates without entries.
  An entry names an item, an ore dictionary name or a potion effect, and an item can spend durability, itself, Forge
  Energy or a fluid.
- A player sees each challenge as a plain meter beside the hunger bar and as darker or redder screen edges, which the
  player can weaken or turn off behind OrthLib's new Config button (`config/orthlib/client.cfg`). A mod gives its
  challenge another look with `dev.orthlib.client.challenge.ChallengeLooks`, version 0.1, and reads the values from
  `Challenges.received()`.
- The sound of a stage just reached is played at once; it used to wait for the period of a lower stage's sound. The same stage's
  sound does not play again within 100 ticks when a load comes back to it.
- OrthLib now has language entries of its own, for the death messages of its two challenges and its settings.

Region storage:
- A new library in plain Java, `orthlib-storage` (`dev.orthlib.storage`), region storage format 1.1: the on-disk format
  Cubature uses for its worlds ([region storage format](docs/region-storage-format.md)). Cubature carries it in its own
  jar; it is not in the OrthLib mod jar.

Chunk updates:
- [Chunk updates](docs/chunk-updates.md), `dev.orthlib.minecraft.updates`, version 0.1, which may still change: a tile
  entity that implements `ChunkUpdating` marks its position with `ChunkUpdates.mark`, and OrthLib sends each player one
  packet at the end of the world tick with the updates of all of them. With Cubature the `orthlib-cubature` adapter is
  needed; without it `ChunkUpdates.serves` says no.

Build:
- Every jar is named `<name>-<version>.jar`, with `-sources` and `-mcp` (the jar that names Minecraft by development
  names) variants, and the separate mods have base names of their own: `orthlib-mui` and `orthlib-cubature` (they were
  `orthlib-<version>-mui*.jar` and `orthlib-<version>-cubature*.jar`). The fixtures are `orthlib-<name>-probe`.
- `./gradlew build` is the way to build and test; the README says how, and a public CI workflow runs it with the tool
  tests. The build runs under Gradle's configuration cache (`verifyMuiIdentity` and the generated constants no longer
  read project state when they run), and a task action no longer reads `Task.project`, which Gradle 10 rejects.
- The files CI keeps are the jars in each module's `build/libs`, picked by name (`orthlib-[0-9]*[!sp].jar`, `-mcp`,
  `-sources`); the copies under `build/publication` are gone except the POM. `set.pin` is committed again and names
  the public Set, so a plain clone builds with `./gradlew build`; `-Pset.dir=<clone of orthrus-set>` still overrides it.
- One version catalog (`gradle/libs.versions.toml`) holds the dependency versions, and the compiler settings are set
  once for every project.
- Two first builds at once no longer break the Set's clone, and a failed fetch names the URL and `-Pset.dir`. The clone runs
  through `providers.exec`, so a first build on a fresh Gradle user home passes under the configuration cache.
- The Cubature adapter is a declared artifact (`cubature-adapter`, the `cubature` check in `project.toml`, now part of the gate), built from
  the Cubature the Set names, so the Set no longer needs a held adapter built against an older Cubature.
- The build reads the project version when it configures, not inside task actions, which Gradle 10 rejects
  (`generateModConstants`, `processResources`, `publicationFiles`).
- The README's build instructions cover Linux and Windows. The Cubature integration doc names the Cubature input the
  build takes, the Set's Cubature line.

Fixed:
- `MeshQuad.cuboidFace` had U mirrored relative to the game on its north (MIN_Z) and east (MAX_X) faces: it gave
  U `x` on north and `z` on east, where the game's default face UVs give `1 - x` and `1 - z`, so a texture on those
  faces showed mirrored. Both faces now run U as the game does; positions, vertex order, winding, normals and V are
  unchanged, and the other four faces are unchanged. A consumer that reversed U on north and east faces to make up
  for this should stop doing so.

Geometry:
- A set of one shape with the identity map, as a block with one box gives, picks without the loop: it reads the
  shape's box from the set, not through the shape, its bounds and their points, in code every pick runs. The hits
  and refusals are the same to the bit. A set of several shapes carries one null reference more.

## 0.6.0 (2026-12-14)

This release adds the rendering and picking mechanism that consumers used to take from CodeChickenLib
([the decisions](docs/codechickenlib-replacement.md)): orientations, light floors, a part catalog, a plain writer,
plate projection, picking on the game's types and item camera transforms. Each piece has its acceptance profile
under `docs/acceptance`. The platform is unchanged: Java 26 (Temurin 26.0.2.1+1) and Cleanroom 0.7.14-alpha. Install
the one JAR `orthlib-0.6.0.jar`.

Geometry:
- Orientations ([O1](docs/acceptance/o1-orientations.md)): `Affine3` composes (`then`) and inverts (`inverse`), and
  `Affine3.coefficient` reads one coefficient without a copy. `Orientation` gives the 24 rotations of the block as
  exact, shared values. `Facings` converts between `BoxFace` and the game's `EnumFacing` and `Rotation`, on both
  sides.
- Picking costs less when its code is cold, as on a server click, and gives the same hits to the bit. A pick
  allocates no object per shape and finds the face once, for the nearest shape. `ShapeSet.of` copies its input
  once. A map that keeps the axes gives its normal without a square root, and `ShapeHit` checks such a normal
  without one. `ShapeSet.shapes()` builds its list on first request, and a miss is one shared `PickResult.Miss`.
- A server click's trace costs less again, with the same segments and hits to the bit. `GamePicking.traceBlock` and
  `traceView` find the player's eyes once, for both the segment's start and the point its reach is measured from,
  and a hit's point and face are read without a switch per axis.

Picking on the game's types, on both sides ([O6](docs/acceptance/o6-picking-adapter.md)):
- `GamePicking.trace` traces a `ShapeSet` for a block's `collisionRayTrace` and answers the game's
  `RayTraceResult`. The `ShapeHit` is in `hitInfo` and its index in `subHit`, and the facing comes straight from the
  hit's normal.
- `GamePicking` gives the player's reach under two separate rules: `crosshairReach` (the same hit on both sides)
  and `serverReach` (the server's raw attribute). It also traces a reach segment from the eyes.
- `GameBoxes` converts boxes and gives a `ShapeSet`'s collision boxes.

Mesh:
- `MeshQuad.oriented` turns a quad about the block centre and carries its cull face; `MeshQuad.turnedUvs` turns or
  mirrors the picture on a quad with a `UvTurn`.
- Light floors ([O2](docs/acceptance/o2-light-floor.md)): a `MeshMaterial` can carry a `LightFloor`, the least block
  and sky light its quads are drawn with; `LightFloor.full()` keeps a face bright in the dark. `MeshPlan` bakes a
  floored material's quads in the game's `BLOCK` format with the floor as their lightmap, and Forge's lighters keep
  the larger of it and the light they compute. Materials without a floor bake as before.
- `MeshPlan` bakes with the game's own `ITEM` and `BLOCK` format objects, not equal copies, so renderers that compare
  formats by identity take OrthLib's quads on their direct path.
- Part catalog ([O3](docs/acceptance/o3-part-catalog.md)): a look is a list of `MeshPart`s, each a mesh and the
  `PartLayer` it draws in. `PartCatalog` bakes them once for an atlas generation. Its models read a key from the
  extended state, ask a pure `PartSelector` for a `PartSelection` and answer the quads of the current layer. Once
  warm they allocate nothing. They answer nothing after the catalog is closed, nor inside a provider's meshing scope
  whose declared layer was retired.
- Plain writer ([O4](docs/acceptance/o4-plain-writer.md)): `PlainWriter.write` writes the game's baked quads, such as
  a catalog part's (`PartCatalog.quads`), into a buffer the host has begun. It takes an `Affine3`, a colour for
  tinted quads and a packed light, allocates nothing and makes no GL call. It reads quads in any format whose
  elements it can read: positions and a first UV in floats, and optionally colour, lightmap and normal. A missing
  colour is white, a missing lightmap no light floor, and a missing normal comes from the geometry. A tinted quad
  keeps its own alpha, as the game's block colours do.
- Plate projection ([O5](docs/acceptance/o5-plate-projection.md)): `PlateProjection.project` fits a block's own baked
  quads to a plate against one of its faces, keeping every other vertex word, for facades. Depth is clamped into the
  plate, and inner walls take new UVs and no tint.
- Item camera transforms ([O7](docs/acceptance/o7-item-transforms.md)): `ItemTransforms.read` reads the game's own
  transforms from its model files through a resource manager, resolving parents as the game does. It reads the
  standard `block` (`block/block`), `item` (`item/generated`) and `tool` (`item/handheld`) sets, or any plain model
  file. A `PartCatalog` model takes them in its four-argument form, and the game poses an item drawn from it by them.
  `ItemTransforms.current()` is the snapshot OrthLib reads at each model bake; `affine` gives one view as the
  `Affine3` the game applies, left-hand mirror included.
- `BuiltInItemModel` is the game's built-in model for an item that its item-stack renderer draws, with the particle
  sprite the game's own model leaves out, so the item's break particles show the item.

Rendering:
- Render interface 1.1: `RenderInterface.isMeshing()` answers whether the provider's meshing scope is the thread's
  innermost, whether or not its layer is still live. It only adds, so providers built against 1.0 are still admitted.

Changes for code written against 0.5.0:
- `MeshMaterial` has a fifth record component, `lightFloor`. The four-argument constructor remains and means no
  floor, but code that deconstructs the record with a pattern must name the new component.
- `Affine3` stores a negative zero coefficient as zero, so maps that act the same on every point compare equal.
- `MeshPlan`'s quads without a light floor carry `DefaultVertexFormats.ITEM` itself rather than an equal copy; their
  bytes are unchanged.

## 0.5.0 (2026-12-07)

The first release of OrthLib, a CleanroomMC-only library mod for Minecraft 1.12.2, published as
`cc.orthrus:orthlib`. It runs on Java 26 (Temurin 26.0.2.1+1) and Cleanroom 0.7.14-alpha. Install the one
JAR `orthlib-0.5.0.jar`: the core data library is inside it.

What it provides, each within the scope its qualification records (implementation status):

| Area | Contracts |
| --- | --- |
| Presentation | Immutable visual contracts, atomic leased registration, bounded decoding, guarded state changes and absolute-time animation sampling |
| Program resources | Shader programs and their bindings with replacement and retirement, on explicit host notification of context loss |
| Geometry | Local indexed picking (a pure API) and mesh execution with the shipped builder |
| Rendering | Rendering coverage for block, item, damage and cover views, and the render interface: emissive layers and contributions that a renderer providing it meshes and draws, and that are drawn plainly where none does ([render interface](docs/render-interface.md)) |
| World | An owner and domain seam for an optional provider, bounded observation of loaded content, ordered support queries and random-tick participation on the vanilla and Cubature owners |
| Integrations | An optional adapter for ModularUI 3.1.6, a separate JAR with no hooks of its own (`orthlib-0.5.0-mui.jar`) |
| Development | `orthlib-testkit` and `orthlib-mixinkit`, development libraries outside the runtime JARs, and a class-file audit tool |

Known limits:
- The render interface's installed evidence comes from a provider's own verification and from consumers that
  run with no provider installed.
- Multiplayer, long runs and other mods' Mixins in chunk ticking are outside the random-tick qualification.
- Stock Forge, other loaders, LWJGL 2 and earlier Java versions are unsupported.
