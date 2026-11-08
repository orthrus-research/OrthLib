# Native world observation validation

W0 world domains, W1 complete-footprint observations and W2 ordered vertical
queries passed their exercised native provider gates on 6 November 2026.
Qualification applies to the exact optional Cubature adapter and owner below,
on Temurin `26.0.2.1+1`, Cleanroom `0.7.14-alpha` and its supplied LWJGL `3.4.3`.
The client provider ran in a detached world on the actual Minecraft thread;
connected-client delivery and Riven adoption remain outside this result.

The independent review and copied receipts are indexed in
[`qualification-20261106/index.json`](../evidence/world-owner/qualification-20261106/index.json).
Full launch manifests, source archives, class/native logs, builds and the first
failed run remain under `.worktrees/qualification-world-01/`. The index retains
their exact paths and hashes. Reviewing and copying this evidence executed no
JVM, build or game.

## Results and source identity

| Evidence | Result | Scope |
| --- | --- | --- |
| `world-build-02` | 318 tests passed; no failures/errors/skips | Final native generation: root/core/testkit plus optional Cubature adapter; both probes freshly remapped |
| `world-aggregate-01` | 316 tests passed; no failures/errors/skips | Earlier generation's aggregate build including MUI; production root/core hashes match the final generation |
| `w0-server-002` | 38 assertions passed | 15 platform checks and 23 native world checks; actual `CubeProviderServer` |
| `w0-client-001` | 43 assertions passed | 18 platform checks and 25 native world checks; actual detached `CubeProviderClient` |
| Installed harness regressions | 17 passed | Includes valid Foundation JAR source URLs and malformed/nested-source rejection |

The final scoped build ran `rootBuild`, `cubatureBuild`,
`reobfPlatformProbeJar` and `reobfWorldProbeJar` with forced execution and the
build cache disabled. Its 318 tests comprise 237 core, 59 root/client, 11 testkit
and 11 Cubature adapter tests. The aggregate's 316 comprise the same core,
root/client and testkit suites plus nine MUI tests. These totals describe
overlapping suites and must not be added together.

The aggregate predates two fixture-only changes: Foundation source URL handling
in `WorldProbeMod.java` and its Python collector regression. Its source receipt
is preserved separately; it is not presented as an aggregate rerun of the fixed
fixture generation. The final scoped build and both native launches contain the
same **227 source path/hash entries**, digest
`be7661813d2f1792f2062b53f9d8f6557e3b0fc76d87d6c0f1027f88ef421d14`.
Both native runs install identical artifacts. Source archive ZIP hashes differ
between runs; the recorded source entry identities agree.

## Qualified artifacts

| Installed artifact | SHA-256 |
| --- | --- |
| `orthlib-0.5.0-dev.jar` | `6e2c838a6f18f8d39425438a9ed61c4bb0e8798a82ed0cc75d435f0dc1b6c838` |
| `orthlib-0.5.0-dev-cubature.jar` | `8be029a42063b118bfe16fda4cb61b6a63c061597775eab72c78a68832deb8cb` |
| `orthlib-0.5.0-dev-platform-probe.jar` | `839d0aecd0602ad35c1f9dd49f39947109582a32bb09cf044a88d22ab3f05826` |
| `orthlib-0.5.0-dev-world-probe.jar` | `3a859077941244fe5e3c435d1708de1320ec2e47b56573cfb1da3a58649dc4cb` |
| External `Cubature-cleanroom.jar` | `8d8d56b1e04f957488f50c9c68d6952f01a04531c94c662a0f1742f83939a826` |

The owner pin is commit `70ed8b18022f34476678f4222ec7b8a85a31bc01`.
Its exact source correspondence and selected installed-bytecode audit remain
under [`evidence/world-owner`](../evidence/world-owner). This is qualification of
the existing external binary on the selected runtime, not a new owner build.
The earlier input audit's false native flag records its pre-launch state; this
new qualification index records the subsequent native outcome.
All OrthLib artifacts contain ordinary Java 26 classes. Owner input bytecode
versions remain an external dependency fact, not an additional support lane.

The native collections bind observed process IDs, run fingerprints, SRG mapping,
mod sources and JVM class origins to those installed files. The owner interfaces
and actual server/client provider classes came from the pinned owner JAR. The
server class log contains no Minecraft client, OrthLib client, OpenGL or MUI
classes; it loaded no LWJGL native library. The client loaded the selected
LWJGL artifact and two matching LWJGL native libraries. Native-library reporting
is the JVM's view, not a complete operating-system module inventory.

## What the native observations establish

Both sides used domain `[-1073741824, 1073741824)` on Y. Minimum and maximum-minus-
one cells, negative seams and positions separated by 4096 passed. This is the
configured native range; the wider pure signed-coordinate contract has separate
standalone tests. Native resident air remained a known state. Fresh reads saw
ordinary same-cube edits while earlier snapshots retained their historical state.

Each side recorded **14 observation windows**, all with zero deltas in their
measured storage/generation and cube-load counters. The server additionally
exposed its native loaded-cube count. The client has no public loaded-map count
and records `-1`, not a fabricated zero.

| Observation | Logical cell reads | Native result |
| --- | ---: | --- |
| Complete 52-cell footprint | 52 | Complete immutable snapshot |
| Missing middle / lower cube | 5 / 1 | First unresolved cell; no complete snapshot |
| Upward / downward query with a gap | 5 / 33 | Stops at the unavailable prefix |
| Outside height / insufficient capture budget / retired world | 0 / 0 / 0 | Rejects before owner reads |

The server proved its actual overworld reached the counting storage factory.
Controlled preparation increased cube reads by **14**, column reads by **4**,
cube generation by **14** and column generation by **4**, before taking the
observation baselines. Thus the counters were connected and exercised. Startup,
preparation and deliberate edits performed native loading/generation outside
those windows; this evidence makes no zero-work claim for the whole run.

A separately labeled public-API facade delegated **104 native loaded lookups
for 52 cells**, with **zero forbidden provider calls**. It never replaced the
owner's provider field. This measures adapter entrypoint selection alongside
the exact bytecode audit; it is not a universal hook into every native method.

On the client, public unload/load replaced a real cube and fresh observation saw
absence followed by the new resident cube. Its load-event total changed from
14 to 15 between operations; the observation windows themselves stayed unchanged.
The actual owner blank cube and inactive old cube were also presented through
explicit test facades to verify `PLACEHOLDER` and `NOT_READY` classification.
Those facades were not inserted into the native loaded-cube map.

Wrong-thread access was rejected on both real host threads. World retirement
rejected before provider access. These checks do not create a global block
revision, cross-tick lease, native collision policy or navigation implementation.

## Preserved failure and owner error

`w0-server-001` reached world startup, then the fixture attempted to interpret
Foundation's `jar:file:...!/class` code-source URL as a filesystem path. The
resulting `FileSystemNotFoundException` prevented receipt creation. Its process
returned zero despite the server crash; absent receipts and collection correctly
leave it unqualified. Its log and original run remain preserved. The fixed
fixture retains JAR URLs, uses a class-resource fallback when needed, and captures
identity failures inside the failed-receipt path. `w0-server-002` is a fresh run.

Both successful logs retain the owner's known missing `MixinItemMap` at
**ERROR severity**, including `InvalidMixinException` and its
`ClassNotFoundException` cause. It was nonfatal in these runs; this is not an
error-free startup claim. No owner patch or Riven bridge was added. Held-map
behavior remains unqualified. The collectors found zero fatal failure markers
and both successful processes completed their orderly shutdown.

This result closes the exact provider observation gates exercised here. It does
not qualify a connected client, packet delivery, interactive rendering, the full
owner feature set, a consumer pack, Riven migration or human visual acceptance.

## Current artifact inheritance

The [final inheritance record](../evidence/world-owner/final-inheritance-20261106.json)
connects this historical provider qualification to the frozen
`qualification-coverage-14` candidate. Its root JAR has SHA-256
`8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390`.
All **277 entries, including 248 classes**, from the qualified world root JAR
remain byte-identical. The 22 additions are 20 mesh classes and their two package
directories. The record retains each entry's hash, both build receipts and the
unchanged platform identity.

The exact optional adapter remains
`8be029a42063b118bfe16fda4cb61b6a63c061597775eab72c78a68832deb8cb`.
Its two source files and all five core world source files match the qualified
world build and the current candidate. The
[common-server regression](../evidence/mesh/qualification-20261106/regression/mesh-server-01/collection.json)
passes 15 assertions and client-class isolation with the current root bytes;
the inheritance record verifies its installed artifact and platform bindings.

This is bounded inheritance of the unchanged world implementation, supported
by the historical provider execution and the current common-server regression.
The provider runs above still identify root `6e2c838a...`; no new execution of
the current root with Cubature is claimed. Added mesh behavior, connected-client
delivery, owner features beyond the observation profile and consumer adoption
receive no world qualification from this comparison.
