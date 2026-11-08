# ModularUI baseline for OrthLib

**Use the exact official CleanroomMC ModularUI 3.1.6 for Minecraft 1.12.2 as the
external dependency of OrthLib's MUI integration.** OrthLib and its adapters use
the pinned Java 26/Cleanroom target in `verification/platform.json`. The data-only
core stays independent of MUI.

A1 installed presence and absence qualification passed for the frozen
**0.5.0-dev** candidate on 6 November 2026, using Temurin 26.0.2.1+1 and Cleanroom
0.7.14-alpha. See [the current integration](mui-integration.md),
[A1 acceptance](acceptance/a1-mui.md) and [capability validation](capabilities-validation.md).
The original Java 25 compile investigation and 0.3.0-dev
[infrastructure validation](consumer-infrastructure-validation.md) below remain
historical evidence for their own artifacts; they do not define a supported lane.

## Exact baseline

| Item | Selection |
| --- | --- |
| Published release | [v3.1.6](https://github.com/CleanroomMC/ModularUI/releases/tag/v3.1.6), published 15 April 2026; latest official release verified 23 October 2026 |
| Source | [f2aa7210f42ffae4458c6777f723a55546a772bc](https://github.com/CleanroomMC/ModularUI/tree/f2aa7210f42ffae4458c6777f723a55546a772bc), also the inspected upstream master |
| Maven coordinate | `com.cleanroommc:modularui:3.1.6`, resolved from `https://maven.cleanroommc.com` |
| Runtime JAR SHA-256 | `4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54` |
| Published development JAR SHA-256 | `d9cb400fa2e57ae527adbb91180549f756cc3bcf3d23dcc51064cb1d8d3c5398` |
| Current OrthLib toolchain | Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha, CleanroomGradle 0.23.0, Gradle 9.8.1 |
| Historical compile-probe toolchain | Java 25, Cleanroom 0.7.12-alpha, CleanroomGradle 0.22.1, Gradle 9.8.1; retained evidence only |

CleanroomGradle selects and deobfuscates the development artifact. Its resulting
compile JAR is distinct from the installable runtime JAR; the actual resolved
file name and hash for the original investigation are in
[the historical compile record](../evidence/mui-compile-probe.json).

Resolve MUI non-transitively for this bounded integration. Its published POM
also lists upstream development integrations that are not all required mods.
Cleanroom supplies MixinBooter compatibility meeting MUI's declared minimum 8;
the installed A1 fixture uses the loader-supplied implementation. The original
inspection recorded [compatibility 11.8](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/builtin/mixinbooter/src/main/java/zone/rong/mixinbooter/Tags.java#L3-L7)
on its older loader. Do not add a second standalone MixinBooter. The historical
compile probe added only the published JetBrains annotations alongside MUI.

## Why this version

The [official repository](https://github.com/CleanroomMC/ModularUI) is archived.
Version 3.1.6 provides a published, identifiable 1.12.2 baseline with the public
theme, drawable, panel and layout APIs needed for the first adapter. Archival
means maintenance must be assessed explicitly when a concrete missing API or
bug arises; it is not by itself a reason to take ownership of the entire UI
engine before needing a change.

MUI's [tagged build settings](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/buildscript.properties)
use modern source syntax while targeting Java 8 bytecode. That dependency target
does not require OrthLib to emit Java 8 classes or restrict its source language.
OrthLib's historical Java 25 compile probe passed; current installed qualification
uses Java 26. A newer Minecraft port would introduce
Minecraft and loader API differences that a newer Java version alone cannot
resolve.

| Alternative | Role in this decision |
| --- | --- |
| GTCEu's MUI 3.0.4 pin | Consumer compatibility reference. Its loader minimum `[3.0.4,)` is not a tested range for OrthLib. |
| [SymmetricDevs ModularUI](https://github.com/SymmetricDevs/ModularUI/tree/7357953e87ec1991d86b51537a37e7afda2a19bb) | Relevant patch candidate, 10 commits ahead of the official release, including text-field, drawable and sync changes. Assess by exact commit and artifact identity separately; it is not the official 3.1.6 binary. |
| [ModularUI Modern](https://github.com/brachy84/ModularUI-Modern) | Source of possible improvements for newer Minecraft targets, not a drop-in 1.12.2 dependency. |
| [GTNH ModularUI2](https://github.com/GTNewHorizons/ModularUI2) | 1.7.10 implementation and feature reference, not the 1.12.2 runtime dependency. |

At the original investigation, the inspected SymmetricDevs revision declared
version 3.1.6 and the upstream Maven coordinate, with no GitHub releases or tags.
Both inspected Maven endpoints served artifacts matching the official release
hashes. That revision used Java 25 with output downgrading and Java 8 tests;
it was not a native Java 25 replacement. Adopting that fork requires a distinct artifact identity and
qualification of its changed container, text, sync and shaded dependency code.

The original consumer audit found Signal compiling against the same official
3.1.6 runtime JAR. The inspected GTCEu integration at
`f05858afffd1b105421a538139720850510598f9` retained 3.0.4.
Its old `gregtech.api.gui.ModularUI` and newer `com.cleanroommc.modularui` screens
coexist; this adapter will not automatically cover both. The [consumer audit](../evidence/mui-consumer-research.md)
records the actual pins and version-sensitive hooks. Signal remains a future
consumer after its separate rework.

## Library boundary

OrthLib owns its presentation contracts, adapters and namespace. Use MUI as an
external mod dependency and preserve its upstream package identity. Put MUI
types in a dedicated integration layer, never in `dev.orthlib.api.presentation`.
Do not embed a second copy of MUI or port Signal's private-field Mixins merely
to reproduce its old facade.

The first integration should map approved images, colors and theme selections
through `IThemeApi`, `IDrawable`, `UITexture` and consumer-owned panels. MUI
continues to own widget layout, input, panel lifecycle and synchronization.
GTCEu continues to own machine actions and values. Later text work must preserve
agreement between measurement, wrapping, cursor placement and rendering; the
version choice does not commission a font-engine replacement.

MUI's theme registration stores builders for its own reload lifecycle, and its
theme resource listener responds to textures. OrthLib's explicit manifest reload
category therefore needs coordination in the adapter; registration alone is
not proof that an open screen refreshed. The [API review](../evidence/mui-adapter-review.md)
records this seam and the absence of a public MUI font-provider setter.

MUI is required when using that integration, while the existing OrthLib core
and resource service remain usable without it. Select exactly 3.1.6 for initial
development and qualification; broader support requires evidence rather than
an open-ended version declaration.

## Current installed qualification

The installed A1 runs use the actual SRG root and adapter JARs with the exact
external MUI archive. They passed 48 presence assertions with eight captures,
and five absence assertions with one main-menu capture. Collection verifies
actual process, mapping, loaded mod/class origins, native DLL identities,
runtime errors, complete PNG data and check/capture events.

The qualified root JAR SHA-256 is
`6e2c838a6f18f8d39425438a9ed61c4bb0e8798a82ed0cc75d435f0dc1b6c838`;
the matching adapter SHA-256 is
`1e1213821cc8d20435634a4b3466dae5754bf3b6db06fbe8a0a3adb8703f082e`.
These receipts qualify those exact bytes, not every artifact labelled 0.5.0-dev.

Evidence: [installed MUI collection](../.worktrees/qualification-0.5-01/run/installed-mui/a1-mui-001/evidence/collection.json),
[installed absence collection](../.worktrees/qualification-0.5-01/run/installed-mui/a1-base-001/evidence/collection.json),
and [capability validation](capabilities-validation.md). Native lifecycle and
framebuffer checks use synthetic transitions. Physical input, human visual
acceptance, multiplayer/machine synchronization, consumer migration and full-pack
qualification remain outside this result.

## Historical compile-only verification

`gradlew.bat -I verification/mui-baseline.init.gradle verifyMuiBaseline` passed
on Temurin `25.0.3+9-LTS`, with the published Maven artifact and Cleanroom 0.7.12.
The external-consumer probe compiles theme lookup, panel theme assignment,
image-to-drawable binding, label color and panel construction against actual
OrthLib classes. The final run has no compiler warnings. An initial run exposed
missing JetBrains annotation metadata; explicitly adding MUI's published
annotation version 26.0.2 fixed those warnings without importing optional mods.

That opt-in compile probe was excluded from the shipped JAR and added no
production dependency. It was compiled, not executed. It did not prove native
startup, Mixin application, rendering, resource reload with open panels,
resize/input behavior or machine sync. No Minecraft instance was launched by
that historical compile investigation, and neither Signal nor GTCEu was modified.
Its old init-script entrypoint is retired; use the current build and installed
adapter harness for new qualification.

Evidence: [compile record](../evidence/mui-compile-probe.json),
[final build log](../evidence/mui-compile-probe.log),
[upstream research](../evidence/mui-upstream-research.md), and
[adapter review](../evidence/mui-adapter-review.md).
