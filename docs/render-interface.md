# Render interface

Version 1, designed 21 November 2026. A renderer-agnostic interface through which a mod declares terrain
layers and emissive geometry without owning a render pass. A renderer that takes over the game's chunk
system implements it as the *provider* and draws what is declared; with no provider, OrthLib's *absence
answers* make the game draw a declared layer's geometry in the game layer it falls back to, and nothing
glows. The consumer's code is the same either way. The [acceptance profile](acceptance/r4-render-interface.md)
registers its oracles before implementation.

GTCEu: Reloaded's bloom and emissive textures are the first consumer; Quadrature, which takes over the
game's chunk system in cubic worlds, is the first provider. The consumer keeps its effect policy (which
blocks glow, its colors and its settings); the provider owns every pass, framebuffer, program and GL call;
OrthLib owns the contract and the absence answers.

## Layers

| Package | Holds | Never holds |
| --- | --- | --- |
| `dev.orthlib.api.render` (core) | Keys, definitions, the interface version, capabilities, the registry of declarations and its snapshots, `RenderProvider` (what a provider implements) and the provider slot | Minecraft, Forge, GL or loader types |
| `dev.orthlib.client.render` (root) | `RenderInterface`, the Minecraft-typed entry; `FrameView`; `EmissiveSource`; the meshing scope; the client-tick retirement | Render passes, framebuffers, programs, GL calls or consumer policy |

## Version and capabilities

The interface is versioned as `InterfaceVersion(major, minor)`; version 1 is `1.0`. A provider states the
version it implements and its capabilities (`DECLARED_LAYERS`, `EMISSIVE_CONTRIBUTIONS`, `BLOOM`). A
provider serves a consumer that needs the same major version and a minor version no greater than its own.
Minor versions only add: a type, a method with a default, a capability. Consumers ask
`RenderInterface.supports(capability)` and never choose behavior by a provider's name or version, and they
treat a capability they do not know as absent; nothing switches exhaustively over capabilities.

## Declared layers

A mod declares a layer once, on the client thread, from its initialization:

- `LayerDefinition(key, role, fallback, bloomKind)`: a namespaced key; a role, `PLAIN` or `EMISSIVE`; the
  game layer it falls back to (`SOLID`, `CUTOUT_MIPPED`, `CUTOUT` or `TRANSLUCENT`); and, for an emissive
  layer, the key of a bloom kind defined first.
- A membership predicate over block states: whether a state draws anything in the layer. It is called on
  any thread, often on chunk-meshing threads, must be pure and fast, and may be cached per state by the
  provider until resources reload.

The returned `DeclaredLayer` is the handle and the lease: closing it retires the declaration. Keys are
unique among live declarations.

**Which layer is current.** Code that emits geometry per layer asks OrthLib, not Forge:
`isCurrent(DeclaredLayer)` and `isCurrent(BlockRenderLayer)`. Code that answers the game's
`Block.canRenderInLayer` for a declared layer's geometry asks `gameLayerFor(DeclaredLayer)`.

| State | `isCurrent(declared)` | `isCurrent(game layer L)` | `gameLayerFor(declared)` |
| --- | --- | --- | --- |
| No provider, or a provider that does not draw declared layers in this world | Forge's current layer is the declared layer's fallback | Forge's current layer is `L` | Its fallback |
| A drawing provider, outside a declared layer's meshing scope | `false` | Forge's current layer is `L` | `null` |
| A drawing provider, inside that layer's meshing scope on this thread | `true` | `false` | `null` |

So without a provider the game meshes the declared layer's geometry in its fallback layer, with whatever
else the block draws there; with one, the provider meshes it on its own, and no game layer claims it.

## Bloom kinds

`BloomKindDefinition(key, strength, base, lowLimit, highLimit, radius)` names a group of emissive geometry
whose glow the provider computes together, with these parameters: a strength and a base brightness (both
at least 0), the brightness limits the glow is weighed between (0 to 1, low at most high), and a radius
multiplier (above 0, at most 4). The provider owns the technique; the parameters carry a consumer's
settings, not a method. `defineBloomKind` returns the `BloomKind` handle and lease.

## Emissive contributions

`contribute(shape, kind, source)` registers geometry that is not terrain, such as a machine's beam or a
particle, on the client thread:

- `ContributionShape(layout, primitive, blend)`: `POSITION_COLOR` or `POSITION_TEXTURE_COLOR` (the blocks
  atlas), `QUADS` or `TRIANGLES`, and `OPAQUE`, `ALPHA` (source alpha over the rest) or `ADDITIVE`.
- `EmissiveSource`: `valid()`, whether it still exists (a false answer retires it); `world()`, the world it
  belongs to, or `null` for none; `shouldDraw(FrameView)`; and `write(BufferBuilder, FrameView)`, which
  writes vertices into a buffer the provider has begun in the stated layout and primitive, with positions
  relative to the frame's camera. A source never begins, finishes or draws a buffer and makes no GL call.

The returned `Contribution` is the lease. A provider draws each live contribution whose world is the
current world and whose `shouldDraw` answers true, into the scene and into its kind's glow. Without a
provider, contributions are accepted and never drawn. In both cases OrthLib retires a contribution when its
lease closes, when `valid()` answers false at a client tick, or when its world unloads.

## Provider

A provider implements `RenderProvider`: `info()` (name, version, capabilities) and
`drawsDeclaredLayers()`, whether it meshes and draws declared layers in the current world, which may
change when the world does and is read from any thread. It registers once, on the client thread, by
`RenderInterface.registerProvider`; a second registration is refused with the first one's information,
and nothing else changes. Registration may come before or after declarations: the provider reads the
registry's snapshots (`declaredLayers()`, `bloomKinds()`, `contributions()`), each immutable and carrying a
generation that changes with every declaration or retirement.

While it meshes a declared layer, a provider holds `RenderInterface.meshing(DeclaredLayer)` open on that
thread and sets Forge's current layer to none, so code that reads Forge's layer directly emits nothing
for a game layer. It draws contributions on the client thread. It never closes a consumer's lease; it
skips what it cannot draw.

## Threads

| Operation | Thread |
| --- | --- |
| Declare, define, contribute, close a lease, register a provider | Client thread; any other thread is refused before anything changes |
| `isCurrent`, `gameLayerFor`, `supports`, `provider`, snapshots | Any thread |
| Membership predicates | Any thread, as the provider or the game meshes |
| `EmissiveSource` methods | Client thread, as the provider draws, and `valid()` at OrthLib's client tick |

## Limits

At most 32 declared layers, 32 bloom kinds and 4,096 live contributions; a key is at most 128 characters.
Admission refuses beyond them before any state changes. A contribution's buffer is bounded by the
provider, which reports and skips a source that writes more than it allows.

## Not in version 1

Read access to frame resources (scene depth and color) and general work at named points in the frame wait
for a consumer that needs them: the first consumer's depth texture served only its own bloom pass, which
the provider now owns.

## Provenance

Original. The consumer's behavior was read from GTCEu: Reloaded's sources at commit
`8ca6b98c9a14531c4d49cb242ae28769766396c1` (files and hashes in the acceptance profile) as behavior reference
only. The registry follows OrthLib's own random-tick registry: immutable snapshots, identity-safe leases,
namespaced keys.
