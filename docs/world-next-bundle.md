# Prepared bundle: resident blocks and bounded regions

Prepared after local commit `2282e70fe80e0148a0afbd10e9561bca2129c786` on
`feat/world-compatibility`. This is the next implementation brief, not shipped
adapter behavior. The [first slice](world-contracts.md) is tested and committed;
this preparation remains outside that commit.

## Deliverable and boundaries

Add an optional `dev.orthlib.integration.cubature` adapter for the first slice's
`NonLoadingBlockView<IBlockState>`, plus bounded Cartesian cell/cube-region
coverage in core. Address W02, the observation portion of W03, and arithmetic
admission from W19. The adapter must be a separate artifact/source set; no
Cubature types or mandatory dependency enter core or the root mod. Use public
APIs and add no Mixins. No new scheduler, tickets or collision engine is needed.

The region contract should describe a complete finite footprint and its explicit
support/halo, reject excessive work before provider calls, and report unavailable
or exhausted separately from an admitted region. Residency does not mean clear,
generated, lit, client-delivered or safe to teleport into. Shape/material policy
and all native collision callbacks remain with their owners.

## Exact candidate input, already checked

Use Cubature commit `9e45a6fa67de7d363146f01625ddfd6ec0a6354b` as the initial
compile-input candidate, with the artifacts Riven pinned for it (Riven
`b8ffcfd0`, [`dev/cc.lock.json`](https://github.com/orthrus-research/Riven/blob/b8ffcfd06e724ff11d7b2ff467c612bfbadef322/dev/cc.lock.json); the JARs are build outputs, identified
by hash):

| Artifact (path in Riven) | SHA-256 |
| --- | --- |
| `dev/pins/Cubature-cleanroom.jar` | `8447ad306330f053338c5c0dd6f20846dc2ebdfeb6d36a1a9dce93c86f1f46ee` |
| `dev/pins/Cubature-cleanroom-sources.jar` | `290f76f6f95254418b5aeed15d6adb40ae17bbdde0a95a430211d880e2b0d4e3` |

All 83 API class files in that runtime JAR target Java 25. The seven selected
public API/util sources and five relevant implementations match the source
archive, that commit, the then-current HEAD `7c43f694f7e8bc374fb2d2975e1d08f96f6b8346`
and the inspected working files (normalizing only working-copy line endings).
JDK 25 `javap` confirms the required public signatures in the runtime input.
[The preparation receipt](../evidence/world-next-bundle.json) records the checks.

This selects an input for compile/adapter work. It does not establish installed
runtime support. OrthLib's target is its platform lock (`verification/platform.json`:
Cleanroom 0.7.14-alpha, Java 26). Riven's documented
runtime is separately Cleanroom 0.7.9-alpha/Java 26; Cubature's dedicated
`cleanroom/build.gradle` uses a Java 25 toolchain. Its legacy root/API builds
using Java 8 do not set OrthLib's target.

Refresh these hashes and public-source equivalence before implementation.
Do not rebuild, replace or repin Riven's artifact as part of this bundle. If
another Cubature baseline becomes necessary, record the exact new input first.

## Native read path

Use the following public owner contracts. Source references are paths relative
to the Cubature repository root at candidate `9e45a6fa`, except DeferredArrivals
below; their blob identities are in the receipt. Every path is relative to its
repository (orthrus-research/Cubature or orthrus-research/Riven).

1. Bind access to the actual world lifetime and owner thread. Verify
   `ICubicWorld.isCubicWorld/getCubeCache` (`CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubicWorld.java:46`).
   Capture legal Y bounds from
   `IMinMaxHeight.getMinHeight/getMaxHeight` (`CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/IMinMaxHeight.java:39`),
   together with the horizontal native coordinate limit/current border.
   Refresh admission when bounds or the border change; do not use generation
   bounds, `World.getHeight()` or a Y0 fallback.
2. Convert block coordinates to cube coordinates using floor division by 16.
   Read only `ICubeProvider.getLoadedCube` (`CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubeProvider.java:39`).
   Inspected server/client implementations are map lookups
   (server (`src/main/java/io/github/opencubicchunks/cubicchunks/core/server/CubeProviderServer.java:430`),
   client (`src/main/java/io/github/opencubicchunks/cubicchunks/core/client/CubeProviderClient.java:176`)).
3. Reject null, inactive or mismatched cubes using public
   `ICube.isCubeLoaded` (`CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICube.java:256`)
   and `containsBlockPos` (`CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICube.java:195`).
   Current `BlankCube.containsBlockPos` (`src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/BlankCube.java:63`)
   returns false. The adapter must not reference internal placeholder classes.
4. Read the admitted cube through public `ICube.getBlockState(int,int,int)`.
   The inspected implementation (`src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/Cube.java:308`)
   uses resident storage; absent storage represents known AIR. Do not reject
   `isEmpty()` cubes. Never fall back to `World.getBlockState`, `getCube` or
   `getCubeFromBlockCoords` when a loaded read is unavailable.

## Region admission and tests before the next commit

Choose a small immutable region representation after checking endpoint
representability. For example, inclusive integer cell endpoints can represent
the whole `int` block domain without overflowing an exclusive `int` endpoint.
Convert a positive AABB's lower faces with floor and upper faces with
`ceil(max)-1`. Check representability before narrowing. An exclusive face at a
cube boundary must not include the next cube. Apply caller-selected support and
halo with checked arithmetic, then validate the entire expanded domain.

Use long spans and checked products, with explicit cell/cube budgets, before
allocation, iteration or provider reads. Reject over-budget or unrepresentable
ranges rather than clipping them. Visit each required cube at most once; do not
reuse the unbounded native `testForCubes` loops. Owner access must be admitted
before callbacks, and observations must be revalidated before a later action.

| Test family | Required evidence |
| --- | --- |
| Block observations | Known AIR, solid state, missing cube, placeholder, inactive cube and mismatched cube; no loading fallback. |
| Coordinates | Negative seams `-17/-16/-1/0/15/16`, exact upper-face contact and extreme endpoint arithmetic. |
| Full footprint | Feet/head/support and optional halo crossing a cube edge; a present XZ column with absent Y cube remains unavailable. |
| Work bounds | Huge finite, overflowing, nonfinite and unrepresentable regions rejected with zero provider reads; exact budget edge accepted. |
| Lifetime | Wrong-thread access, retirement, unload/replacement and border shrink invalidate admission; no foreign interest is released. |
| Isolation | Adapter absent from base runtime, no Cubature types in core, exact dependency identity and correct Minecraft mappings. |

Run `gradlew.bat build` on the pinned JDK 26, exported-core consumer checks and focused
adapter tests with instrumented owner providers. If qualifying native behavior,
use a fresh project-owned runtime and record it separately from the compile/JVM
checks. Native probes must prove that unavailable reads do not trigger
loading/generation and that resident AIR stays known. Record exact source and
artifact hashes before staging the next implementation commit.

## Arrival completion follows an owner seam

DeferredArrivals at `7c43f694` (`src/main/java/io/github/opencubicchunks/cubicchunks/core/server/DeferredArrivals.java:63`;
not present at candidate `9e45a6fa`, later moved to `core.server.delivery`)
has defer/immediate application/internal tick paths, but no addon request token,
cancellation or completion callback. Column preparation is not whole-body
residency or client delivery. A later arrival bundle needs an owner-reported
outcome bound to the original entity/session/world incarnation. Comparing
coordinates, observing a void setter return or calling `teleportNow` cannot
substitute for that capability.

During preparation, Cubature still had HEAD `7c43f694` with concurrent edits to
`PlayerCubeMap.java` and a new `CubeSender.java`. Refresh those implementations
before planning delivery/completion integration. This task changed neither
Cubature nor Riven and launched no game process.
