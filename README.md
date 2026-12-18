<p align="center"><img src=".github/assets/banner.svg" alt="OrthLib by Orthrus Research" width="100%"></p>

<p align="center">
<a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-000000?style=flat-square&labelColor=000000"></a>
<a href="https://discord.gg/qCVqhXtSzR"><img alt="Discord" src="https://img.shields.io/badge/discord-join-000000?style=flat-square&labelColor=000000"></a>
</p>

OrthLib is a **CleanroomMC-only Minecraft 1.12.2 mod/library**, starting with
OrthLib-owned presentation, validation and lifecycle contracts. Its platform
policy pins **Java 26, the latest released CleanroomMC and its supplied LWJGL
3.x**, with no support for earlier targets or other loaders.

## Status

Releases are published as `cc.orthrus:orthlib` at
[maven.orthrus.cc](https://maven.orthrus.cc); the [changelog](CHANGELOG.md) lists each release and what it changed, and
`main` carries the version in development.

The selected target is **Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha
and CleanroomGradle 0.23.0**. The build takes them from the platform of the set it
resolves, and the verification harness reads the same platform from that set
(`verification/platform_target.py`). Gradle remains
pinned to 9.8.1 with the official distribution checksum.

## What OrthLib provides

The library provides immutable visual contracts, atomic leased registration,
bounded decoding, guarded state changes and consumer-owned execution policies.
Absolute-time [animation sampling](docs/animation-sampling.md) supports immutable
consumer values without owning a clock or depending on Minecraft/MUI.
An optional MUI adapter supplies retained image/region/color bindings through
public native APIs. Screens, widgets, content and machine behavior remain consumer-owned.

The current capability slice adds context-owned shader programs, local indexed
picking, bounded world observations and ordered support queries. They were
checked separately as an exported core, on an installed client and on a
dedicated server.

The mesh slice adds bounded geometry/material descriptions and atlas-bound native
models with explicit request admission. It was checked for actual chunk output,
cancellation, reload and measured construction costs, and the measurements keep
native model construction. Fourteen supplemental native checks cover the rendering
coverage, and the ray-admission repair was rechecked with fresh exported and
installed regressions.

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
its Java packages stay `dev.orthlib.*`. `./gradlew publishToMavenLocal` (`.\gradlew.bat` on Windows) puts the same publication in the
local Maven repository, to try a consumer against a build of your own.

## Building from source

You need a JDK 26 (Temurin recommended; the exact build the platform names is 26.0.2.1+1), `git`, and network access to
the Maven repositories the build declares. The Java 8 toolchain that remapping needs is downloaded when the machine lacks
it. Nothing else is installed first, and no sibling checkout is needed.

The platform (the JDK builds, Cleanroom, CleanroomGradle and the build plugins) comes from
[orthrus-set](https://github.com/orthrus-research/orthrus-set), the shared build settings of Orthrus Research's mods.
Clone it beside this repository and pass it to the build:

```bash
export JAVA_HOME='<your JDK 26 home>'
export PATH="$JAVA_HOME/bin:$PATH"
git clone https://github.com/orthrus-research/orthrus-set.git ../orthrus-set
./gradlew build -Pset.dir=../orthrus-set
```

Once this repository commits a `set.pin` naming a revision of the Set, a plain `./gradlew build` clones that revision
into the Gradle user home by itself. Until then every build follows the Set's current `main`. Use `gradlew.bat` on
Windows, with `$env:JAVA_HOME` and `$env:PATH` set the same way.

Gradle must run on Java 26: another major is an error, and a different build of 26 only warns, unless you pass
`-Pset.exact=true`. Production classes compile with `--release 26`.

| Command | What it builds and tests |
| --- | --- |
| `./gradlew build` | Everything below except the Cubature adapter: the mod, core, testkit, mixinkit and the optional MUI adapter, each with its tests. |
| `./gradlew rootBuild` | The mod, core, testkit and mixinkit and their tests, without the MUI adapter. |
| `./gradlew cubatureBuild` | The optional Cubature adapter and its tests, against the Cubature jar the Set pins (fetched by SHA-256 from the public mirror). |

The files land in each module's `build/libs`, named `<name>-<version>.jar`, with `-sources` and `-mcp` variants (`-mcp` is the
jar that names Minecraft by development names, for development clients and tests):

| Name | What it is |
| --- | --- |
| `orthlib` | The mod. It embeds the core classes; install only this jar. |
| `orthlib-mui` | The optional MUI adapter, a separate mod, for use with ModularUI 3.1.6. It has no hooks of its own. |
| `orthlib-cubature` | The optional Cubature adapter, a separate mod. |
| `orthlib-core`, `orthlib-testkit`, `orthlib-mixinkit` | In `core/build/libs`, `testkit/build/libs` and `mixinkit/build/libs`: separately usable development libraries, not mods to install and not part of the mod jar. |

The build also makes client fixtures for the verification tools (`orthlib-<name>-probe-<version>.jar`); they are never
part of a production archive. See the [integration example](docs/mui-integration.md) for the MUI adapter, and
[Cubature integration](docs/cubature-integration.md) for the Cubature adapter's exact input and contract.

### Tool tests

The Python tools under `verification/` have their own tests (Python 3; CI uses 3.14). They read the same Set as the
build, so pass it to them too, then run the suites; each directory with `test_*.py` files is a suite:

```bash
export GRADLE_OPTS="-Dorg.gradle.project.set.dir=<path to the clone>"
for suite in $(find verification -name 'test_*.py' -printf '%h\n' | sort -u); do
  python3 -B -m unittest discover -s "$suite" -p 'test_*.py'
done
```

Use the `-Dorg.gradle.project.` form: `GRADLE_OPTS` holds JVM options, and a `-P` option there stops Gradle from
starting. Most tests need neither Minecraft nor a display. The tools that qualify a build against an installed game are maintainers' qualification
tools and need runtimes this repository does not carry.

### Continuous integration

[`.github/workflows/build.yml`](.github/workflows/build.yml) runs `./gradlew build rootBuild cubatureBuild` and the tool
tests on every pull request and on pushes to `main`. [`project.toml`](project.toml) is the maintainers' gate manifest:
each of its checks is one Gradle task from the table above, and it names the files that gate keeps. The maintainers
land `main` with Workbench, their own tool; you do not need it to build, test or contribute.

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
Cleanroom target. The root mod and core remain independent of MUI. The
exact dependency identities are pinned in the build.

Use shipped Cleanroom APIs where sufficient. The initial resource service uses
the selective reload API inherited by Cleanroom; it needs no Mixin. For future
persistent caches or text drawing, evaluate Cleanroom's Cache and shipped Kirino
APIs before adding another implementation. See [the current API audit](docs/p0-api-seams.md).

## Validation

Root/core/testkit and exported core consumers run with final-field mutation
denied; mixinkit's tests allow it for the Mixin library they host. Artifact inspection requires ordinary
classfiles **70.0**, exact loader metadata, embedded core identity and no platform
or optional-adapter linkage in core.

An earlier artifact's pass does not qualify a new candidate. Installed SRG client/server checks use the separate
[installed-runtime harness](verification/installed/README.md); the retained
[native presentation harness](verification/native/README.md) exercises MCP
development JARs through userdev. Neither path implies full-pack qualification
or human acceptance.

The original extraction's separate Signal data fixture checked **23 modules,
291 slots, 14 style tokens, 107 native routes and 3,493 checks**. Those historical
reference-data results are not a migrated Signal runtime or a promise to preserve
Signal's existing API. [verification/README.md](verification/README.md) describes
the verification tools.

The world-contract slice has its own [reproduction instructions](docs/world-contracts.md). It adds no Minecraft or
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
contracts and public-API integration are mapped in the notes under
[docs/provenance](docs/provenance).

---

<sub>OrthLib is an [Orthrus Research](https://orthrus.cc) project ·
[All projects](https://orthrus.cc/projects) · [Texts](https://orthrus.cc/texts) ·
[Discord](https://discord.gg/qCVqhXtSzR)</sub>
