<p align="center"><img src=".github/assets/banner.svg" alt="OrthLib by Orthrus Research" width="100%"></p>

**Status:** private and forthcoming. No license is granted yet; see [NOTICE](NOTICE).

OrthLib is a **Cleanroom-required Minecraft 1.12.2 mod/library**, starting with
OrthLib-owned presentation, validation and lifecycle contracts. It targets
**Cleanroom 0.7.12-alpha, CleanroomGradle 0.22.1 and Java 25**. These were verified
against the official releases on 23 October 2026. Gradle is pinned to 9.8.1 with
the official distribution checksum.

The library provides immutable visual contracts, atomic leased registration,
bounded decoding, guarded state changes and consumer-owned execution policies.
Absolute-time [animation sampling](docs/animation-sampling.md) supports immutable
consumer values without owning a clock or depending on Minecraft/MUI.
Signal menus, MUI widgets, GTCEu machine behavior and renderers belong to future consumers.


## Build

Use JDK 25:

```powershell
.\gradlew.bat build
```

The runtime artifact is `build/libs/orthlib-0.2.0-dev.jar`. It embeds the core
classes; install only that JAR for the mod. `core/build/libs/orthlib-core-0.2.0-dev.jar`
is the separately testable data library, not an additional mod to install beside
OrthLib. A matching sources JAR is produced. Dependencies are resolved through
the declared repositories; no local Signal/MUI/GTCEu binary is required to build.
`testkit/build/libs/orthlib-testkit-0.2.0-dev.jar` is a separate development library;
it is excluded from both runtime artifacts.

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
| `core`, change/quantity | Prepared reversible settings edits and exact partial-transfer remainders with explicit uncertain ownership. |
| `core`, scheduling/rules/transform | Wake/retry gates, three-state rules and owned attempt-scoped transformations. |
| `dev.orthlib.minecraft.nbt` | Exact-tag, versioned decoding of already-materialized native trees, validated before copying. |
| `testkit` | Parity-before-timing, fresh-process checkpoints, conservation and region visibility checks. |

API boundaries and examples: [validation and NBT](docs/validation-and-nbt.md),
[state and editing](docs/core-state-contracts.md), [changes and quantities](docs/changes-and-quantities.md),
[execution contracts](docs/core-execution-contracts.md), and [development test kit](docs/testkit.md).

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

MUI integration belongs in a separate adapter translating approved visuals to
MUI's theme/drawable APIs while respecting panel and resize ownership. GTCEu
integration maps exact machine/cover UI contexts; machine state, actions,
recipes and synchronization stay in GTCEu. The inspected projects use different
MUI versions, so none of those types appear in this first API.

The selected adapter baseline is **CleanroomMC ModularUI 3.1.6** for 1.12.2,
used as an external dependency. Its public theme/drawable/panel API compiles
against OrthLib on Java 25 and Cleanroom 0.7.12-alpha. The opt-in verification
task adds no production MUI dependency. See [the MUI decision](docs/mui-baseline.md)
for archive/fork context, exact identities and remaining runtime checks.

Use shipped Cleanroom APIs where sufficient. The initial resource service uses
the selective reload API inherited by Cleanroom; it needs no Mixin. For future
persistent caches or text drawing, evaluate Cleanroom's Cache and shipped Kirino
APIs before adding another implementation. See [the pinned API map](docs/cleanroom-api-seams.md).

## Validation

A clean `gradlew build` passes **184 tests** (146 core, 27 mod and client resource, 11 test kit)
with no failures or skips and no compiler warnings under `-Xlint:all`. The exported core JAR
separately compiled a consumer that checked Signal's actual catalog and both themes:
**23 modules, 291 slots, 14 style tokens, 107 native routes and 3,493 checks**. These checks
exercise a reference data fixture, not a migrated Signal runtime or a commitment to preserve
Signal's existing API.

Artifact inspection verifies Java 25 classfiles, `ModType: CRL`, embedded core classes and no
Minecraft/Forge/Cleanroom/GL/Signal/GTCEu linkage in core. An exported consumer probe checks the
published contracts, including a source-bound handoff between two JVM processes. Neither probe
launches a Minecraft client or server; native persistence, GL behavior and full-pack
compatibility require separate qualification.

Evidence: [build log](evidence/reusable-contracts-build.log),
[artifact, source and test checks](evidence/reusable-contracts-artifacts.json),
[consumer probe](evidence/reusable-contracts-consumer.json),
[Signal data probe](evidence/signal-catalog-probe.json),
[MUI compile probe](evidence/mui-compile-probe.json) and
[dependency provenance](evidence/cleanroom-provenance.json).
[verification/README.md](verification/README.md) reproduces them.

## Source provenance

The extraction derives from the Signal repository at
`7f3783c19aeb548cc1a1b24c11102340db93cee8`, active target
`targets/cleanroom-0.7.7`. [Extraction notes](docs/signal-core-extraction.md)
record the mapping and API changes. The tagged Cleanroom reference is under
`reference/Cleanroom` and is excluded from Git. No public publishing or release
license is configured; see [NOTICE](NOTICE).
