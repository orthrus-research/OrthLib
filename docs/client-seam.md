# Client presentation seam

OrthLib's first client service resolves approved presentation contracts against layered Minecraft resources. It contains no renderer, font engine, palette, theme selector, screen interception, input dispatcher, MUI integration or GTCEu gameplay code. The target is modern Java on mandatory Cleanroom; separate client class loading remains necessary even when legacy Forge compatibility is not a goal.

`VisualResourceService` owns its mutable registry privately. Consumers receive only immutable catalog snapshots and a client-thread registration lease: the `AutoCloseable` handle whose `close()` removes that registration. The service accepts a resource root such as `my_mod:presentation`, an approved theme set, a client-thread assertion, an exclusively owned image backend and a diagnostic sink. Roots produce `my_mod:presentation/themes/<theme>.json` and `my_mod:presentation/styles/<theme>.json`. No Signal namespace, approved font list or built-in palette is embedded in this service.

The caller creates the service from a physical-client bootstrap. Every public state operation asserts that thread, including reads, color lookup, diagnostics and lease closure. Code that needs shared/server-safe data should use the separate core contracts. Do not put a client service, Minecraft resource manager, MUI widget, or client callback type into a common entrypoint's fields or method signatures.

## Ownership and reload

Retain each registration lease for the provider lifetime. Registration and removal validate image invalidation before changing the registry, then invalidate bindings, styles, colors, layer counts and decoded-image state together. A failed preflight preserves the previous epoch (the counter each committed reload advances) and state and leaves lease closure retryable. Preflight runs once for a successful transaction. Closing an already closed lease is a no-op. Invalid registration preserves the registry and epoch. The constructor does not accept or expose an externally mutable registry that could bypass invalidation.

The image backend is an explicit host seam. `prepareInvalidation()` must leave ownership untouched if it throws and permit the immediately following invalidation if it succeeds. `invalidate()` must attempt all owned releases and detach stale entries even when one release fails. Runtime cleanup failure is reported after logical caches advance, so stale bindings cannot survive partial backend cleanup. `image()` returns a binding only; a consumer must use `valid()` and its rendering backend before replacing native drawing. OrthLib does not claim texture allocation, image decoding, GL cleanup or visual qualification from the fake backend tests.

`reloadListener()` returns an opt-in `ISelectiveResourceReloadListener`. It responds to `VanillaResourceType.TEXTURES`, the service's explicit `ResourceType.MANIFESTS`, or a full reload; it skips unrelated sound/language-only reloads. Both relevant categories invalidate the whole presentation epoch, including styles. Register the returned listener once for the resource-manager lifetime from a client-thread bootstrap. Registration can invoke the listener immediately, so backend readiness precedes registration. There is no automatic registration and no promised listener removal or service `close()` that pretends to unregister it. A short-lived consumer can instead forward calls to `reloading(manager)` from an existing long-lived host listener. It must forward relevant reloads even when manager identity is unchanged. Call `invalidate()` while the image backend context remains available when releasing a host-owned service.

Cleanroom 0.7.12-alpha source at `7b07a6d27c385a39b7d0c580bf35e4836a02813f` supplies the Forge-compatible [selective listener contract](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/forge/src/main/java/net/minecraftforge/client/resource/ISelectiveResourceReloadListener.java#L27-L45) and [vanilla categories](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/forge/src/main/java/net/minecraftforge/client/resource/VanillaResourceType.java#L31-L60). No Cleanroom-specific detachable resource subscription is assumed. One-resource stream helpers cannot replace `IResourceManager.getAllResources` because pack precedence is part of the contract.

## Layer semantics

Resource layers apply in manager order. An omitted image inherits; `null` removes its binding and asks the adapter to preserve native drawing. An omitted style inherits; `null` restores that token's shipped default. No manifest at all retains registered defaults: native `getAllResources` reports this through `FileNotFoundException`, unlike an empty fake layer list. This lookup-only exception is treated as no overlay. Missing streams after lookup and malformed manifests remain failures. Invalid image manifests reject the selected image binding set. Invalid style manifests restore shipped style defaults independently. Every returned resource is closed, including unread later layers after an earlier parse failure; independent close failures are preserved as suppressed exceptions. Parsed colors and manifests are cached only within the current epoch.

Diagnostics retain at most 64 unique kind/resource/theme/slot failures in an epoch and track a lifetime total. A diagnostic sink is a client-confined observer, not an extension callback for changing registry or backend state. Runtime exceptions from the sink are contained and counted separately, so a committed registration still returns its lease and cleanup can complete. Cleanup and diagnostic callbacks must not reenter the service. Resource lookup failures report their original cause; tests cover malformed layers, missing-resource classification, cleanup failure and bounded reporting.

## Future boundaries, grounded in consumers

The services and APIs are owned by OrthLib under `dev.orthlib.*` and `orthlib`.
Signal is a reference now and will depend on OrthLib after its separate rework.
The table describes future integration boundaries; implementing that Signal
rework or preserving its legacy API is outside OrthLib's current scope.

| Owner | Narrow responsibility |
| --- | --- |
| OrthLib core | Immutable visual module/slot/style contracts, validated JSON layering, atomic leased registry; no Minecraft client or optional-mod types. |
| OrthLib client backend | Resource-manager traversal, per-instance cache/epoch, client-thread ownership, image backend seam, opt-in selective reload callback. |
| Optional MUI adapter | Translate approved visual contracts to retained MUI drawables/color suppliers and native theme selection. MUI types stay in the separately packaged adapter; panels/layout remain consumer-owned. |
| Future CEu adapter | Admit exact CEu machine/cover UI contexts and map their approved slots/style roles. Leave machine values, synchronization, recipes and actions with CEu. |
| Signal after its separate rework | Built-in catalog, theme choices, faces, art, palettes, native owner allowlists, menu bootstrap, interception hooks, background/music/media and product behavior. |

Concrete source constraints support this split:

The selected adapter baseline is exact CleanroomMC MUI 3.1.6; see
[the version decision](mui-baseline.md). The source comparisons below preserve
their inspected revisions and do not establish a wider supported version range.

- Official GTCEu at `52c04cd7bf03e5749a653580c12ef5856cc12e31` declares [MUI 3.0.4](https://github.com/GregTechCEu/GregTech/blob/52c04cd7bf03e5749a653580c12ef5856cc12e31/dependencies.gradle#L40-L45); Signal's local `7f3783c19aeb548cc1a1b24c11102340db93cee8` target `targets/cleanroom-0.7.7/build.gradle:18-24` compiles against MUI 3.1.6. These are verified pins, not proof of interchangeable APIs. The first extraction has no MUI dependency.
- GTCEu already exposes a native theme integration using `IThemeApi`, with separate theme IDs and display/logo getters: [GTGuiTheme.java:117-136](https://github.com/GregTechCEu/GregTech/blob/52c04cd7bf03e5749a653580c12ef5856cc12e31/src/main/java/gregtech/api/mui/GTGuiTheme.java#L117-L136). A future adapter should use this existing seam where sufficient.
- GTCEu's [distinct, voiding and power controls](https://github.com/GregTechCEu/GregTech/blob/52c04cd7bf03e5749a653580c12ef5856cc12e31/src/main/java/gregtech/api/metatileentity/multiblock/ui/MultiblockUIFactory.java#L407-L468) bind native machine getters/setters through `BooleanSyncValue` and `IntSyncValue`. Moving that behavior into a presentation library would cross authority and synchronization boundaries.
- Signal's `client/ClientBootstrap.java:26-87` installs optional MUI/HEI support behind presence checks and also owns product configuration, event listeners, music, typography and screen adapters. That bootstrap is not extracted.
- Signal's `client/theme/mui/NativeMuiThemes.java:58-79,279-306` already uses MUI theme registration and screen/reload events. Its `MuiSizeLease.java:24-40,43-101` accounts for scheduled resize state and restores only still-owned dimensions. A generic setter/restorer in OrthLib core would lose those MUI-specific lifecycle facts.

The source paths in the last two bullets are relative to Signal's `targets/cleanroom-0.7.7/src/main/java/com/supersymmetry/susymenus/`, at the Signal revision above. Source extraction does not qualify a future Signal migration, MUI adapter, CEu adapter, dedicated-server launch or actual game renderer.

## Focused checks

The client tests use real Minecraft resource interfaces with controlled in-memory layers and a fake image backend. They exercise pack order, null behavior, style reset, custom resource roots, malformed layer rejection, all-attempt resource close, rejected preflight/lease retry, cache invalidation, thread rejection before effects, immutable catalog exposure, independent instances, and selective reload categories. Root build evidence records actual executed checks separately; no game client or GL context is needed for these tests.
