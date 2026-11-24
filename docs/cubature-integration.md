# Optional Cubature integration

`CubatureObservations.create(identity, world, requireThread, currentWorld)` binds
the pure `WorldObservations<IBlockState>` service to one actual Cubature world.
The adapter is a separate artifact. Cubature types and its dependency stay out
of OrthLib core and the root mod. Observations involve no Mixin, ticket, generation
request or executor.

The same artifact drives [random-tick participation](random-ticks.md) in cubic
worlds through Cubature's public `ICubicRandomTickListener`. Its mod,
`orthlib_cubature`, binds one listener to each cubic server world only while a
participant is registered.

The selected external input is Cubature commit
`c3e240d12da170d3e3df33fa0644828d40d0b6f5`, runtime SHA-256
`a8709af51acbd5f1b8d8d17f2e22e2563906d3ded190c6e9eeab54f4846bab18`.
The build takes Cubature as the set names it for OrthLib, from the Store by its
SHA-256. A hold `cubature:mod@orthlib` is to keep OrthLib on these bytes while the
rest of the set moves on; until it is landed, `cubatureBuild` compiles against
Cubature's line.
The exact sources JAR has SHA-256
`5b1b62002a49b45b5a2e22ead1d36f53b79e0236a67695a4cb7fc1297f1ca234`;
all 416 Java entries match the clean owner checkout byte for byte. See
[`cubature-inputs-20261111.json`](../evidence/world-owner/cubature-inputs-20261111.json)
for copied inputs, notices, source hashes, metadata and target identity. The
capture script reads the owner repositories and writes only OrthLib evidence.
[`cubature-bytecode-20261111.json`](../evidence/world-owner/cubature-bytecode-20261111.json)
records the actual installed JAR's selected provider, cube, placeholder,
coordinate/map helper and random-tick listener disassembly using the locked Java 26
`javap` tool. The 6 November records for Cubature `70ed8b18` remain as W0's
historical evidence.

## Read and lifetime contract

The host supplies its real owner-thread assertion and a supplier that returns
the exact bound `ICubicWorld` object while current. Returning null or another
object retires the service. Replacing its cube provider or changing its captured
height bounds also makes the service stale. The host's `OwnerIdentity` names that
world lifetime; it is not a block revision or a cross-tick validity promise.

The domain takes `ICubicWorld.getMinHeight()` and `getMaxHeight()` as half-open
Y bounds. X/Z use the complete signed integer storage coordinate range; border
and gameplay policies remain with the consumer. Cube lookup uses three separate
signed coordinates and arithmetic division by 16, never a packed `BlockPos`
identity. Negative coordinates and positions separated by 4096 on Y remain
distinct.

Each logical cell read uses only these owner operations:

1. `ICubeProvider.getLoadedCube(x, y, z)`. Null means `ABSENT`.
2. `ICube.containsBlockPos(position)`. The selected owner's `BlankCube` returns
   false, producing `PLACEHOLDER` without reading its synthetic air.
3. `ICube.isCubeLoaded()`. An inactive cube means `NOT_READY`.
4. `ICube.getBlockState(x, y, z)`, followed by a loaded flag and provider identity
   check. A replacement or retirement means `NOT_READY`.

A present cell makes two native loaded-cube lookups and one state read. A missing
or inactive cube makes one lookup and no state read. The pure service's
`Work.providerCalls` counts logical reader invocations; the native qualification
counts owner operations separately. The exact native server and client loaded
accessors directly query their cube maps. The exact `Cube` state accessor reads
storage or returns genuine air for resident empty storage. It does not call
material, light, biome, tile, collision or shape behavior. Known air is a present
immutable state.

The adapter never calls `getCube`, `provideColumn`, `World.getBlockState`,
`isEmpty`, or a state callback. The host must exclude world mutation and reentry
during an operation; public owner APIs provide no global mutation revision.
Rereading sees ordinary edits and subsequent cube replacements. Earlier complete
snapshots remain historical values.

## Qualification boundary

The adapter, its tests and native fixtures use the pinned Java 26 target.
Cubature's prebuilt dependency contains 550 classfiles at major 69 and 48 embedded
classfiles at major 52. Those are external input bytes, not an OrthLib compilation
or runtime compatibility lane. No earlier JDK is invoked here.

The focused proxy fixtures exercise the API boundary, including forbidden
provider calls, full-height identities, resident air, absent/placeholder/retired
cubes, a 52-cell footprint with missing middle/lower cubes, edits, replacement,
wrong-thread rejection, domain/budget preflight and propagated owner errors.
They do not prove native mixin application or provider behavior. The native
fixture also uses an explicitly separate public-API facade around the actual
provider to count loaded lookups and reject every other provider method. That
facade is never installed into the world's provider field.

The separate native acceptance profile is
[`w0-native-owner.md`](acceptance/w0-native-owner.md). The exact adapter and owner
passed installed server and detached-client qualification on Cleanroom
0.7.14-alpha: 38 server assertions and 43 client assertions, with zero measured
load/generation changes in every observation window. The final scoped build
passed 318 tests, including the 11 adapter tests. See
[`world-native-validation.md`](world-native-validation.md) for exact artifact
hashes, independent receipt review, source binding and the separately preserved
316-test aggregate build. [T1](acceptance/t1-random-tick-owners.md) requalified the
same observations on Cubature `c3e240d1` together with random-tick participation:
50 server assertions and 43 client assertions, with the adapter's 14 tests in a
389-test scoped build.

The owner's missing `MixinItemMap` declaration remains a known nonfatal ERROR
in both successful native logs; held-map behavior is outside this qualification.
Historical Riven runs on Cleanroom 0.7.9-alpha are not substituted for this new
evidence. Riven adoption, connected-client world joins, rendering, full-pack
compatibility and owner scheduling changes remain separate evidence boundaries.
