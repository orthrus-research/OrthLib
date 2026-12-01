<p align="center"><img src=".github/assets/banner.svg" alt="OrthLib by Orthrus Research" width="100%"></p>

<p align="center">
<a href="#status"><img alt="Status: forthcoming" src="https://img.shields.io/badge/status-forthcoming-000000?style=flat-square&labelColor=000000"></a>
<a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-000000?style=flat-square&labelColor=000000"></a>
<a href="https://discord.gg/qCVqhXtSzR"><img alt="Discord" src="https://img.shields.io/badge/discord-join-000000?style=flat-square&labelColor=000000"></a>
</p>

OrthLib is a **CleanroomMC-only Minecraft 1.12.2 mod/library**, starting with
OrthLib-owned presentation, validation and lifecycle contracts. Its platform
policy pins **Java 26, the latest released CleanroomMC and its supplied LWJGL
3.x**, with no support for earlier targets or other loaders.

## Status

Forthcoming: the repository is private until its first release, and the development candidate is
0.5.0-dev. The [master plan 2](docs/master-plan-2.md) sequences rendering, geometry and world
services around that policy; the [critique](docs/master-plan-critique.md) explains
the revision. The selected target is **Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha
and CleanroomGradle 0.23.0**. The build takes them from the platform of the set it
resolves, and the verification harness reads the same platform from that set
(`verification/platform_target.py`). Earlier Java 25 receipts
remain historical evidence only. Gradle remains
pinned to 9.8.1 with the official distribution checksum.

## What OrthLib provides

The library provides immutable visual contracts, atomic leased registration,
bounded decoding, guarded state changes and consumer-owned execution policies.
Absolute-time [animation sampling](docs/animation-sampling.md) supports immutable
consumer values without owning a clock or depending on Minecraft/MUI.
An optional MUI adapter supplies retained image/region/color bindings through
public native APIs. Screens, widgets, content and machine behavior remain consumer-owned.

The current capability slice adds context-owned shader programs, local indexed
picking, bounded world observations and ordered support queries. Its
[qualification report](docs/capabilities-validation.md) separates exported-core,
installed client and dedicated-server evidence.

The mesh slice adds bounded geometry/material descriptions and atlas-bound native
models with explicit request admission. Its [qualification report](docs/mesh-validation.md)
records actual chunk output, cancellation, reload and measured construction costs.
The measured decision retains native model construction. The [rendering coverage
report](docs/rendering-coverage-validation.md) records all fourteen supplemental
native checks and the completed library-scope source reconciliation.

The [completion audit](docs/master-plan-2-closeout.md) records the subsequent
ray-admission repair, current artifact identity, and fresh exported and installed
regressions. The [implementation handoff](docs/master-plan-2-completion.md) maps
the completed plan and its conditional boundaries.

[World contracts](docs/world-contracts.md) provide explicit legal bounds,
full-footprint containment and owner-supplied loaded-only block observations.
Signal menus, MUI widgets, GTCEu machine behavior and renderers belong to future consumers.

## Depending on OrthLib

From its first release, OrthLib is published as `cc.orthrus:orthlib` at
[maven.orthrus.cc](https://maven.orthrus.cc). A build compiles against the production JAR and runs its
development client and tests on the JAR that names Minecraft by development names (classifier `mcp`):

```groovy
repositories {
    maven {
        url = 'https://maven.orthrus.cc'
        content { includeGroupAndSubgroups 'cc.orthrus' }
    }
}

dependencies {
    compileOnly 'cc.orthrus:orthlib:<version>'
    runtimeOnly 'cc.orthrus:orthlib:<version>:mcp'
    testCompileOnly 'cc.orthrus:orthlib:<version>:mcp'
}
```

The POM declares no dependencies: core is inside the JAR, and Minecraft, Cleanroom and their libraries come
with the game. Players install the production JAR as a mod. The Maven group names where OrthLib is published;
its Java packages stay `dev.orthlib.*`. `.\gradlew.bat publishToMavenLocal` puts the same publication in the
local Maven repository, to try a consumer against a build of your own.

## Building from source

The build reads the set: `set.pin` names the revision of
[orthrus-set](https://github.com/orthrus-research/orthrus-set) it builds against, which `settings.gradle` clones once
into the Gradle user home (a Workbench worktree's `.set`, or `-Pset.dir=<clone of the Set>`, comes first). The Java 8
toolchain the reobfuscation needs is downloaded from the platform's JDK builds when the machine lacks it.

Use the exact Temurin JDK recorded in the platform manifest. The build rejects
a different runtime vendor/build and compiles production classes with `--release 26`:

```powershell
$env:ORTHLIB_JAVA_HOME = '<your Temurin 26.0.2.1+1 home>'   # tools read it; --java-home overrides
$env:JAVA_HOME = $env:ORTHLIB_JAVA_HOME
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
.\gradlew.bat build
```

`rootBuild` builds and tests root/core/testkit/mixinkit independently of optional MUI.
The aggregate `build` also compiles and tests the MUI adapter. For a fresh build
receipt binding sources, target, artifacts and test reports, use
`python verification/build_receipt.py --run-id <fresh-run-id> --profile all`.

### Continuous integration

The gate's checks in `project.toml` (`root`, then `all`) are the checks a change must pass. Workbench runs them
from a clean clone on the pinned JDK (`wb check` in a worktree), and the pre-push hook refuses a commit whose tree
has not passed them. `main` is OrthLib's set-named branch: it moves only by landing (`wb land`), which records the
commit and the SHA-256 of its JARs in the Set; a plain push to it is refused. Without Workbench,
`orthrus-tools actions run gate` runs the same checks in a checkout.

The active development candidate is `build/libs/orthlib-0.5.0-dev.jar`. It embeds the core
classes; install only that JAR for the mod. `core/build/libs/orthlib-core-0.5.0-dev.jar`
is the separately testable data library, not an additional mod to install beside
OrthLib. A matching sources JAR is produced. Dependencies are resolved through
the declared repositories; no local Signal/MUI/GTCEu binary is required to build.
`testkit/build/libs/orthlib-testkit-0.5.0-dev.jar` and
`mixinkit/build/libs/orthlib-mixinkit-0.5.0-dev.jar` are separate development libraries;
they are excluded from both runtime artifacts.

Consumers using the optional MUI bridge also install
`build/libs/orthlib-0.5.0-dev-mui.jar` and exact external CleanroomMC MUI 3.1.6.
The adapter is absent from the root/core artifacts and has no automatic hooks.
The build verifies the official MUI archive hashes and produces separate MCP
development and remapped installable artifacts. See the [integration example](docs/mui-integration.md).

The optional Cubature adapter uses a separately verified owner artifact and
`cubatureBuild`; it is not required by the aggregate build. See
[Cubature integration](docs/cubature-integration.md) for its exact input, build
and runtime contract.

The containing mod requires Cleanroom. The core's loader independence supports
ordinary JVM tests and tooling; it is not a promise of Java 8 or stock Forge support.

## Contracts

| Layer | Implemented responsibility |
| --- | --- |
| `core`, `dev.orthlib.api.presentation` | Immutable modules, slots, regions and style tokens; checked JSON; per-module defaults; atomic registration and immutable snapshots. |
| `core`, `dev.orthlib.internal` | One-shot registration leases (the handle a registration returns; closing it removes that registration once) and all-attempt cleanup. Internal helpers are not a stable addon API. |
| `dev.orthlib.client.presentation` | Explicit resource root and theme set, private registry, ordered pack overlays, resource epochs (a counter each committed reload advances), bounded diagnostics, image-backend interface and selective reload callback. |
| Common mod entrypoint | Cleanroom dependency and metadata; no client service initialization or client linkage. |
| `core`, validation | Decode budgets, bounded readers, typed success/rejection and owned rejected data. |
| `core`, ownership/diagnostics/editing | Incarnation/revision observations, passive bounded status, nested capture and validated snapshot publication. |
| `core`, ownership/scheduling | Resource scopes with identity-safe early-release leases and reverse cleanup; latest-request admission and cooperative cancellation without an executor. |
| `core`, change/quantity | Prepared reversible settings edits and exact partial-transfer remainders with explicit uncertain ownership. |
| `core`, scheduling/rules/transform | Wake/retry gates, three-state rules and owned attempt-scoped transformations. |
| `core`, world | Explicit vertical/horizontal bounds, complete XYZ keys and known/unavailable/outside block observations. |
| `dev.orthlib.minecraft.nbt` | Exact-tag, versioned decoding of already-materialized native trees, validated before copying. |
| `core`, document/persistence | Bounded original-byte loading, strict UTF-8, explicit forward migration and required-atomic single-file replacement. |
| `core`, geometry | Bounded surface picking over ordered indexed boxes with explicit inside-origin, tie and affine-transform semantics. |
| `core`, mesh | Immutable bounded planar quads, materials and descriptions with explicit transform and culling policy. |
| `core`, world | Bounded owner-thread observations and complete-prefix vertical queries with typed unavailable, exhausted, cancelled and stale outcomes. |
| `core`, `dev.orthlib.api.render` | Render interface 1.0: namespaced keys, layer and bloom-kind definitions, capability constants, typed admission at limits, an atomic registry of declared layers, bloom kinds and emissive contributions with generation-numbered immutable snapshots and identity-safe leases, and exactly one provider. |
| `dev.orthlib.client.render` | The Minecraft-typed render interface: currentness by calling thread and provider scope with absence answers, the provider's handle and scopes, the emissive source boundary, client-tick and world-unload retirement, and the plain drawing of contributions in every frame the provider does not draw them, through the game's own fixed-function drawing; Forge registers the retirement and the drawing on the physical client only. |
| `dev.orthlib.client.program` | Context-owned program replacement, complete typed uniforms, nested generation pins and explicit retirement. |
| `dev.orthlib.client.mesh` | Atlas-bound native models and request admission into host-owned buffers; native lighting, cancellation and upload retain their owners. |
| Optional `mui` artifact | Dynamic approved image/region/color bindings, explicit native theme selection and native fallbacks; no widget or texture ownership. |
| Optional `cubature` artifact | Loaded-only block-state observations through the exact qualified owner's public provider APIs. |
| `testkit` | Parity-before-timing, fresh-process checkpoints, conservation and region visibility checks. |
| `mixinkit` | Offline Mixin application on CleanMix and MixinExtras: which injectors apply, where they hook, and whether the shipped jar hooks the same places. |

API boundaries and examples: [validation and NBT](docs/validation-and-nbt.md),
[state and editing](docs/core-state-contracts.md), [changes and quantities](docs/changes-and-quantities.md),
[execution contracts](docs/core-execution-contracts.md), [development test kit](docs/testkit.md),
and [offline Mixin check](docs/mixinkit.md).
New consumer examples: [resource/task lifetimes](docs/resource-task-lifetimes.md),
[documents and persistence](docs/documents-and-persistence.md), and
[MUI integration](docs/mui-integration.md). Capability examples cover
[program resources](docs/program-resources.md), [local picking](docs/local-picking.md),
[mesh execution](docs/mesh-execution.md), [world observation](docs/world-observation.md) and the
[render interface](docs/render-interface.md). The development APIs remain subject
to review before a stable release; consumer migrations are separate work.

FACE tokens require a consumer-supplied allowlist. OrthLib owns no font IDs,
palette, artwork, menu configuration or native-screen interception policy.
Image `null` selects native fallback; style `null` restores the shipped default.
Absent override manifests preserve registered defaults.

The client host supplies a thread assertion and an exclusively owned image
backend. It retains registration leases and wires `reloadListener()` once for
the resource-manager lifetime, or forwards `reloading(manager)` from an existing
host. The native listener API invokes callbacks during registration and provides
no unregister handle. Backend and diagnostic callbacks must not reenter the service.
See [the client contract](docs/client-seam.md) before integration.

## Where Signal, MUI and GTCEu fit

OrthLib owns `dev.orthlib.*`, the `orthlib` mod/resource namespace and its API
design. Signal provides inspiration and source provenance. Its separate future
rework will introduce the dependency direction **Signal -> OrthLib -> Cleanroom**;
OrthLib has no dependency on Signal. That rework and migration are outside this
task. OrthLib is not required to preserve Signal's existing facades, types or
IDs. Any compatibility adapter is a decision for the future Signal rework.
Consumer catalogs, themes, fonts and image backends stay with their consumer.

MUI integration lives in a separate adapter translating approved visuals to
MUI's theme/drawable APIs while respecting panel and resize ownership. GTCEu
integration maps exact machine/cover UI contexts; machine state, actions,
recipes and synchronization stay in GTCEu. The inspected projects use different
MUI versions, so none of those types appear in this first API.

The selected adapter baseline is **CleanroomMC ModularUI 3.1.6** for 1.12.2,
used as an external dependency of the optional integration. Its public
theme/drawable/panel API compiles against OrthLib on the pinned Java 26 and
Cleanroom target. The root mod and core remain independent of MUI. See
[the MUI decision](docs/mui-baseline.md) for archive/fork context and exact
identities, and [implementation status](docs/implementation-status.md)
for the actual checked artifacts and scope.

Use shipped Cleanroom APIs where sufficient. The initial resource service uses
the selective reload API inherited by Cleanroom; it needs no Mixin. For future
persistent caches or text drawing, evaluate Cleanroom's Cache and shipped Kirino
APIs before adding another implementation. See [the current API audit](docs/p0-api-seams.md).

## Validation

Root/core/testkit and exported core consumers run with final-field mutation
denied; mixinkit's tests allow it for the Mixin library they host. Artifact inspection requires ordinary
classfiles **70.0**, exact loader metadata, embedded core identity and no platform
or optional-adapter linkage in core.

[P0 validation](docs/p0-validation.md) records the qualified 0.4.0-dev platform
checkpoint. The 0.5 [capability](docs/capabilities-validation.md),
[native world](docs/world-native-validation.md) and
[live chunk](docs/chunk-native-validation.md) reports bind the new services and
rendering seams to their exact artifacts. [The implementation ledger](docs/implementation-status.md)
tracks remaining gates; an earlier artifact's pass does not qualify a new
candidate. Installed SRG client/server checks use the separate
[installed-runtime harness](verification/installed/README.md); the retained
[native presentation harness](verification/native/README.md) exercises MCP
development JARs through userdev. Neither path implies full-pack qualification
or human acceptance. Earlier [infrastructure receipts](evidence/consumer-infrastructure.json)
and [validation report](docs/consumer-infrastructure-validation.md) remain historical.

The original extraction's separate Signal data fixture checked **23 modules,
291 slots, 14 style tokens, 107 native routes and 3,493 checks**. Those historical
reference-data results are not a migrated Signal runtime or a promise to preserve
Signal's existing API. The retained original records follow:

Evidence: [build log](evidence/reusable-contracts-build.log),
[artifact, source and test checks](evidence/reusable-contracts-artifacts.json),
[consumer probe](evidence/reusable-contracts-consumer.json),
[Signal data probe](evidence/signal-catalog-probe.json),
[MUI compile probe](evidence/mui-compile-probe.json) and
[dependency provenance](evidence/cleanroom-provenance.json).
[verification/README.md](verification/README.md) reproduces them.

The world-contract slice has its own [build and consumer receipt](evidence/world-contracts.json)
and [reproduction instructions](docs/world-contracts.md). It adds no Minecraft or
Cubature adapter and does not qualify gameplay on either runtime.

## Community

Questions and discussion: [Discord](https://discord.gg/qCVqhXtSzR). Bugs and requests: this repository's issues. Security
and private matters: admin@orthrus.cc. More about OrthLib:
[orthrus.cc/projects/orthlib](https://orthrus.cc/projects/orthlib).

## License

OrthLib is offered under the [Apache License 2.0](LICENSE); see [NOTICE](NOTICE) for the parts under
their own licenses.

## Source provenance

The extraction derives from the Signal repository at
`7f3783c19aeb548cc1a1b24c11102340db93cee8`, active target
`targets/cleanroom-0.7.7`. [Extraction notes](docs/signal-core-extraction.md)
record the mapping and API changes. The tagged Cleanroom reference is under
`reference/Cleanroom` and is excluded from Git. The adapted Signal portions keep
Signal's MIT notice in [NOTICE](NOTICE); no public publishing is configured yet. The new independently authored
contracts and public-API integration are mapped in
[consumer infrastructure provenance](docs/provenance/consumer-infrastructure.md)
and [0.5 capability provenance](docs/provenance/capabilities-0.5.md).

---

<sub>OrthLib is an [Orthrus Research](https://orthrus.cc) project ·
[All projects](https://orthrus.cc/projects) · [Texts](https://orthrus.cc/texts) ·
[Discord](https://discord.gg/qCVqhXtSzR)</sub>
