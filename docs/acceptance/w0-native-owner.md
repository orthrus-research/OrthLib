# W0 exact native owner qualification

Registered 6 November 2026 before a native launch. This profile qualifies only
the optional Cubature observation adapter on the current OrthLib platform lock.
Root/core builds, proxy tests and source correspondence remain separate gates.

## Frozen inputs

| Input | Exact identity |
| --- | --- |
| OrthLib platform | `verification/platform.json`: Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha, supplied LWJGL 3.4.3 |
| Cubature source | `70ed8b18022f34476678f4222ec7b8a85a31bc01`, clean owner checkout |
| Cubature runtime | `Cubature-cleanroom.jar`, 1,125,087 bytes; SHA-256 `8d8d56b1e04f957488f50c9c68d6952f01a04531c94c662a0f1742f83939a826` |
| Cubature sources | 915,214 bytes; SHA-256 `97f56d6c752dc2e8e57aaebd1f9541fa1048fd7f56e89d8279e50ab346d93063`; all 422 Java entries match the checkout byte for byte |
| Source consumer reference | Riven `6be08046b6111ba2bb0295f3e98b50d1eb5f39f7`, clean; loaded-tree diagnostic's 52-cell footprint |

The binary, source JAR, owner lock and retained notices form the local input
cache `.local/owner-qualification/cubature-70ed8b1/` (not published: fill it with
Riven 6be08046's pinned Cubature JARs and lock and Cubature 70ed8b18's
`NOTICE.md` and `MODIFICATIONS.md`). Every tool that reads it accepts each file
only by the hashes the machine lock records. The machine lock is
[`evidence/world-owner/cubature-inputs-20261106.json`](../../evidence/world-owner/cubature-inputs-20261106.json).
The copied owner lock records its existing build and earlier native evidence.
This capture is not a new reproducible build receipt. The owner's present
`cleanroom/build/cleanroom/libs` outputs and `cubature-latest.json` describe other
bytes and another commit; they must not replace the selected pin.

## Native fixture and ownership

Install only the exact OrthLib root, optional adapter, platform probe, world probe
and Cubature SRG artifacts in fresh isolated directories. The owner manifest
declares its coremod; normal installed loading discovers it. Its metadata adds no
mandatory Riven, Distant Horizons, Demonica, MUI or CodeChickenLib dependency.
RegionLib is embedded. Distant Horizons, Demonica/Celeritas and Spigot inputs in
the owner build are compile-time integrations, not a reason to install a full
consumer stack for this fixture.

The server fixture uses a public `ICubicWorldType` registered as `orthlib_world`
and an explicitly selected public `StorageFormatProviderBase`/`ICubicStorage`.
Its generator and storage expose counters at their real native invocation
points. The fixture's explicit setup may load, generate, populate and edit its
test cells. Baselines are captured only after setup and compare each synchronous
observation window. Runtime startup counters are never confused with work
caused by an observation.

The source confirms `ICubicWorldType.hasCubicGeneratorForWorld` is the native
world-type admission and `createCubeGenerator` supplies generation. The native
server provider selects the configured storage provider in its constructor.
The world probe selects its storage after owner configuration synchronization
and before fresh world creation. No private provider replacement or Mixin is
needed for these counters. The default owner Y range is
`[-1073741824, 1073741824)`, sufficient for negative and Y/Y+4096 fixtures.
The finished preparer records the exact world type, fixture settings and copied
configuration beside the receipt before launch.

The client fixture runs on the Minecraft owner thread and constructs an actual
Cubature-transformed `WorldClient` and native `CubeProviderClient` without
assigning it as the user's current world. This qualifies the real client
provider path and loaded/absent behavior. It does not qualify multiplayer joins,
server-to-client delivery, an integrated server, rendering, or an interactive
world. The native client receipt must state this boundary.
Fixture initialization uses the exact owner's existing
`ICubicWorldInternal.Client.initCubicWorldClient` entry point with separate world
and generation ranges. That internal owner API appears only in the disposable
probe, not the production adapter or core; no network packet receipt is claimed.

No owner source, existing world or original Signal installation is modified.
All builds and launches are coordinated by the root implementation task. The
existing explicit acceptance covers OrthLib isolated server EULA settings.

## Required observations

| Gate | Pass condition |
| --- | --- |
| Identity | All installed artifacts hash to the prepared lock; Java, Cleanroom and native provider class identities match the receipt |
| Source and class loading | Exact owner mixins apply sufficiently to construct real server/client cubic worlds and providers; core/root remain independent when the owner is absent |
| Known states | Known solid and resident empty storage return exact immutable states; air remains present |
| Missing | Absent cube, actual client blank placeholder and inactive/retired cube never become known air |
| Coordinates and domain | Negative seams and Y/Y+4096 remain distinct; excluded owner Y has zero logical/provider/storage/generator reads |
| Footprint | Complete 52-cell column succeeds; an unavailable middle or lower cube prevents a complete snapshot and identifies the first unresolved cell |
| No loading | Loaded queries leave native storage read/exists and generator generate/populate counters unchanged; cube-load events and the server's exposed loaded count remain unchanged |
| Lifetime | Fresh reread sees an ordinary edit and replacement; world retirement or replacement rejects the service; no cache or block revision is claimed |
| Bounds and work | Budget rejection performs zero logical reads and leaves native work counters unchanged; a separate public-API facade records 104 delegated native loaded lookups for 52 known cells, with every other provider method rejected |
| Shutdown | Probe completion and clean stop are both recorded; uncaught failures or fatal owner startup errors prevent qualification |

Correctness and forbidden loading allow zero violations. This slice makes no
speedup or full-pack performance claim. The test fixture must report the exact
native paths exercised, counter windows and any scenario absent from a side.
An aggregate success flag cannot conceal a missing required observation.

The owner exposes no public client loaded-map count or universal provider method
entry counter. The client receipt records that limitation explicitly. Actual
native storage/generation and cube-load-event counters establish side effects.
A separate fixture facade delegates loaded lookups to the actual provider and
rejects its other public methods; it is never installed into owner fields.
That measured seam, counted adapter fixtures and the selected installed JAR's
[`bytecode audit`](../../evidence/world-owner/cubature-bytecode-20261106.json)
establish method selection. These evidence types must not be relabeled as
universal native method-entry instrumentation. The client placeholder check
obtains the owner's real blank cube during setup, then confirms that the
loaded-only observation reports the absent coordinate as unavailable. A second
explicit facade presents that actual placeholder and retired cube to verify
their adapter classification without inserting either into a native loaded map.

The selected owner already names an absent `common.MixinItemMap` in its mixin
configuration. Preserve and classify the observed error; do not patch the
owner, delete the declaration or silently add Riven's bridge. A fatal failure
still fails qualification. Held-map behavior is never claimed by this profile.

## Current evidence

- Exact external artifacts and all 422 source entries: verified.
- Final scoped `world-build-02`: 318 tests passed, including all 11 optional
  adapter tests, with no failures/errors/skips. The earlier aggregate
  `world-aggregate-01` passed 316 tests; only the fixture URL fix and its collector
  regression changed afterward. These overlapping counts are separate receipts.
- Installed harness: 17 regression tests passed. Both successful native runs
  exercised all 14 observation counter windows with zero deltas; actual server
  preparation first exercised storage and generation, preventing disconnected
  all-zero instrumentation from appearing to prove no loading.
- `w0-server-002`: all 23 world and 15 platform assertions passed.
  `w0-client-001`: all 25 world and 18 platform assertions passed using an actual
  detached client provider. Exact artifacts, all 227 source entries, process IDs,
  SRG mapping and class origins match the final scoped build and launch records.
- W0/W1/W2 exercised provider gates are qualified. Connected clients, Riven
  adoption, rendering, full-pack and held-map behavior are outside this result.
- The first server attempt remains preserved and unqualified: a fixture code-
  source URL error prevented receipts despite process exit zero. Both successful
  logs retain the known owner `MixinItemMap` failure at ERROR severity, nonfatal
  in these runs. No error-free owner startup claim is made.

See [`world-native-validation.md`](../world-native-validation.md) and the copied
[`qualification index`](../../evidence/world-owner/qualification-20261106/index.json)
for the reviewed artifacts, counters, receipts and exact boundaries.
