# Render interface

Version 1.2, not final until the first OrthLib release that names it. Version 1.0 was designed 21 November 2026, revised the same day by research P3-R2 (interface stability)
and amended the same day, before any release and within 1.0, so that contributions are drawn plainly wherever no
provider draws them. Version 1.1, of 13 December 2026, adds one query, `isMeshing()` (OrthLib step O4). Version 1.2 adds
[connection rules and block appearance](#connected-textures), and [layers by position](#layers-by-position).
A renderer-agnostic interface through which a mod declares terrain layers and emissive geometry without owning a
render pass. A renderer that takes over the game's chunk system implements it as the *provider* and draws what is
declared. Wherever the provider is not meshing, OrthLib's *absence answers* make the game draw a declared layer's
geometry in the game layer it falls back to, and in every frame in which the provider does not draw the emissive
contributions, OrthLib draws them plainly. With no provider, everything appears and nothing glows. The consumer's
code is the same either way. The [acceptance profile](acceptance/r4-render-interface.md) registers its oracles.

GTCEu: Reloaded's bloom and emissive textures are the first consumer; Quadrature, which takes over the game's chunk
system in cubic worlds, is the first provider. The consumer keeps its effect policy (which blocks glow, its colors and
its settings); the provider owns every pass, framebuffer and program; OrthLib owns the contract and the absence
answers, whose plain drawing of contributions goes through the game's own fixed-function drawing, with no pass,
framebuffer or program of its own.

## Layers

| Package | Holds | Never holds |
| --- | --- | --- |
| `dev.orthlib.api.render` (core) | Keys, definitions, the interface version, capabilities, admission outcomes, the registry of declarations and its snapshots, and `RenderProvider` (what a provider implements) | Minecraft, Forge, GL or loader types |
| `dev.orthlib.client.render` (root) | `RenderInterface`, the Minecraft-typed entry; the provider's `ProviderHandle` and `ProviderScope`; `FrameView`; `EmissiveSource`; the client-tick retirement; the absence drawing of contributions through the game's `Tessellator` and `GlStateManager` | Render passes, framebuffers, programs, GL state of its own or consumer policy |

## Version and capabilities

The interface has its own version, `InterfaceVersion(major, minor)`, separate from OrthLib's: this is 1.2, which
`RenderInterface.version()` answers. A provider states the version it was built against, written out rather than read
from OrthLib, and its capabilities (`DECLARED_LAYERS`, `EMISSIVE_CONTRIBUTIONS`, `BLOOM`,
`CONNECTED_TEXTURES`); OrthLib refuses a provider
of another major version. Minor versions only add: a type, a method with a default, a capability. A mod depends on
the OrthLib release R it was built against with `required-after:orthlib@[R,)`. A mod newer than the provider is never
refused: what the provider lacks gets the absence answers. Consumers ask `RenderInterface.supports(capability)` and
never choose behavior by a provider's name or version.

Binary stability within major version 1, after the Java Language Specification's chapter 13:

- `RenderCapability` is a final class of constants, not an enum, so no consumer can switch over it exhaustively and
  meet a constant added in 1.x. A capability a consumer does not know is absent to it.
- `Blend`, `VertexLayout`, `Primitive`, `LayerRole` and `GameLayer` are enums. A constant added in 1.x comes under a
  capability, and OrthLib never hands a provider a value whose capability it did not state.
- The version and the limits are methods (`version()`, `maxLayers()`, `maxKinds()`, `maxContributions()`,
  `maxConnectionRules()`), not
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
null asks `currentDeclaredLayer()` first, since Forge's layer is null while a declared layer is meshed, and then
`isMeshing()`: inside a meshing scope whose layer has been retired, `currentDeclaredLayer()` is `null` and nothing is
current, so such a model emits nothing. Code that
answers the game's `Block.canRenderInLayer` for a declared layer's geometry asks `gameLayerFor(DeclaredLayer)`.

| Innermost scope on the calling thread | `isCurrent(declared)` | `isCurrent(game layer L)` | `gameLayerFor(declared)` | `currentDeclaredLayer()` | `isMeshing()` |
| --- | --- | --- | --- | --- | --- |
| None: the absence answers | Forge's current layer is its fallback | Forge's current layer is `L` | Its fallback | `null` | `false` |
| The provider's `providing()` | `false` | Forge's current layer is `L` | `null` | `null` | `false` |
| The provider's `meshing(layer)` | `true` for that layer only | `false` | `null` | That layer, while it is live | `true`, live or retired |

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
and into its kind's glow, in the frames it marks with `drawingContributions()`. In every other frame, and in every
frame with no provider, OrthLib draws the contributions plainly at the end of the world pass, by the same rules,
without glow (see [Absence](#absence)). In all cases OrthLib retires a contribution when its lease closes, when
`valid()` answers false at a client tick, or when its world unloads.

## Connected textures

Added in version 1.2, which is not final until the first OrthLib release that names it. After that release, only
additions. A provider that states `CONNECTED_TEXTURES` draws connected textures and asks two things of mods:

- **A connection rule**, `ConnectionRule.joins(world, pos, state, other, otherState, face)`: whether the face of
  `pos` joins `other`. A mod declares it under a `RenderKey` with `declareConnectionRule`, on the client thread, at
  any time. A file that names a rule names that key. Rules are named apart from layers and bloom kinds. The answer is
  `Admission.Admitted` with a `DeclaredRule`, the handle and lease, or `Admission.Exhausted` at 256 live rules.
- **A block's appearance**, `BlockAppearance.appearance`, implemented by the `Block`: what it shows on a face, such
  as a cover or a facade. It lives on the common side (`dev.orthlib.minecraft.appearance`), so the block loads on a
  dedicated server, where OrthLib never calls it. Providers and rules ask through `BlockAppearance.shown`, never the
  method itself.

A block's appearance is half the job: it makes the neighbors join. For the block's own face to join too, the quad its
model draws there must carry the sprite of the block shown, cover the whole face of the cell and show the whole sprite.
The provider draws any other quad as the model made it, so that face keeps its own frame.

**The provider** reads `ProviderHandle.connectionRules()`: an immutable `RuleSnapshot` in key order, with a
generation. When the generation moves it remeshes loaded cubes, with no resource reload. An entry whose rule is not
live is unusable. For one face, in order:

1. Its own state is `shown(pos, face)`, with no querier.
2. The first usable entry whose `on` admits that state's block applies.
3. For each neighbor, `shown(other, face)` with querier `pos`, then the entry's `with`: the built-in test, or
   `rule.joins` with both shown states. The rule reads stored states from `world`.
4. `covered` comes from the mesher's cull test on the real blocks. Under `fold`, step 3 repeats for the covering
   block.

`appearance` receives the querier as `queryPos` and `queryState`: the asking block's position and the state that block
shows on the face. Its stored state can be read from `world` at `queryPos`. For the drawn block's own appearance there
is no asker, and both are `null`; they are always both `null` or both given.

**The contract for both callbacks:**

- They are called on any thread, concurrently. They are pure, fast and do not block. An answer may be cached within
  one cube build, never longer.
- `world` is the provider's snapshot, never a `World`. A rule reads it at `pos` and `other` only; an appearance at
  `pos` and `queryPos` only.
- `world.getTileEntity` returns the live object, or null, or one of another type. Read only one field that the mod
  publishes as a volatile reference to an immutable value.
- After a change, the mod calls `World.markBlockRangeForRenderUpdate(pos, pos)` on the client thread.
- A rule is one-sided. `pos` is always the block whose face is drawn, the reverse is never asked for that face, and
  no answer is reused swapped. For a seamless pair, make it symmetric.
- `other` is any of the 26 positions around `pos`. `face` is the side the drawn face looks out of, the same for every
  question of that face. A diagonal is asked only when both sides join; a rule must not rely on being asked.
- Appearance is one step, never chained. Where the shown state differs from the stored one, the block word reads 0.
- A rule that throws answers false. An appearance that throws or returns null answers the stored state. Each is
  reported once and stays live. Errors propagate.
- A closed rule may still be called by builds in progress.

Without a provider, or with one that lacks the capability, rules are admitted as usual and `supports` is false.
OrthLib calls neither callback, and a provider without the capability must not.

Not in this version: block-entity data captured into the snapshot; appearance for blocks a mod does not own; a block
word of the appearance's own; `rule` beside other `with` keys.

## Layers by position

Added in version 1.2. A block's answers by state (`canRenderInLayer`, and a declared layer's membership) name every
layer it may draw in anywhere. Where the state cannot say which of them it draws in at one position, the `Block` also
implements `LayersByPosition` (`dev.orthlib.minecraft.appearance`, common side). A provider then hands it a reused
`LayerSet` of the layers its state allows, and the block removes those it draws nothing in there. It can only remove.
No capability goes with it, since no mod decides anything by it.

A block that draws a marking in `CUTOUT` only where its tile entity says so:

```java
public class MarkedBlock extends Block implements LayersByPosition {
    public MarkedBlock() {
        super(Material.IRON);
    }

    @Override
    public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
        return layer == BlockRenderLayer.SOLID || layer == BlockRenderLayer.CUTOUT; // everywhere it may draw
    }

    @Override
    public void narrowLayers(IBlockAccess world, BlockPos pos, IBlockState state, LayerSet layers) {
        if (!marked(world, pos)) layers.remove(BlockRenderLayer.CUTOUT);
    }

    /** The block's quads ask this too, so they and the layers agree. */
    static boolean marked(IBlockAccess world, BlockPos pos) {
        // MarkedTile.marked is volatile.
        return world.getTileEntity(pos) instanceof MarkedTile tile && tile.marked;
    }
}
```

When the marking changes, the mod sets the field and then, on the client thread, calls
`World.markBlockRangeForRenderUpdate(pos, pos)`. Its model returns no `CUTOUT` quads where `marked` is false.

**Rules for implementers:**

1. Remove only layers you added to your own by-state answer; a wrapper, such as a connected-texture model, may draw in
   the others.
2. Use the same data and lookup as your quads. Publish a change first, then mark the block and the affected neighbors.
3. You may not be asked: the model must still return nothing in a layer it does not draw in.
4. A subclass that draws more by position overrides `narrowLayers`. An addon block without the interface works at
   today's cost.

**The contract:**

- It is called on any thread, concurrently. It is pure, fast and takes no lock.
- `world` is the provider's snapshot, never a `World`. `pos` may be mutable: do not keep it. `state` is the stored
  state, neither actual nor extended. A block whose quads are asked with a different state than its stored one (it
  overrides `getActualState`) must answer for the stored state or leave the interface out.
- `layers` is valid during the call only.
- No layer is being meshed at the time: do not ask for Forge's layer or `isCurrent`.

**The provider** asks only through `LayersByPosition.narrowed`, inside its own providing scope, so that a question
such as `gameLayerFor` answers as it does while the block is meshed. It passes the layers the state allows as a
`long`: bit `i` is the game layer of ordinal `i`, other mods' layers included, and bit `32 + i` is layer `i` of the
declared layers its `LayerSet` was made with. A new `LayerSet` is needed when those change, and each thread needs its
own. `narrowed` answers the layers that are left: all of them for a block without the interface, and for one that
throws, which is reported once for that block. Errors propagate.

A provider that does not ask, and the game's own chunk rebuild, draw by state as before.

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
  order, with a generation that changes with every declaration or retirement of a layer, kind or contribution.
- `connectionRules()` reads the declared [connection rules](#connected-textures).
- `writeContribution(contribution, buffer, frame)` draws a contribution inside OrthLib's exception boundary.
- `drawingContributions()` marks the frame as the provider's: the provider calls it in each frame in which it draws
  the live contributions itself, on the client thread, before the frame's world pass ends. OrthLib reads and clears
  the mark at the end of every world pass, so each pass decides afresh: a pass the provider has not marked, such as a
  frame of a world its own terrain does not draw, gets the absence drawing, and a mark made after a pass has ended
  counts for the next. Calling it again in the same pass changes nothing. A frame has one world pass, or two in the
  game's anaglyph mode, each marked on its own.

Scopes are thread-local, nest, and close in reverse order on the thread that opened them; the innermost decides.
Closing one out of order or on another thread throws `IllegalStateException` and changes nothing; closing one again
does nothing. The provider draws contributions on the client thread. It never closes a consumer's lease; it skips
what it cannot draw.

## Threads and failure

| Operation | Thread and overlap | Callbacks, blocking, cost | Visibility | Failure | After a lease closes |
| --- | --- | --- | --- | --- | --- |
| `declareLayer`, `defineBloomKind`, `contribute`, a lease's `close` | Client thread; never overlapping | Calls no consumer code; takes a short lock no reader takes; copies the live entries once (at most 4,160) | Publishes one new snapshot through one volatile reference | Wrong thread, a null, a live key, an unknown or retired kind: thrown before any change. A limit: `Admission.Exhausted`, nothing changed. Closing a kind still in use throws and changes nothing | A second `close` does nothing; a retired kind cannot be used |
| `declareConnectionRule`, a rule lease's `close` | Client thread; never overlapping | Calls no consumer code; takes a short lock no reader takes; copies at most 256 entries | Publishes one new rule snapshot through one volatile reference | Wrong thread, a null, a live key: thrown before any change. A limit: `Admission.Exhausted`, nothing changed | A second `close` does nothing; builds in progress may still call the rule |
| `connectionRules` | Any thread, concurrently | Constant time | One volatile reference; a held snapshot stays whole | — | Its handles say whether entries are still live |
| `ConnectionRule.joins`, `BlockAppearance.shown` | Any thread, concurrently, as the provider meshes | Pure, fast, non-blocking | An answer is cached within one cube build at most | An exception (or a null appearance) answers false (or the stored state), reported once per rule or block; errors propagate | A closed rule stays callable |
| `LayersByPosition.narrowed` | Any thread, concurrently, as the provider meshes; one thread for each `LayerSet` | Calls the block's `narrowLayers`: pure, fast, no lock. Nothing is allocated | The set is the caller's; the block reads what the mod published | An exception answers every allowed layer and is reported once per block; errors propagate | — |
| `registerProvider` | Client thread, before mod loading completes | Calls the provider's `info()` once | The provider is read through one volatile reference | Second provider, another major version, loading complete, wrong thread, a null: thrown before any change | The provider never unregisters |
| `isCurrent`, `gameLayerFor`, `currentDeclaredLayer`, `isMeshing` | Any thread, concurrently | Call nothing; constant time, no lock and no allocation, beyond the thread-local slot a thread takes on its first query | The calling thread's own scopes and Forge layer; a handle's liveness is volatile | A null: thrown | A retired layer answers `false` and `null` |
| `supports`, `provider`, `version`, the limits | Any thread, concurrently | `supports` and `provider` read the provider's `info()`; constant time | One volatile reference | A null: thrown | — |
| `providing`, `meshing` | Any thread; per thread | Constant time; `meshing` sets and restores Forge's layer on that thread | Thread-local: other threads never see a scope | Closing out of order or on another thread: thrown, nothing changed; a null layer: thrown | Meshing a retired layer makes nothing current |
| `snapshot` | Any thread, concurrently | Constant time | One volatile reference; a held snapshot stays whole | — | It lists entries that were live at its generation; their handles say whether they still are |
| `writeContribution` | Client thread | Calls the source's `world`, `shouldDraw` and `write`; the cost is the source's, its buffer bounded by the provider | — | Wrong thread or a null: thrown before the source is called. The source's exception: contained, reported once, that contribution retired; errors propagate | A retired contribution answers `false` and its source is not called |
| `drawingContributions` | Client thread, in each frame the provider draws the contributions, before the world pass ends | Calls nothing; constant time; idempotent within a pass | One flag, read and cleared on the client thread at the end of every world pass | Wrong thread: thrown, nothing changed | — |
| The absence drawing, at the end of each world pass the provider has not marked | Client thread, at Forge's `RenderWorldLastEvent`, before the event's other handlers | Calls each live contribution's `world`, `shouldDraw` and `write` at most once a pass, in registration order, and draws what each writes with one draw through the game's `Tessellator`; state through `GlStateManager`, put back after the pass; one `glGetInteger` in a pass that binds the blocks atlas | Reads one snapshot; a contribution retired during the pass is skipped | The source's exception: contained, reported once, that contribution retired and its vertices discarded; a source that leaves the buffer undrawable is retired the same way; errors propagate after the buffer is discarded and the state put back | A retired contribution is skipped and its source is not called |
| Membership predicates | Any thread, concurrently, as the provider or the game meshes | Pure, fast, non-blocking; may read the interface, never change it | — | An exception answers `false` where it is thrown and is reported once per layer; the layer stays live | Stays callable: closing does not wait for calls in progress |
| `EmissiveSource` methods | Client thread: `valid()` at OrthLib's client tick, the others as the provider or the absence drawing draws | Fast, non-blocking; may read the interface and close their own lease | — | An exception: contained, reported once, that contribution retired | Not called once retired |

## Limits

At most 32 declared layers, 32 bloom kinds and 4,096 live contributions (`maxLayers()`, `maxKinds()`,
`maxContributions()`), and 256 connection rules (`maxConnectionRules()`); a key is at most 128 characters. Reaching a limit answers `Admission.Exhausted` and changes
nothing; retired entries do not count. A contribution's buffer is bounded by the provider, which reports and skips a
source that writes more than it allows. The absence drawing writes each contribution into the game's own buffer,
which grows as it does for the game's drawing.

## Absence

Absence is a full implementation, not a missing one. With no provider, or on a thread outside the provider's scopes,
every operation answers with its usual result types: declarations, kinds and contributions are admitted, the
currentness queries give the absence answers, `supports` answers false, `provider()` is empty, and contributions are
retired as usual. Nothing answers `null` or throws because a provider is absent. Declared layers are drawn plainly
by the game in their fallback layer, and contributions are drawn plainly by OrthLib: everything appears, nothing
glows.

**The absence drawing.** At the end of each world pass the provider has not marked with `drawingContributions()`,
which is every pass with no provider, OrthLib draws the live contributions. It runs at Forge's `RenderWorldLastEvent`,
before the event's other handlers, on the client thread: the state there is the state the world pass leaves, which no
other handler has changed yet, and the contributions are part of the world, as a provider draws them within the world
pass, beneath what other handlers draw over it. Its frame is the client world, viewed from the render view
entity, with the camera at that entity's position interpolated at the event's partial tick. The world pass draws
terrain and entities relative to that same point, under a model-view that holds the camera's orientation, eye height
and view bobbing but no translation into the world, so a source's camera-relative positions land where the pass
draws. In registration order, each
contribution whose source names the client world or none and whose `shouldDraw` answers true is drawn: OrthLib
begins the game's `Tessellator` buffer in the contribution's layout and primitive, the source writes into it, and
OrthLib draws it with this state:

| Shape | State |
| --- | --- |
| `OPAQUE` | Blending off, depth writes on |
| `ALPHA` | Blending on, color factors source alpha and one minus source alpha, depth writes off |
| `ADDITIVE` | Blending on, color factors source alpha and one, depth writes off |
| `POSITION_TEXTURE_COLOR` | Texturing on, with the blocks atlas bound |
| `POSITION_COLOR` | Texturing off |
| Every shape | Standard lighting and the lightmap off, so vertex colors show full-bright |

Every change goes through the game's `GlStateManager`, and OrthLib reads no state but the texture binding. Where the
event is posted, the world pass leaves blending off with the color factors of `ALPHA` and the alpha factors one and
zero, depth writes on, standard lighting and the lightmap off, and the default texture unit active with texturing
on. OrthLib sets what each contribution needs and, after the pass's last contribution, puts each item it set back to
that state; it reads the binding once, with `glGetInteger`, before it first binds the atlas in a pass, and binds it
back. The alpha factors stay one and zero, and depth testing, culling, alpha testing, fog and shading stay as the
pass leaves them: culling on, the alpha test passing above 0.1, fog off, flat shading.

A source's exception is contained as in `writeContribution`: reported once, that contribution retired, the vertices
it wrote discarded, and the next contribution drawn. A source that leaves the buffer so that it cannot be drawn, for
instance by finishing it itself, is retired and reported the same way. Errors propagate, after the buffer is
discarded and the state put back.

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
`RendererAccess`, with no code taken from it. Forge documents no state for `RenderWorldLastEvent`; the state the
absence drawing relies on, and the camera it takes, were read from the game's `EntityRenderer.renderWorldPass`,
`orientCamera` and `RenderGlobal` in the pinned Cleanroom 0.7.14-alpha's classes and in Forge 14.23.5.2847's patch
to `EntityRenderer`.
