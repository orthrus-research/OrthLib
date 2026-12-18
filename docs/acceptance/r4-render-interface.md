# R4 render interface acceptance profile

Registered before implementation, 21 November 2026, and amended the same day, before the implementation was
committed, with the design changes of research P3-R2: currentness by thread and provider scope, the provider's
handle, exactly one provider, typed limits and binary stability. Amended again the same day, after the implementation
was committed and before any release, by the decision that contributions are drawn plainly, without glow, wherever
no provider draws them, so that a consumer's reactor ring and particles still appear without a provider: the
provider marks the frames in which it draws them, and OrthLib draws every other frame's. Oracles 10 to 12 are
revised and oracle 13 is added; the interface stays version 1.0. The registered text and the first amendment are in
this file's history. Platform: `verification/platform.json`; ordinary Java 26 bytecode, no preview flags. Design:
[render interface](../render-interface.md), version 1.0.

## Consumer obligations

Read-only consumer reference: GTCEu: Reloaded commit `8ca6b98c9a14531c4d49cb242ae28769766396c1`, the
commit Riven pins. Source is behavior reference only; the implementation is independently authored. The
consumer's migration is separate (Quadrature's plan, work order P3-B3).

| File | SHA-256 |
| --- | --- |
| `gregtech/client/utils/BloomEffectUtil.java` | `e3d65900f7c24cab486066a77eec2c71c88a08834a47a65999c22a02a622c381` |
| `gregtech/client/utils/IBloomEffect.java` | `1929b6f30b95c94ce531040078564b9cd0a5abe58b299e3f06fcdb551619493d` |
| `gregtech/client/renderer/IRenderSetup.java` | `3702a0aacd2efdf6707ce3d81bd17a79d9412ecaf8865a13a87312e97bb8b15f` |
| `gregtech/client/utils/EffectRenderContext.java` | `e80349ce2a68a25518a3a4dd9d5193d8eb5535728687ccc9ead2b7410d109a53` |
| `gregtech/mixins/minecraft/BlockRenderLayerMixin.java` | `1c67028e34139d068a0058640cde6078e396ca85a0b513f5ff881c472a467bad` |
| `gregtech/mixins/minecraft/EntityRendererMixin.java` | `15f3e04bba1fe472c559db6108241a89518dd2f52186ef7698694d1f1117699d` |
| `gregtech/client/renderer/handler/MetaTileEntityRenderer.java` | `967d688f19b39aeb2e43c0b11a1c70f660111f7365ad710c69c7825e9e4c69d1` |
| `gregtech/common/metatileentities/multi/electric/MetaTileEntityFusionReactor.java` | `e5e9b12bdcef7a46e88a791df8522065a4071c0c97a353dbd26ce68c67b79939` |
| `gregtech/client/particle/GTOverheatParticle.java` | `aa29d9f29818007f19090154def1e9acfe70af31f3b329bb01cf0d0fe4090e20` |

Required workflows: declare an emissive layer that falls back to cutout and state its blocks; emit a block's
emissive quads only while that layer is current and its other quads only while their game layer is, with models that
return every quad for a null Forge layer asking for the current declared layer first; define the consumer's bloom
kinds (its main, fusion and heat-effect settings); submit a reactor ring as untextured opaque quads and heat particles
as untextured alpha-blended quads, each with its validity and world; and do all of this with no provider installed,
where the game draws the emissive quads in cutout, OrthLib draws the ring and the particles plainly, and nothing
glows.

## Registered semantic oracles

1. Wrong thread rejects before any registry, snapshot or lease change. Misuse (a null, an invalid key, a key already
   live, a bloom kind not defined, a definition outside its ranges) rejects before any change.
2. Admission beyond a limit answers `Admission.Exhausted` and changes nothing; retired entries do not count against
   it.
3. Every registration publishes one new immutable snapshot with a new generation; a reader holding an older snapshot
   keeps it whole. Snapshots list layers and kinds in key order, so registration order never changes them, and
   contributions in registration order.
4. A lease's close removes exactly its own entry, by identity, and publishes a new snapshot; closing twice does
   nothing; closing on the wrong thread rejects and leaves the entry live.
5. A key retired by its lease may be declared again; the new handle is distinct from the old one, and the old handle
   answers `isCurrent` false in every state.
6. Exactly one provider: a second registration throws `IllegalStateException` naming both and changes nothing, as do
   registration once mod loading has completed and, with `IllegalArgumentException`, a provider of another major
   version. The provider stays registered.
7. `isCurrent`, `gameLayerFor` and `currentDeclaredLayer` answer as the design's table states for each innermost scope
   (none, `providing`, `meshing`), on any thread, in constant time with no allocation; a scope opened on one thread is
   invisible to another, and a registered provider changes nothing on a thread without its scopes.
8. Provider scopes restore the thread's previous state, and `meshing` Forge's layer, on normal and exceptional exit;
   they nest and close in reverse order on their own thread, and closing out of order or on another thread throws and
   changes nothing.
9. `supports` answers false for every capability with no provider, and the provider's set with one.
10. A contribution is retired at the client tick after its `valid()` answers false, when its world unloads, or when its
    lease closes, with a provider or without; a retired contribution is not drawn again.
11. `valid()`, `world()`, `shouldDraw` and `write` exceptions are caught at the boundary, whether the provider or
    OrthLib draws, reported once per contribution, and retire that contribution only. A membership exception answers
    false and is reported once per layer.
12. Absence is a full implementation: with no provider every operation answers with its usual result types, never a
    `null` or an exception because the provider is absent, and the contributions are drawn plainly as oracle 13
    states.
13. At the end of each world pass (Forge's `RenderWorldLastEvent`, before its other handlers), unless the provider
    marked that pass with `drawingContributions()`, OrthLib draws every live contribution whose world is the client
    world or none and whose `shouldDraw` answers true, in registration order, into the game's `Tessellator` buffer
    begun in its layout and primitive. `OPAQUE` draws with blending off and depth writes on; `ALPHA` with source alpha
    and one minus source alpha, `ADDITIVE` with source alpha and one, both without depth writes;
    `POSITION_TEXTURE_COLOR` with the blocks atlas and `POSITION_COLOR` untextured; all with lighting and the lightmap
    off. State changes go through `GlStateManager` and are put back after the pass, an error included. The mark is
    made on the client thread only, is idempotent within a pass, and clears at the end of every pass, so a registered
    provider that does not mark a pass leaves it to OrthLib. A throwing source, or one that leaves the buffer so that
    it cannot be drawn, is reported once and retired, its vertices discarded; errors propagate.

## Limits and evidence

Limits as the design states. Unit tests in core cover the registry, keys, definitions, versions,
snapshots, leases, limits and the provider rules with zero exceptions to the oracles; root tests cover the
currentness table with an injected Forge layer, the provider scopes, registration, the thread checks, membership
containment, absence, the absence drawing through a recorded fake of the game's drawing, and contribution retirement
with a fake world and ticks. Installed evidence comes from the provider's verification (Quadrature P3-V1) and from
the consumer running with no provider installed, which must show its emissive textures drawn full-bright in cutout,
its reactor ring and heat particles drawn plainly, and no glow.

## Result (21 November 2026)

Unit evidence, for the amended profile. On Temurin 26.0.2.1+1 a forced aggregate build
(`gradlew.bat build --rerun-tasks`) passed with every test run: core 328, 38 of them in `dev.orthlib.api.render`; root
142, 68 of them in `dev.orthlib.client.render`; MUI 9, testkit 11, mixinkit 10. `rootBuild` passed. The first
implementation's run, with root 126 and 52 of them in `dev.orthlib.client.render`, covered oracles 1 to 12 as first
amended.

| Oracle | Covered by |
| --- | --- |
| 1 | `RenderRegistryTest` (thread, nulls, live keys, kind references), `RenderDefinitionsTest` (keys and ranges), `RenderInterfaceThreadTest`, `ProviderRegistrationTest` |
| 2 | `RenderRegistryTest` (each limit, retired entries), `AbsenceTest` (through `RenderInterface`) |
| 3 | `RenderRegistryTest` (generations, held snapshots, key and registration order, snapshot invariants), `ProviderRegistrationTest` |
| 4 | `RenderRegistryTest`, `RenderInterfaceThreadTest` |
| 5 | `RenderRegistryTest`, `CurrentnessTest` (the old handle in every scope) |
| 6 | `RenderRegistryTest`, `ProviderRegistrationTest` (second provider, major version, loading complete) |
| 7 | `CurrentnessTest` (each innermost scope, any thread, invisibility to other threads, a provider without scopes, no allocation over six million queries) |
| 8 | `ProviderScopeTest`, `CurrentnessTest` |
| 9 | `ProviderRegistrationTest`, `AbsenceTest` |
| 10 | `RetirementTest` (with a provider and without, drawn until retired), `AbsenceTest`, `AbsenceDrawingTest` (retired before and during a pass) |
| 11 | `ContributionWriteTest`, `AbsenceDrawingTest`, `RetirementTest`, `MembershipTest` |
| 12 | `AbsenceTest` (the consumer's workflow, its ring and particles drawn plainly), `ProviderRegistrationTest` |
| 13 | `AbsenceDrawingTest` (no provider, a provider that does not mark, a marked frame and the next, marking twice, a mark in a frame with nothing to draw, marks and pass ends off the client thread, worlds, `shouldDraw`, no frame, each failure and an error with the buffer discarded and the state put back, all twelve shapes' states in registration order), through a recorded fake of the game's drawing |

Installed evidence is open: the provider's verification and the consumer running with no provider installed.
