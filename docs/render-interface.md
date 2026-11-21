# Render interface

Version 1.0, designed 21 November 2026 and revised the same day by research P3-R2 (interface stability). A
renderer-agnostic interface through which a mod declares terrain layers and emissive geometry without owning a
render pass. A renderer that takes over the game's chunk system implements it as the *provider* and draws what is
declared. Wherever the provider is not meshing, OrthLib's *absence answers* make the game draw a declared layer's
geometry in the game layer it falls back to; with no provider, nothing glows. The consumer's code is the same either
way. The [acceptance profile](acceptance/r4-render-interface.md) registers its oracles.

GTCEu: Reloaded's bloom and emissive textures are the first consumer; Quadrature, which takes over the game's chunk
system in cubic worlds, is the first provider. The consumer keeps its effect policy (which blocks glow, its colors and
its settings); the provider owns every pass, framebuffer, program and GL call; OrthLib owns the contract and the
absence answers.

## Layers

| Package | Holds | Never holds |
| --- | --- | --- |
| `dev.orthlib.api.render` (core) | Keys, definitions, the interface version, capabilities, admission outcomes, the registry of declarations and its snapshots, and `RenderProvider` (what a provider implements) | Minecraft, Forge, GL or loader types |
| `dev.orthlib.client.render` (root) | `RenderInterface`, the Minecraft-typed entry; the provider's `ProviderHandle` and `ProviderScope`; `FrameView`; `EmissiveSource`; the client-tick retirement | Render passes, framebuffers, programs, GL calls or consumer policy |

## Version and capabilities

The interface has its own version, `InterfaceVersion(major, minor)`, separate from OrthLib's: this is 1.0, which
`RenderInterface.version()` answers. A provider states the version it was built against, written out rather than read
from OrthLib, and its capabilities (`DECLARED_LAYERS`, `EMISSIVE_CONTRIBUTIONS`, `BLOOM`); OrthLib refuses a provider
of another major version. Minor versions only add: a type, a method with a default, a capability. A mod depends on
the OrthLib release R it was built against with `required-after:orthlib@[R,)`. A mod newer than the provider is never
refused: what the provider lacks gets the absence answers. Consumers ask `RenderInterface.supports(capability)` and
never choose behavior by a provider's name or version.

Binary stability within major version 1, after the Java Language Specification's chapter 13:

- `RenderCapability` is a final class of constants, not an enum, so no consumer can switch over it exhaustively and
  meet a constant added in 1.x. A capability a consumer does not know is absent to it.
- `Blend`, `VertexLayout`, `Primitive`, `LayerRole` and `GameLayer` are enums. A constant added in 1.x comes under a
  capability, and OrthLib never hands a provider a value whose capability it did not state.
- The version and the limits are methods (`version()`, `maxLayers()`, `maxKinds()`, `maxContributions()`), not
  compile-time constants copied into callers.
- Records keep their components; no preview feature is used.
- `RenderProvider` holds only `info()`. A method added in 1.x is a default method that gives the absence answer.
- `Admission` has two outcomes, fixed for major version 1.

## Declared layers

A mod declares a layer once, on the client thread, from its initialization:

- `LayerDefinition(key, role, fallback, bloomKind)`: a namespaced key; a role, `PLAIN` or `EMISSIVE`; the game layer it
  falls back to (`SOLID`, `CUTOUT_MIPPED`, `CUTOUT` or `TRANSLUCENT`); and, for an emissive layer, the key of a bloom
  kind defined first.
- A membership predicate over block states: whether a state draws anything in the layer. It is called on any thread,
  concurrently, often on chunk-meshing threads; it is pure, fast and does not block, and may be cached per state by
  the provider until resources reload. It stays safe to call after its lease closes, because closing does not wait
  for calls in progress on other threads.

`declareLayer` answers `Admission.Admitted` with the `DeclaredLayer`, which is the handle and the lease (closing it
retires the declaration), or `Admission.Exhausted` when the limit of live layers is reached. Keys are unique among
live declarations.

**Which layer is current.** Currentness depends on the calling thread and on the provider scopes open on it, never on
the world: the same block code runs in the game's chunk rebuild, in the provider's meshing and in mods' own previews,
which set Forge's layer themselves. Code that emits geometry per layer asks OrthLib, not Forge:
`isCurrent(DeclaredLayer)` and `isCurrent(BlockRenderLayer)`. A model that returns every quad when Forge's layer is
null asks `currentDeclaredLayer()` first, since Forge's layer is null while a declared layer is meshed. Code that
answers the game's `Block.canRenderInLayer` for a declared layer's geometry asks `gameLayerFor(DeclaredLayer)`.

| Innermost scope on the calling thread | `isCurrent(declared)` | `isCurrent(game layer L)` | `gameLayerFor(declared)` | `currentDeclaredLayer()` |
| --- | --- | --- | --- | --- |
| None: the absence answers | Forge's current layer is its fallback | Forge's current layer is `L` | Its fallback | `null` |
| The provider's `providing()` | `false` | Forge's current layer is `L` | `null` | `null` |
| The provider's `meshing(layer)` | `true` for that layer only | `false` | `null` | That layer |

A retired layer is never current, has no game layer and is never the current declared layer. So outside the
provider's scopes the game meshes a declared layer's geometry in its fallback layer, with whatever else the block
draws there; inside them the provider meshes it on its own, and no game layer claims it.

## Bloom kinds

`BloomKindDefinition(key, strength, base, lowLimit, highLimit, radius)` names a group of emissive geometry whose glow
the provider computes together, with these parameters: a strength and a base brightness (both at least 0), the
brightness limits the glow is weighed between (0 to 1, low at most high), and a radius multiplier (above 0, at most
4). The provider owns the technique; the parameters carry a consumer's settings, not a method. `defineBloomKind`
answers the `BloomKind` handle and lease, or `Admission.Exhausted`. A kind cannot be retired while a live layer or
contribution uses it.

## Emissive contributions

`contribute(shape, kind, source)` registers geometry that is not terrain, such as a machine's beam or a particle, on
the client thread, and answers the `Contribution` lease or `Admission.Exhausted`:

- `ContributionShape(layout, primitive, blend)`: `POSITION_COLOR` or `POSITION_TEXTURE_COLOR` (the blocks atlas),
  `QUADS` or `TRIANGLES`, and `OPAQUE`, `ALPHA` (source alpha over the rest) or `ADDITIVE`.
- `EmissiveSource`: `valid()`, whether it still exists (a false answer retires it); `world()`, the world it belongs to,
  or `null` for none; `shouldDraw(FrameView)`; and `write(BufferBuilder, FrameView)`, which writes vertices into a
  buffer the provider has begun in the stated layout and primitive, with positions relative to the frame's camera. A
  source never begins, finishes or draws a buffer and makes no GL call.

The provider draws each live contribution through `writeContribution`, which skips a source that names a world other
than the frame's (a source with no world is drawn in any), then asks `shouldDraw` and calls `write`, into the scene
and into its kind's glow. Without a provider, contributions are admitted and never drawn. In both cases OrthLib
retires a contribution when its lease closes, when `valid()` answers false at a client tick, or when its world
unloads.

## Provider

A provider implements `RenderProvider`, which holds `info()` (name, version, capabilities). It registers on the client
thread by `RenderInterface.registerProvider`, before mod loading completes: in pre-initialization, initialization or
post-initialization. Exactly one registers. A second registration throws `IllegalStateException` naming both
providers, as does registration once the loader has reached `FMLLoadCompleteEvent`, and a provider of another major
version is refused with `IllegalArgumentException`; none of them changes anything. The provider stays registered, so
its handle never closes.

`registerProvider` returns the `ProviderHandle`, which only the provider holds:

- `providing()` opens a scope on the calling thread while the provider meshes the game's layers: no declared layer is
  current in its fallback there.
- `meshing(layer)` opens a scope while it meshes a declared layer: that layer alone is current, and Forge's layer is
  null until the scope closes, when it is restored. A meshing scope is a providing scope for its duration. A layer
  retired while the provider meshes it may still be meshed; it makes nothing current.
- `snapshot()` reads the declarations: immutable, layers and kinds in key order, contributions in registration
  order, with a generation that changes with every declaration or retirement.
- `writeContribution(contribution, buffer, frame)` draws a contribution inside OrthLib's exception boundary.

Scopes are thread-local, nest, and close in reverse order on the thread that opened them; the innermost decides.
Closing one out of order or on another thread throws `IllegalStateException` and changes nothing; closing one again
does nothing. The provider draws contributions on the client thread. It never closes a consumer's lease; it skips
what it cannot draw.

## Threads and failure

| Operation | Thread and overlap | Callbacks, blocking, cost | Visibility | Failure | After a lease closes |
| --- | --- | --- | --- | --- | --- |
| `declareLayer`, `defineBloomKind`, `contribute`, a lease's `close` | Client thread; never overlapping | Calls no consumer code; takes a short lock no reader takes; copies the live entries once (at most 4,160) | Publishes one new snapshot through one volatile reference | Wrong thread, a null, a live key, an unknown or retired kind: thrown before any change. A limit: `Admission.Exhausted`, nothing changed. Closing a kind still in use throws and changes nothing | A second `close` does nothing; a retired kind cannot be used |
| `registerProvider` | Client thread, before mod loading completes | Calls the provider's `info()` once | The provider is read through one volatile reference | Second provider, another major version, loading complete, wrong thread, a null: thrown before any change | The provider never unregisters |
| `isCurrent`, `gameLayerFor`, `currentDeclaredLayer` | Any thread, concurrently | Call nothing; constant time, no lock and no allocation, beyond the thread-local slot a thread takes on its first query | The calling thread's own scopes and Forge layer; a handle's liveness is volatile | A null: thrown | A retired layer answers `false` and `null` |
| `supports`, `provider`, `version`, the limits | Any thread, concurrently | `supports` and `provider` read the provider's `info()`; constant time | One volatile reference | A null: thrown | — |
| `providing`, `meshing` | Any thread; per thread | Constant time; `meshing` sets and restores Forge's layer on that thread | Thread-local: other threads never see a scope | Closing out of order or on another thread: thrown, nothing changed; a null layer: thrown | Meshing a retired layer makes nothing current |
| `snapshot` | Any thread, concurrently | Constant time | One volatile reference; a held snapshot stays whole | — | It lists entries that were live at its generation; their handles say whether they still are |
| `writeContribution` | Client thread | Calls the source's `world`, `shouldDraw` and `write`; the cost is the source's, its buffer bounded by the provider | — | Wrong thread or a null: thrown before the source is called. The source's exception: contained, reported once, that contribution retired; errors propagate | A retired contribution answers `false` and its source is not called |
| Membership predicates | Any thread, concurrently, as the provider or the game meshes | Pure, fast, non-blocking; may read the interface, never change it | — | An exception answers `false` where it is thrown and is reported once per layer; the layer stays live | Stays callable: closing does not wait for calls in progress |
| `EmissiveSource` methods | Client thread: `valid()` at OrthLib's client tick, the others as the provider draws | Fast, non-blocking; may read the interface and close their own lease | — | An exception: contained, reported once, that contribution retired | Not called once retired |

## Limits

At most 32 declared layers, 32 bloom kinds and 4,096 live contributions (`maxLayers()`, `maxKinds()`,
`maxContributions()`); a key is at most 128 characters. Reaching a limit answers `Admission.Exhausted` and changes
nothing; retired entries do not count. A contribution's buffer is bounded by the provider, which reports and skips a
source that writes more than it allows.

## Absence

Absence is a full implementation, not a missing one. With no provider, or on a thread outside the provider's scopes,
every operation answers with its usual result types: declarations, kinds and contributions are admitted, the
currentness queries give the absence answers, `supports` answers false, `provider()` is empty, and contributions are
retired as usual and never drawn. Nothing answers `null` or throws because a provider is absent.

## Not in version 1

Read access to frame resources (scene depth and color) and general work at named points in the frame wait for a
consumer that needs them: the first consumer's depth texture served only its own bloom pass, which the provider now
owns.

## Provenance

Original. The consumer's behavior was read from GTCEu: Reloaded's sources at commit
`8ca6b98c9a14531c4d49cb242ae28769766396c1` (files and hashes in the acceptance profile) as behavior reference only.
The registry follows OrthLib's own random-tick registry: immutable snapshots, identity-safe leases, namespaced keys.
The stability rules follow research P3-R2, which read the Java Language Specification's chapter 13 and tested them by
compiling and running on Temurin 25 and 26; refusing a second provider follows the behavior of Fabric's
`RendererAccess`, with no code taken from it.
