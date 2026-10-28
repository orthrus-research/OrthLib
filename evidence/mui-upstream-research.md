# ModularUI version research for OrthLib

Verified 2026-10-23. Recommendation: use the exact official **`com.cleanroommc:modularui:3.1.6`** release as the optional adapter's initial external dependency. Keep `dev.orthlib` APIs and core independent of MUI. Keep the Supersymmetry fork below as a distinct, pinned evaluation candidate: its fixes are useful, but its current source is not the published artifact bearing the same `3.1.6` version. This recommendation does not constrain Signal's later rework.

This pass inspected upstream metadata, pinned source and downloaded artifact bytes. It did not build either MUI repository, run tests, or launch Minecraft. Java 25 compilation of an OrthLib consumer is separate evidence; neither that nor this source inspection establishes GUI/runtime/full-pack qualification.

## Official release and artifact identity

| Question | Verified result |
|---|---|
| Latest official 1.12.2 release | `v3.1.6`, published 2026-04-15 07:36:22 UTC; `prerelease=false` |
| Release commit | `f2aa7210f42ffae4458c6777f723a55546a772bc` |
| Annotated tag object | `f2879d5a6f6e1eb1f490e64b309800f22d69f2ee` (different from the commit) |
| Current `master` | The same release commit; no unreleased master changes |
| Other official branches | `terminal` and `textfield-rework`; no 4.x or newer 1.12.2 release branch found |
| Prereleases | No newer prerelease in the complete 37-entry GitHub release listing; historical `rc` names do not consistently use GitHub's prerelease flag |
| Maintenance | `CleanroomMC/ModularUI` is archived. Its README contains no successor/move notice. Do not infer continued maintenance from the older README wording. |
| Previous comparison pin | `v3.0.4` → `fae4a05af3c9074e0736d252269fec49d6eefce1`, published 2025-11-09 |

Primary evidence: [repository metadata](https://api.github.com/repos/CleanroomMC/ModularUI), [latest release](https://github.com/CleanroomMC/ModularUI/releases/tag/v3.1.6), [all releases](https://api.github.com/repos/CleanroomMC/ModularUI/releases?per_page=100), [branches](https://api.github.com/repos/CleanroomMC/ModularUI/branches), [tag reference](https://api.github.com/repos/CleanroomMC/ModularUI/git/ref/tags/v3.1.6), [dereferenced tag](https://api.github.com/repos/CleanroomMC/ModularUI/git/tags/f2879d5a6f6e1eb1f490e64b309800f22d69f2ee), [pinned README](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/README.md).

The [Maven metadata](https://maven.cleanroommc.com/com/cleanroommc/modularui/maven-metadata.xml) and [new repository endpoint metadata](https://repo.cleanroommc.com/releases/com/cleanroommc/modularui/maven-metadata.xml) both identify latest/release `3.1.6`, last updated `20260415073639`. Use repository `https://maven.cleanroommc.com/` and group/artifact/version `com.cleanroommc:modularui:3.1.6`. The [Gradle module metadata](https://maven.cleanroommc.com/com/cleanroommc/modularui/3.1.6/modularui-3.1.6.module) identifies MCP `apiElements`/`runtimeElements` as the `-dev.jar`, and SRG `reobfElements` as the ordinary `.jar`. Keep development and distributed/runtime artifact selection explicit in the CleanroomGradle adapter; do not assume the Maven filename alone selects the right namespace.

Downloaded to `reference/ModularUI-3.1.6-artifacts/`; the hashes agree with both GitHub release metadata and Maven module metadata:

| Artifact | Bytes | SHA-256 |
|---|---:|---|
| `modularui-3.1.6.jar` | 2338491 | `4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54` |
| `modularui-3.1.6-dev.jar` | 2326347 | `d9cb400fa2e57ae527adbb91180549f756cc3bcf3d23dcc51064cb1d8d3c5398` |
| `modularui-3.1.6-sources.jar` | 1621277 | `4c50780e8933a6ef3dd2946fe2b6986debb91221408e94b1af4b3722ee96e36c` |

## Java and dependencies

Official 3.1.6 uses Java 17 source syntax/Jabel with JVM 8 output, not a Java 25 source baseline: [properties](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/buildscript.properties#L30-L54), [compiler setup](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/build.gradle#L283-L314). Byte inspection of both downloaded runtime/dev JARs found 941 classes each, maximum class major 52 (824 major-52 classes and 117 older major-46 classes). OrthLib can remain Java 25 while consuming older bytecode; this is not evidence that every MUI render, input or inventory path works on the new runtime.

The only explicit required mod in MUI's [loader declaration](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/ModularUI.java#L18-L24) is MixinBooter ≥8. BogoSorter and NeverEnoughAnimations have conditional ordering/version declarations. Baubles, Blur, BogoSorter, JEI and related integrations are detected by presence: [Mods enum](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/src/main/java/com/cleanroommc/modularui/ModularUI.java#L60-L91).

Cleanroom 0.7.12-alpha already provides the MixinBooter compatibility ID/version `11.8` and early/late interfaces through its built-ins/CleanMix. Do not pull a second standalone MixinBooter into OrthLib's Cleanroom runtime merely because the upstream POM lists it. See [built-in version](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/builtin/mixinbooter/src/main/java/zone/rong/mixinbooter/Tags.java#L3-L7), [built-in registration](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/cleanroom/src/main/java/com/cleanroommc/discovery/CleanroomModDiscoverer.java#L90-L96).

The [published POM](https://maven.cleanroommc.com/com/cleanroommc/modularui/3.1.6/modularui-3.1.6.pom) advertises MixinBooter 10.7, annotations, BogoSorter, Baubles, NEA, JEI, TOP, JOML, Key Binding Patch and HEI across compile/runtime scopes. These reflect upstream development configurations; they are not all mandatory installed mods. Upstream embeds JOML 1.10.8 and keeps an EvalEx fork in source; Lombok is build-only. See [dependency declarations](https://github.com/CleanroomMC/ModularUI/blob/f2aa7210f42ffae4458c6777f723a55546a772bc/dependencies.gradle#L25-L52). Use controlled/non-transitive resolution for the bounded adapter and add only explicitly exercised integrations. MUI's JAR has its own coremod manifest; keeping it external also avoids accidentally embedding a second loader/coremod instance.

## Changes since 3.0.4 and practical stability

Prefer 3.1.6 over 3.0.4 for new work, but do not promise source/binary interchangeability. The pinned comparison changes 407 files, including vendored library churn: the old `Flex` implementation is removed, `StandardResizer` and `AbstractWidget` are introduced, widget/layout/tree and sync lifecycle code change substantially, and Row/Column become deprecated in favor of Flow. The expression evaluator also changes from mXparser to EvalEx. The Java target itself remains JVM 8. See [exact comparison](https://github.com/CleanroomMC/ModularUI/compare/fae4a05af3c9074e0736d252269fec49d6eefce1...f2aa7210f42ffae4458c6777f723a55546a772bc).

Pin 3.1.6 rather than a floating `3.+`; expose OrthLib-owned capabilities rather than MUI widget/layout/sync types in core contracts. Archived upstream means fixes may require a separate fork decision. Initial runtime acceptance should cover panel opening/closing, reload, input/focus/scaling, optional dependency absence and dedicated-server classloading. Inventory-backed adapters additionally need slot/shift-click/swap/drop regression checks; the fork's concrete fixes below make that especially relevant.

## Maintained alternatives and Supersymmetry fork

The original maintainer's [ModularUI-Modern](https://github.com/brachy84/ModularUI-Modern) is active and has release [v3.3.1](https://github.com/brachy84/ModularUI-Modern/releases/tag/v3.3.1), but its branches target 1.20.1/1.21.1, not 1.12.2. Verified 1.20.1 head: `99592450349c6737fd1784e3d220da2c03a179b7`; 1.21.1 head: `d68ef357d4dca0c9dbf48e70869616727edde20f`. [GTNH ModularUI2](https://github.com/GTNewHorizons/ModularUI2/blob/104df5f739b9d4b9fc7e3dcb0cfdf02c35d362ce/gradle.properties) targets 1.7.10. These are backport sources, not drop-in alternatives or evidence of a 4.x release for 1.12.2.

**SymmetricDevs/ModularUI deserves a separate evaluation** because it belongs to the Supersymmetry ecosystem and already backports fixes. Its unarchived master is `7357953e87ec1991d86b51537a37e7afda2a19bb`, pushed 2026-08-10; [comparison to official 3.1.6](https://github.com/SymmetricDevs/ModularUI/compare/CleanroomMC:f2aa7210f42ffae4458c6777f723a55546a772bc...7357953e87ec1991d86b51537a37e7afda2a19bb) is 10 commits ahead, zero behind:

| Commit | Change (commit description/source, not a new test result) |
|---|---|
| [36d4bb9](https://github.com/SymmetricDevs/ModularUI/commit/36d4bb9d68d1340e0d53c908221b2389e83c9c75) | Migrate build scripts to the newer Kotlin convention setup. |
| [32402b1](https://github.com/SymmetricDevs/ModularUI/commit/32402b13dc4e18e3b209b5966472ceabc7b900c9) | Backport empty/null fluid rendering, toggle background, scientific-number parsing, drag tooltip and slot overlay fixes; phantom-slot item-loss, container closing, packet logging, sync locking, client/server guards and JEI focus changes. Some container changes are revised by later commits. |
| [f6ffb70](https://github.com/SymmetricDevs/ModularUI/commit/f6ffb7038dc57a998a49e1069bc8528459931e09) | Shade EvalEx and JOML. |
| [923944b](https://github.com/SymmetricDevs/ModularUI/commit/923944bc24e0e4aca4ca513fdf6895ca914b67a9) | Add fluid filters, slot rendering hooks, Grid row/column alignment, click sounds, numeric scrolling, ShortValue/sync and optional lookup APIs, CycleDrawable; expand textfield demonstration. |
| [9e450e7](https://github.com/SymmetricDevs/ModularUI/commit/9e450e7cbca2d5bf376e481753e69bbd42bcebe7) | Shade/downgrade DataFixerUpper. |
| [b87cd1e](https://github.com/SymmetricDevs/ModularUI/commit/b87cd1ec5de882fc82908094ba7b2d39f0d2249f) | Text/number fields including grouping, progress drawables, equality/hash codes, FlowDrawable spacing and closing logic. |
| [a6c9d60](https://github.com/SymmetricDevs/ModularUI/commit/a6c9d60293f0507424eebb9bf1ea04cc2cfe6e5e) | Remove duplicated SWAP/THROW/PICKUP_ALL overrides. |
| [6b19f2b](https://github.com/SymmetricDevs/ModularUI/commit/6b19f2bf2323e98156ea41a4aac12312b0ba40fe) | Additional GTNH bug fixes. |
| [ac644b1](https://github.com/SymmetricDevs/ModularUI/commit/ac644b18a538b4321d180285099f2f5ca078c25c) | Backport official PR #194 oversized-slot swap/drop fixes. |
| [7357953](https://github.com/SymmetricDevs/ModularUI/commit/7357953e87ec1991d86b51537a37e7afda2a19bb) | Empty-text guards, multiline paste, setText helpers and cursor/selection bounds from GTNH #159. |

Its [Java convention](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/build-logic/convention/src/main/kotlin/jvm.gradle.kts#L20-L27) compiles with Java 25, but [JvmDowngrader configuration](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/build-logic/convention/src/main/kotlin/jvmdg.gradle.kts#L19-L73) downgrades/shades production output and runs tests on Java 8. [Modern run tasks](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/build-logic/convention/src/main/kotlin/minecraft.gradle.kts#L173-L188) use Java 25/LWJGL3ify. This is an RFG 2.0.2/JvmDowngrader 1.3.6 modernization, not CleanroomGradle or a native Java 25/Cleanroom-only migration. New dependency versions include JOML 1.10.9, EvalEx 3.7.0, DFU 10.0.21 and HEI 4.34.1: [catalog](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/gradle/deps.versions.toml), [build dependencies](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/build.gradle.kts#L14-L53). The build comment about standalone MixinBooter 11.x is not a demonstrated CleanMix incompatibility.

Publication remains unresolved for this fork: [releases API](https://api.github.com/repos/SymmetricDevs/ModularUI/releases?per_page=100) returned `[]`, `git ls-remote --tags` returned no tags, and [properties](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/gradle.properties#L9-L17) still declare version `3.1.6`. [Publication configuration](https://github.com/SymmetricDevs/ModularUI/blob/7357953e87ec1991d86b51537a37e7afda2a19bb/gradle.properties#L131-L142) defaults to the same `com.cleanroommc:modularui` identity and Cleanroom release repository. The live artifacts at that identity are the official April release, as verified above. This does not prove the fork has never been built privately; it means this pass found no distinct public, versioned fork artifact.

If the fork is selected later, pin this exact source and produce a clearly distinguished artifact/version with source and binary hashes, then repeat the adapter compile probe and the relevant native acceptance checks. Do not silently replace official 3.1.6 with differing bytes under the same dependency coordinate. Its concrete inventory/textfield fixes could justify that work when those capabilities are in scope; its Java build modernization alone does not justify switching OrthLib's baseline.

Local source snapshots are `reference/ModularUI-3.1.6` at `f2aa7210f42ffae4458c6777f723a55546a772bc` and `reference/ModularUI-SymmetricDevs` at `7357953e87ec1991d86b51537a37e7afda2a19bb`, both clean when inspected. Both retain the upstream LGPL-3.0 project license; this recommendation keeps MUI an external dependency, with no MUI source copied into OrthLib.
