# Local MUI consumer constraints for OrthLib

Observed 23 October 2026, approximately 15:16 EDT. Read-only source/artifact audit;
no consumer changes, builds or client launches. This report establishes local
baselines, not the latest upstream MUI release or runtime compatibility with it.

## Pins and workspaces

| Consumer | Exact source / dependency evidence | Interpretation |
| --- | --- | --- |
| Signal 0.6.40 | Clean local commit `7f3783c19aeb548cc1a1b24c11102340db93cee8`; active source Signal's `targets/cleanroom-0.7.7`. [build.gradle:24](<signal-checkout>/targets/cleanroom-0.7.7/build.gradle:24) uses compile-only deobfuscated local `inputs/dependencies/api/modularui-3.1.6.jar`, overridable by `modularui_api_jar`. Live SHA-256: `4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54`; recorded identically in `evidence/runtime/quality040/build-latest.json:37–38`. | Exact historical API artifact available for comparison. Signal's quality040 evidence concerns its pinned older Cleanroom target and scoped native checks, not a newer OrthLib/MUI combination. |
| Official GTCEu reference | `<local GTCEu checkout>/GregTech`, clean `52c04cd7bf03e5749a653580c12ef5856cc12e31`. `dependencies.gradle:43` declares `api("com.cleanroommc:modularui:3.0.4") { transitive = false }`; `src/main/java/gregtech/GregTechMod.java:34` declares `required-after:modularui@[3.0.4,)`. | Compile baseline 3.0.4; loader minimum 3.0.4 with no upper bound. The open range is not evidence that every future release is compatible. |
| Current local GTCEu integration | `<local GTCEu checkout>/worktrees/integration`, HEAD `f05858afffd1b105421a538139720850510598f9`. Same dependency and loader declarations at the same paths/lines. Staged documentation/evidence changes exist; `git diff HEAD -- src dependencies.gradle build.gradle` is empty. | Use this newer HEAD for consumer source constraints. Earlier research's `46968f42...` snapshot is no longer the current integration. No new MUI version migration is inferred from its gameplay backports. |

Signal source paths below are relative to its active target's
`src/main/java/com/supersymmetry/susymenus/`. GTCEu paths are relative to the
integration worktree. Both repositories retain their existing dependency choices.

## Signal's consumed contracts

- **Public theme and image APIs:** `client/theme/mui/NativeMuiThemes.java:90–130`
  builds `UITexture` objects using measured image sizes/subregions/adaptable
  slices, constructs `ThemeBuilder`, assigns widget-specific JSON entries, and
  registers through `IThemeApi`. `:178–245` leases screen/panel theme overrides,
  restores only owned values, checks panel-manager disposal and preserves native
  resource-pack theme-mapping priority. `:279–311` reacts to native theme reload
  events. These are concrete consumers of MUI theme serialization and lifecycle,
  not merely a dependency declaration.
- **Deferred native layout:** `client/theme/mui/MuiSizeLease.java:24–63,70–101`
  relies on `requiresResize()`, current `Area` dimensions, `Widget.size()` and
  `scheduleResize()`. Pending resize is distinguished from a foreign ownership
  change; native rendering completes the layout. Keeping method signatures alone
  would not prove equivalent scheduling behavior.
- **Version-sensitive hooks:** `mixin/element/MuiPanelState.java:10–15` reads the
  private `ModularPanel.themeOverride` field. `MuiDrawableState.java:12–17` reads
  `IDrawable.DrawableWidget.drawable`. `MuiContextFont.java:13–20` requires exactly
  two returns from `MCHelper.getFontRenderer`; `MuiTextFont.java:13–18` requires
  exactly one return from `TextRenderer.getFontRenderer`.
- **Rich-text metrics:** `mixin/element/MuiRichTextWrap.java:17–32` shadows
  `RichTextCompiler.maxWidth` and wraps exactly three invocations of
  `FontRendererAccessor.invokeSizeStringToWidth` within `compileString`. This
  pairs measurement with Signal's font facade. A new MUI implementation can keep
  its public API while changing these instruction counts or splitting behavior.
- **Rendering hooks:** `MuiTexture.java:13–32` and
  `MuiAdaptableTexture.java:13–43` target exact `UITexture.draw/drawSubArea`,
  `AdaptableUITexture.drawStretched/drawTiled`, `GuiDraw` and texture-binding
  operation descriptors. Changes require an adapter audit, not relaxed injection
  counts or an assumption that the old adapter remains safe.

These are reference-design constraints for a later Signal rework. OrthLib owns
its API and need not preserve these existing Signal facades, hooks or IDs. Prefer
the selected MUI release's sufficient public APIs in a new integration; do not
port Signal's hooks wholesale only to claim continuity.

## GTCEu's consumed contracts

- `src/main/java/gregtech/api/mui/GTGuiTheme.java:121–150` resolves and registers
  themes through `IThemeApi`, uses `DrawableSerialization`, and rebuilds native
  theme JSON on `ReloadThemeEvent.Pre`. A shared presentation layer must respect
  these consumer-owned themes and their reload priority.
- `src/main/java/gregtech/api/metatileentity/MetaTileEntity.java:473–500,524–529`
  retains both its old `gregtech.api.gui.ModularUI` path and the newer
  `com.cleanroommc.modularui` path. `usesMui2()` selects which factory opens;
  `createScreen` returns `GregTechGuiScreen`, while `buildUI` accepts
  `PanelSyncManager` and `UISettings`. A Cleanroom MUI adapter does not therefore
  cover every GTCEu screen.
- `src/main/java/gregtech/api/mui/factory/MetaTileEntityGuiFactory.java:20–61`
  uses `AbstractUIFactory`, `IGuiHolder`, `GuiManager`, `PosGuiData` and native
  packet encoding. `api/mui/sync/GTFluidSyncHandler.java:20–35` subclasses
  `SyncHandler` and depends on native network/value semantics. Those behaviors
  belong to GTCEu/MUI and should not be replaced by OrthLib presentation code.
- `src/main/java/gregtech/common/mui/widget/GTTextFieldWidget.java:34–46,59–107`
  subclasses `BaseTextFieldWidget`, accesses protected handler/renderer state,
  overrides sync-handler admission, and drives text/tooltip updates. This is a
  tighter coupling than simple public theme use; source and native interaction
  regression are needed after a MUI upgrade.
- The integration's `tools/backport-native/CHECKPOINTS.md:55` preserves an actual
  earlier failure from mixing manual/automatic sync registration in
  `PanelSyncManager.putSyncValue`. That was a consumer bug subsequently repaired,
  not evidence of a MUI-version regression. It demonstrates why successful class
  linking alone does not prove correct native sync behavior.

## Defensible compatibility policy

Select and pin the exact current 1.12.2 MUI release independently using upstream
evidence. These local baselines do not justify holding new OrthLib development
to 3.0.4 or 3.1.6, and do not justify an untested open-ended compatibility claim.

Initially promise the selected exact MUI version only for OrthLib's explicitly
implemented integration surface, after compiling and testing that surface. Keep
MUI types and dependencies outside the data-only core. If no current OrthLib
feature requires MUI, the library's existing catalog/resource service does not
acquire a MUI dependency merely because future consumers use it.

Any broader supported range needs evidence across the promised endpoints:
symbol/API checks and builds, plus scoped native checks for theme priority,
reload with open panels, popup disposal, competing overrides, deferred resize,
paired text metrics/hit testing, and native client/server value synchronization.
An unchanged legacy Signal runtime is a separate compatibility target requiring
its exact hooks to apply; it is not a requirement for OrthLib's new APIs.

No Signal migration, GTCEu dependency update, unchanged-old-Signal support,
full-pack compatibility or new native MUI qualification is claimed by this audit.
