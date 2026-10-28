# ModularUI baseline for OrthLib

**Use CleanroomMC ModularUI 3.1.6 for Minecraft 1.12.2 as the initial external
dependency of OrthLib's MUI integration.** OrthLib and its adapters retain Java
25 and Cleanroom 0.7.12-alpha. The data-only core stays independent of MUI.
This selects a concrete development baseline; runtime qualification follows
implementation of the actual adapter.

## Exact baseline

| Item | Selection |
| --- | --- |
| Published release | [v3.1.6](https://github.com/CleanroomMC/ModularUI/releases/tag/v3.1.6), published 15 April 2026; latest official release verified 23 October 2026 |
| Source | [f2aa7210f42ffae4458c6777f723a55546a772bc](https://github.com/CleanroomMC/ModularUI/tree/f2aa7210f42ffae4458c6777f723a55546a772bc), also the inspected upstream master |
| Maven coordinate | `com.cleanroommc:modularui:3.1.6`, resolved from `https://maven.cleanroommc.com` |
| Runtime JAR SHA-256 | `4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54` |
| Published development JAR SHA-256 | `d9cb400fa2e57ae527adbb91180549f756cc3bcf3d23dcc51064cb1d8d3c5398` |
| OrthLib toolchain | Java 25, Cleanroom 0.7.12-alpha, CleanroomGradle 0.22.1, Gradle 9.8.1 |

CleanroomGradle selects and deobfuscates the development artifact. Its resulting
compile JAR is distinct from the installable runtime JAR; the actual resolved
file name and hash are in [the compile record](../evidence/mui-compile-probe.json).

Resolve MUI non-transitively for this bounded integration. Its published POM
also lists upstream development integrations that are not all required mods.
Cleanroom already supplies [MixinBooter compatibility 11.8](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/builtin/mixinbooter/src/main/java/zone/rong/mixinbooter/Tags.java#L3-L7),
which meets MUI's declared minimum 8; do not add a second standalone MixinBooter.
The probe adds only the published JetBrains annotations alongside MUI.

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
OrthLib's Java 25 compile probe passes. A newer Minecraft port would introduce
Minecraft and loader API differences that a newer Java version alone cannot
resolve.

| Alternative | Role in this decision |
| --- | --- |
| GTCEu's MUI 3.0.4 pin | Consumer compatibility reference. Its loader minimum `[3.0.4,)` is not a tested range for OrthLib. |
| [SymmetricDevs ModularUI](https://github.com/SymmetricDevs/ModularUI/tree/7357953e87ec1991d86b51537a37e7afda2a19bb) | Relevant patch candidate, 10 commits ahead of the official release, including text-field, drawable and sync changes. Assess by exact commit and artifact identity separately; it is not the official 3.1.6 binary. |
| [ModularUI Modern](https://github.com/brachy84/ModularUI-Modern) | Source of possible improvements for newer Minecraft targets, not a drop-in 1.12.2 dependency. |
| [GTNH ModularUI2](https://github.com/GTNewHorizons/ModularUI2) | 1.7.10 implementation and feature reference, not the 1.12.2 runtime dependency. |

The SymmetricDevs fork still declares version 3.1.6 and the upstream Maven
coordinate, but has no GitHub releases or tags. Both inspected Maven endpoints
serve artifacts matching the official release hashes. Its build uses Java 25
with output downgrading and Java 8 tests; it is not a CleanroomGradle/native-Java-25
replacement. Adopting it later requires a distinct artifact identity and
qualification of its changed container, text, sync and shaded dependency code.

Signal currently compiles against the same official 3.1.6 runtime JAR. The local
GTCEu integration at `f05858afffd1b105421a538139720850510598f9` retains 3.0.4.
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

## Verification

`gradlew.bat -I verification/mui-baseline.init.gradle verifyMuiBaseline` passed
on Temurin `25.0.3+9-LTS`, with the published Maven artifact and Cleanroom 0.7.12.
The external-consumer probe compiles theme lookup, panel theme assignment,
image-to-drawable binding, label color and panel construction against actual
OrthLib classes. The final run has no compiler warnings. An initial run exposed
missing JetBrains annotation metadata; explicitly adding MUI's published
annotation version 26.0.2 fixed those warnings without importing optional mods.

The probe is opt-in, is excluded from the shipped JAR, and adds no production
dependency. It was compiled, not executed. Native startup, Mixin application,
rendering, resource reload with open panels, resize/input behavior and machine
sync remain checks for the implemented adapter. No Minecraft instance was
launched and neither Signal nor GTCEu was modified.

Evidence: [compile record](../evidence/mui-compile-probe.json),
[final build log](../evidence/mui-compile-probe.log),
[upstream research](../evidence/mui-upstream-research.md), and
[adapter review](../evidence/mui-adapter-review.md).
