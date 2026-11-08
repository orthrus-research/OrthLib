# Optional MUI presentation integration

`dev.orthlib.integration.mui.MuiPresentation` translates an explicitly registered
OrthLib catalog into MUI drawables and native text-color suppliers. It targets
the exact external CleanroomMC ModularUI 3.1.6 baseline at
`f2aa7210f42ffae4458c6777f723a55546a772bc`, Cleanroom 0.7.14-alpha and pinned
Temurin 26.0.2.1+1, with production `--release 26`.
See [the dependency identity](mui-baseline.md).

The adapter sources are in `src/mui/java` and the separate `mui` artifact. The
root mod and exported core JAR do not contain them or MUI classes. A consumer of
this adapter supplies the supported external MUI runtime, the root OrthLib mod,
and the adapter artifact. The adapter has no mod entrypoint or automatic hooks;
construct it from the consumer's physical-client bootstrap after native services
are ready. No publishing repository is configured.

`build/libs/orthlib-0.5.0-dev-mui.jar` is the installable adapter, produced by
`reobfMuiJar` through the standard Cleanroom remapping pass. Install it beside
`orthlib-0.5.0-dev.jar` and the external supported MUI JAR. Development consumers
can compile against `orthlib-0.5.0-dev-mui-mcp.jar`, or deobfuscate the installable
artifact with their loader's normal dependency tooling. The development adapter
JAR is not a second runtime adapter to install beside the remapped one.

## Construct a host and panel

The following example belongs to a consumer mod. The example IDs, image,
catalog, native theme selection and screen lifecycle are consumer content. The
image must be a complete 176 by 166 PNG at the indicated resource location.

```java
// Called on the ready Minecraft client thread. Keep these host services longer
// than any individual panel. A production host can inject its existing guard.
Minecraft minecraft = Minecraft.getMinecraft();
Thread clientThread = Thread.currentThread();
Runnable requireClientThread = () -> {
    if (Thread.currentThread() != clientThread) {
        throw new IllegalStateException("Expected the client thread");
    }
};
Supplier<IResourceManager> managers = minecraft::getResourceManager;
ResourceFailures failures = new ResourceFailures(failure -> {
    // Record the bounded resource/theme/slot context using the consumer's logger.
});
MinecraftImages images = new MinecraftImages(managers, requireClientThread, failures);
VisualResourceService resources = new VisualResourceService(
    new ResourceLocation("example:presentation"), Set.of("dark"),
    requireClientThread, images, failures);

VisualModule module = new VisualModule("example:panels", "Example panels", "MUI 3.1.6",
    List.of(new VisualSlot("example:panel", "panel", null, 176, 166,
        List.of(new VisualSlot.Region("full", 0, 0, 176, 166)))),
    List.of(new StyleToken("example:label", StyleToken.Kind.COLOR)));
AutoCloseable providerLease = resources.register(module, Map.of("dark", Map.of(
    "example:panel", "example:textures/gui/panel.png",
    "example:label", "#E5E7EB")));

// The consumer owns the chosen theme. It can change this value between frames.
Supplier<String> selectedTheme = () -> "dark";
MuiPresentation presentation = new MuiPresentation(
    resources, managers, selectedTheme, requireClientThread);
ModularPanel panel = ModularPanel.defaultPanel("example_panel", 176, 166);
panel.background(presentation.image("example:panel", GuiTextures.MC_BACKGROUND));
panel.child(IKey.str("Example")
    .color(presentation.color("example:label", 0xFFE5E7EB))
    .asWidget().pos(8, 8));

// Optional: use a native theme that the consumer knows is already registered.
// A missing theme returns false and leaves this panel's selection untouched.
presentation.selectTheme(panel, "example.native_theme");
```

Relevant imports are the OrthLib presentation API and client service classes,
`dev.orthlib.integration.mui.MuiPresentation`, MUI's `IKey`, `GuiTextures` and
`ModularPanel`, Minecraft's resource classes, and ordinary JDK collections and
suppliers. Retain `providerLease` for the provider lifetime and `presentation`
for this screen's lifetime. The consumer continues to open, close and resize its
native panel using MUI's public lifecycle.

For an atlas region, use a matching name from the registered slot:

```java
IDrawable background = presentation.region(
    "example:panel", "full", GuiTextures.MC_BACKGROUND);
```

The adapter admits only the exact measured named rectangle. A full-image request
must also satisfy the slot's region contract: listing a cropped region does not
implicitly authorize the entire atlas. A missing slot, missing region, rejected
image or explicit manifest `null` invokes the supplied fallback with the same
native draw arguments. The adapter does not synthesize a replacement screen or
change the panel's size. `resolveImage` and `resolveRegion` expose immutable
measured binding data for inspection without drawing.

## Reload and resource ownership

Connect the service to one existing host listener or register its selective
listener once for the resource-manager lifetime:

```java
// This direct registration makes resources a resource-manager-lifetime service.
((IReloadableResourceManager) minecraft.getResourceManager())
    .registerReloadListener(resources.reloadListener());
```

Construct the backend, registry and service before registration: native
registration can invoke the listener immediately. The native API has no listener
removal handle. Do not register a new permanent listener for every opened panel.
If services are replaceable, register one long-lived consumer listener that
forwards relevant callbacks to its current service; clear or replace that
delegate on the client thread before releasing the old service. Forward texture,
manifest and full reloads, including when the manager object is unchanged. The
host may delegate the filtering to the current service's `reloadListener()`.

Retained drawables resolve the current catalog and selected theme when used.
Their immutable MUI texture description is reused when its binding is unchanged.
Retained color suppliers likewise read the current service generation; no label
or panel reconstruction is needed for an accepted image/color override. A new
manager identity is synchronized before lookup, including a color-only lookup.
Changing native MUI theme selection remains an explicit consumer operation via
`selectTheme`; it is independent of OrthLib's resource theme ID.

`MinecraftImages` owns bounded validation results. It checks bounded PNG input,
complete decoding and exact slot dimensions before a binding can replace native
drawing. Its invalidation clears those results. Minecraft's texture manager owns
the actual resource texture, upload and texture reload; neither backend nor
adapter allocates or deletes a borrowed native texture. A manifest-only reload
can switch resource locations, but editing the pixel content of an already
loaded texture at the same location requires the native texture reload as well.

On ordinary screen closure, call `presentation.close()` on the client thread.
It releases its host/service references and disables retained bindings. Existing
drawables then use their provided fallback, and existing color suppliers return
the supplied fallback color. It does not close the panel, dispose the host
service, unregister the provider or remove a native listener. Repeated closure
is harmless, and a wrong-thread closure rejects before state changes.

Use the consumer's screen-lifetime callback for that release. In the pinned MUI
version, `ModularScreen.onClose` and a panel's `onCloseAction` have different
timing; a panel callback alone does not establish screen-lifetime cleanup.
A one-visit screen can close its bridge in `ModularScreen.onClose`; a new visit
constructs a fresh bridge. Consumers that suspend/reopen screens own that policy.
MUI also retains wrapper bookkeeping on main-menu transitions. The isolated
fixture's scoped host workaround and its limits are documented in
[native validation](consumer-infrastructure-validation.md); the adapter does not
clear foreign stacks or install screen hooks.

When a provider is removed, close its retained registration lease while its
service and backend are still usable. This removes that provider and invalidates
its bindings; old drawables then use native fallback. For complete host teardown:
detach any replaceable listener delegate, close screen bridges and provider
leases, then call `resources.invalidate()` while the backend context remains
available. A service registered directly for the manager lifetime should remain
valid until that manager is retired. Shared services can have other providers;
closing one screen must not invalidate their lifetime.

## Public API and verification boundary

This adapter was independently authored against MUI's public
[`IDrawable`](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/api/drawable/IDrawable.java),
[`UITexture`](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/drawable/UITexture.java),
[`TextWidget`](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/widgets/TextWidget.java),
[`IThemeApi`](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/api/IThemeApi.java)
and [`ModularPanel`](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/screen/ModularPanel.java)
contracts. It copies no upstream implementation and uses no Mixin or private
field access. Text remains on MUI's native paired metrics/rendering path.

`muiTest` exercises retained binding/color reloads, manager replacement, measured
regions, malformed and null overrides, native fallback, provider removal,
bridge closure and thread ordering using fake resources and a recording drawable
factory. It executes no GL drawing or Minecraft client; its results remain
separate from installed runtime qualification.

The frozen 0.5.0-dev candidate passed [A1 installed qualification](acceptance/a1-mui.md)
on the pinned Java 26 target. The presence run exercises the actual adapter and
native resource/texture manager through open-panel manifest and texture reload,
fallback, resize, repeated close/reopen and borrowed-texture preservation. Its
48 assertions include exact RGB framebuffer checks and eight captures. The
separate absence run passes five checks with neither MUI nor the adapter present.
Both use the actual SRG artifacts through the installed Foundation bootstrap.

See [capability validation](capabilities-validation.md) for exact artifact and
source identities, and the [installed harness](../verification/installed_mui/README.md)
for reproduction. Captures and synthetic lifecycle calls do not establish
physical input, human visual acceptance, multiplayer/machine synchronization,
consumer migration or full-pack compatibility. Historical Java 25/userdev
receipts remain specific to their earlier artifacts.
