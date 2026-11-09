# World compatibility helper candidates

This catalogue identifies **25 candidate groups** where ordinary Minecraft
1.12.2 calls carry assumptions that consumers of tall, deep, sparsely resident
cubic worlds must reconcile. The strongest first family is **bounds,
nonloading observations, full-volume residency and explicit arrival outcomes**.
Safe placement and bounded searches can then use those contracts.

Cubature already corrects many native height assumptions. Existing corrections
below are coverage to reuse; they are not findings that vanilla behavior still
runs unchanged. Remaining slab assumptions in `/spreadplayers`, End Gateways
and beacon scans, and the navigation node identity scheme, merit owner-side
follow-up as well as potential reusable helpers.

This is a candidate list, not an implementation plan or a claim that every
candidate is an active gameplay defect. Proposed helper names are descriptive,
not new public OrthLib APIs. The source identities and any standalone native
class probes are recorded in
[the evidence manifest](../evidence/world-compatibility-candidates.json).

## Scope and evidence

- Native evidence is the exact Cleanroom **0.7.12-alpha** MCP archive used by
  OrthLib's earlier isolated client, SHA-256
  `9af97174609a856c93f98edb3dbeba481d2442c9ecb37fe2f6b05503c659e206`.
  It is decompiled with Vineflower 1.11.2; the derived sources are not
  redistributed. `verification/world_candidates/decompile.py` regenerates them
  byte for byte from the archive and decompiler the evidence manifest
  identifies, and [the native source citations](#native-source-citations) give
  each one's class file, line and enclosing member. These show native code
  **before Cubature transformations**.
- The final Cubature source snapshot is commit
  [`7c43f694`](https://github.com/orthrus-research/Cubature/tree/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346)
  of orthrus-research/Cubature, with a clean working tree; each Cubature
  citation is a permalink into that commit.
  `DeferredArrivals` and its callers are newly committed development code,
  not a stable addon-facing API or a released behavior guarantee. Their actual
  contents were rechecked after the concurrent commit. Exact inspected file
  hashes belong to the evidence manifest.
- The evidenced model is an expanded **Cartesian** vertical domain, cubic
  residency and deferred preparation/delivery. Wrapped coordinates, spherical
  topology and changed gravity are separate hypothetical extensions.
- OrthLib remains Java 25/Cleanroom 0.7.12-alpha. Cubature/Riven's distinct
  documented Cleanroom 0.7.9-alpha/Java 26 runtime lane is not qualified by this
  audit. No Minecraft world,
  client or server was launched for this catalogue, and no Cubature/Riven
  implementation was changed.

Standalone exact-native class probes pass five assertions: packed block-position
aliasing at Y0/4096, signed-Y wrap at 2048 and −2049, and a `NodeProcessor` returning
the same node for `(7,64,11)` and `(7,320,11)`. These execute no bootstrap, world
or Cubature Mixins. They demonstrate the representation/lookup assumptions, not
that a live Cubature path search necessarily reaches both nodes. See
[the standalone probe receipt](../evidence/world-assumption-probes.json).

Priorities express implementation leverage and failure impact: **P0** foundations
needed before trusting arrival/placement; **P1** shared searches or concrete
owner follow-ups; **P2** covered/context-specific systems that need a consumer
before another abstraction is justified.

## Bounds, observation and residency

### W01 (P0) — World bounds and full destination domain

**Entry points:** `World.isOutsideBuildHeight`, `World.getHeight()`,
`WorldProvider.getHeight/getActualHeight`, `WorldBorder.contains`.
Native build bounds are 0 inclusive to 256 exclusive. A native border is an XZ
test, and its AABB test establishes overlap rather than complete containment.
One "height" value cannot establish a valid three-dimensional destination.
[Native bounds][N-World-Bounds], [border][N-Border].

**Coverage:** Cubature supplies min/max bounds, can deliberately fake
`World.getHeight` for compatibility, and distinguishes maximum world and
generation coordinates in its provider. Reuse
[`IMinMaxHeight`][C-MinMax], [world bounds][C-World-Bounds],
[compatibility height][C-World-Height] and [provider height][C-Provider].
Riven's terrain content range is separately recorded from the native world's
saved legal bounds. Its runtime notes record an older mismatched floor causing
void damage below it; terrain presence alone does not establish a legal player
position or void-damage policy. [Runtime bounds distinction][R-Runtime-Bounds].
Native `Entity.onEntityUpdate` kills below Y−64; Cubature already derives that
threshold from `getMinHeight()−64`. That policy threshold is distinct from both
the legal block minimum and the generator's content floor.
[Native void threshold][N-Void], [existing void correction][C-Void].

**Candidate:** immutable minimum-inclusive/maximum-exclusive bounds, separate
generation bounds, and checked composition with a horizontal border and a
consumer's full AABB. Span arithmetic uses `long`; a span is not an allocation
size. Test feet inside but head outside, actual surface Y0, negative minimum,
nonfinite coordinates and extreme coordinate arithmetic.

### W02 (P0) — Nonloading block observations

**Entry points:** `World.getBlockState`, `World.isAirBlock`. A read can load
terrain; native out-of-bounds reads can also return AIR. Cubature's corrected
block read calls `getCube`, so an apparently passive check may synchronously
load or generate. [Native block access][N-Block-Read],
[Cubature block access][C-Block-Read].

**Coverage:** the owning public provider already distinguishes
`getLoadedCube` from `getCube`. [Provider API][C-Cube-Provider].

**Candidate:** nonloading observations that distinguish known block state,
unavailable cube and out-of-bounds. Known air remains a known state. Tests must
prove zero loading/generation on unavailable samples, distinguish resident air
from placeholders and preserve owner-thread admission.

### W03 (P0) — Whole-volume residency and temporary interest

**Entry points:** `World.isBlockLoaded`, `World.isAreaLoaded`,
`ForgeChunkManager.forceChunk`. A loaded XZ column does not establish that an
entity's feet, head and support cells are resident. [Native predicates][N-Loaded].

**Coverage:** Cubature checks cubes, but client
`isAreaLoaded(..., allowEmpty=true)` short-circuits true, while its single-block
predicate can distinguish `BlankCube`. Its public cube provider and
`ICubicWorldServer.forceChunk/unforceChunk` already own residency and tickets.
[Cube predicates][C-Loaded], [cube ticket API][C-Force-Cube].

**Candidate:** conservative region-residency observations and an optional
owner-backed temporary-interest lease. State must distinguish resident,
generated, lit and delivered; placeholder policy is explicit. Cubature owns
ticket acquisition/release and scheduling. A lease releases only its own
identity-safe interest, preserving preexisting/foreign tickets and the same
world incarnation. Test column-present/cube-absent,
head/support crossing seams, cancellation, overlapping leases and world unload.

### W04 (P0) — Collision admission before declaring a landing clear

**Entry points:** `World.getCollisionBoxes`, `World.collidesWithAnyBlock`.
Native collision admission samples loaded state at Y64. An empty collision
result through unavailable cells cannot prove a destination is safe.
[Native collision][N-Collision].

**Coverage:** Cubature's selectable collision correction admits columns and
checks the actual sampled block's loaded state. It still intentionally skips
unavailable block data. [Existing collision correction][C-Collision].

**Candidate:** verify a conservative full AABB footprint and native sample halo,
including required support/headroom, before delegating collision shapes to the
native API. Revalidate admission on the owner thread. Arbitrary mod collision
callbacks may still read or load additional world data; this is not a promise
of side-effect-free native collision. Return
unavailable rather than clear when data is missing. Test tall/wide entities,
slabs, liquids, cube edges, foreign shape providers and unload between
observation and action. Geometry and material policy remain consumer-owned.

## Teleports, arrival and native transfer lifecycles

### W05 (P0) — Teleport request versus server application versus client ACK

**Entry points:** `NetHandlerPlayServer.setPlayerLocation`,
`EntityPlayerMP.setPositionAndUpdate`, `processConfirmTeleport`.
The native void setter mutates position/teleport ID and sends a packet; the
client ACK is a later operation. The development Cubature injection can cancel the
setter and hold the request, leaving the player at the old location after
return. [Native setter][N-Teleport], [ACK][N-Teleport-ACK],
[development interception][C-Deferred-Mixin].

**Candidate:** an explicit request/result contract and post-arrival work,
delegating trustworthy completion to Cubature. A column considered ready is
not proof of collision-volume residency, lighting or client rendering. A helper
cannot synthesize completion by comparing coordinates, and should not silently
force `teleportNow`. [Development arrival policy][C-Deferred].
Test immediate/deferred/same-position requests, frozen relative coordinates,
supersession, timeout, exact-once completion and server-application/ACK ordering.

### W06 (P0) — Arrival requests bound to an entity/session incarnation

**Entry points:** `PlayerList.recreatePlayerEntity`, pending teleport callbacks.
Respawn replaces the player object. The development queue keys work by UUID and later
looks up the current player in that world, without recording the original
entity/session incarnation. This is a static stale-request hazard, not a
reproduced live failure. [Respawn replacement][N-Respawn],
[development queue][C-Deferred].

**Candidate:** request incarnation and latest-request admission using existing
OrthLib `OwnerIdentity`, `ObservedHandle` and `LatestTaskGate` contracts. Cubature
must own actual queue invalidation and completion. Test same-UUID respawn,
reconnect in the same world, dimension transfer, world retirement and request A
completing after request B.

### W07 (P1) — Prepare dimension transfers before native mutation

**Entry points:** `PlayerList.transferPlayerToDimension/transferEntityToWorld`,
`EntityPlayerMP.changeDimension`. Native transfer changes world/dimension,
removes entities and sends respawn state before final placement. Deferring only
the last position setter does not make the enclosing transfer asynchronous.
Provider movement factors, borders, Forge travel veto and `ITeleporter` also
carry native policy. [Transfer sequence][N-Transfer],
[travel veto][N-Change-Dimension].

**Candidate:** an owner-backed destination preflight/transfer plan admitted
before native mutation. Preserve movement-factor ratios and all native travel
events. Test non-8 movement factors, veto, unprepared destination, changed player
incarnation, exactly-once events and cancellation before mutation. Actual player
transfer remains Cubature/Forge ownership.

### W08 (P1) — Safe landing and random teleport search

**Entry points:** `EntityLivingBase.attemptTeleport`,
`ItemChorusFruit.onItemUseFinish`, `EntityEnderPearl.onImpact`.
Native downward support search stops at Y0, and chorus fruit clamps to zero and
actual height. Pearl callers apply effects immediately after the void move,
which matters if an event redirects a target to an unprepared column.
[Native landing][N-Attempt-Teleport], [chorus fruit][N-Chorus],
[pearl caller ordering][N-Pearl].

**Coverage:** Cubature already corrects the minimum/maximum and stops support
search at unavailable cubes. [Landing correction][C-Attempt-Teleport],
[chorus correction][C-Chorus].

**Candidate:** bounded safe-landing search with explicit vertical window,
entity AABB, support/material rules and unavailable/exhausted outcomes; W05
supplies post-arrival effects. Test underground shelves versus surface, negative
Y, high terrain, liquids, tall entities, missing support and finite work.

### W09 (P1) — Respawn and bed destination availability

**Entry points:** `PlayerList.recreatePlayerEntity`,
`EntityPlayer.getBedSpawnLocation`, `BlockBed.getSafeExitLocation`.
Native respawn clearance stops at Y256. Bed resolution and native respawn create
a larger lifecycle than one position update. [Respawn][N-Respawn],
[bed resolution][N-Bed-Spawn], [bed exit][N-Bed-Exit].

**Coverage:** Cubature preloads nearby cube Y offsets and corrects the ceiling.
This is existing synchronous coverage, not proof that a future deferred
generation path has reconciled every respawn step. [Respawn correction][C-Respawn].

**Candidate:** bounded respawn preflight/clearance observation, reusing W03/W08
and the incarnation guard. Keep bed, forced-spawn and respawn event policy
native. Test lost/blocked beds, floor/ceiling seams, forced spawns and player
replacement while preparation is pending.

### W10 (P1) — Command coordinate validation and success reporting

**Entry points:** `CommandTP.execute`, `CommandTeleport.execute`.
Native Y parsing uses ±4096 and command notifications follow the void setter
immediately. [Native command][N-Command-TP]. Cubature already corrects the
coordinate limits in both commands. [TP correction][C-Command-TP],
[teleport correction][C-Command-Teleport].

**Candidate:** destination-world coordinate resolution plus reporting that
explicitly says accepted/pending/applied according to the caller's policy.
Preserve native permissions, parser semantics, relative coordinates and the
completion contract in W05. Test console/entity senders, sender versus
destination world, finite numbers, exact limits and queued-command reporting.

### W11 (P1) — `/spreadplayers` surface selection, owner follow-up

**Entry points:** `CommandSpreadPlayers.Position.getSpawnY/isSafe`.
Exact native code starts at Y256, scans down to zero and returns Y257 when it
finds no support. No corresponding correction was found in the inspected
Cubature source. [Native spread search][N-Spread].

**Candidate:** reuse W08/W14's bounded surface/landing query for opt-in mod
commands. Correcting vanilla `/spreadplayers` itself belongs to Cubature.
Test support only below zero/above 255, all-air columns, unsafe materials,
unavailable cubes and bounded work over many requested positions. This remains
a source-backed candidate until targeted native reproduction.

### W12 (P1) — End Gateway exit and highest-block search, owner follow-up

**Entry points:** `TileEntityEndGateway.findExitPortal/findHighestBlock/`
`findSpawnpointInChunk`. Native highest-block search begins at 255; fallback exit
height is 75. The existing compatibility mixin clamps a negative top-filled
segment to zero and loads cube Y0 through 15, without replacing that native
highest-block loop. [Native gateway][N-Gateway],
[existing gateway correction][C-Gateway].

**Candidate:** bounded column/landing search and explicit target-region
availability. Actual gateway repair stays in Cubature. Test End terrain entirely
below zero/above 255, empty legacy slab, missing target cubes and world-edge
clearance without generating an unrelated 0–255 region.
This matters when the End or custom destination actually uses a cubic world;
the current Riven overworld profile alone does not reproduce it.

### W13 (P2) — Portal search windows and whole-frame availability

**Entry points:** `Teleporter.placeInExistingPortal/makePortal`,
`BlockPortal.Size`. Native scans and fallback placement contain floor-zero and
70..height−10 assumptions. Cubature already replaces placement/creation scans
with local ±128 searches and corrects portal-frame limits. [Native teleporter][N-Portal],
[portal search correction][C-Portal], [frame correction][C-Portal-Frame].

**Candidate:** checked, world-clipped search windows and whole-frame residency
admission shared by consumers. Do not copy the portal engine into OrthLib.
Test negative/high portal Y, extreme window arithmetic, a frame crossing bounds,
partially unavailable frames and candidates outside a configured search budget.

## Coordinates, surfaces and bounded spatial queries

### W14 (P1) — Surface height must name a purpose and reference Y

**Entry points:** `World.getHeight(x,z)`, `getTopSolidOrLiquidBlock`,
`Chunk.getHeightValue/getPrecipitationHeight`. Native unloaded-column height
returns zero, which is also a valid elevation. A global opacity/precipitation
top does not identify a nearby cave floor or safe feet position.
[Native height][N-Column-Height].

**Coverage:** Cubature's top-solid query scans below precipitation height. The
public column API accepts a reference Y, but the inspected implementation
currently returns the same top/staging result regardless of that reference.
[World surface scan][C-Surface], [column API][C-Column-API],
[column implementation][C-Column-Height].

**Candidate:** bounded reference-Y surface queries naming opacity top,
precipitation top, solid support or safe feet position. Test actual Y0 versus
unknown, stacked caves, transparent blocks, fluid policy and no suitable surface
inside the requested vertical band.

### W15 (P0) — Full-coordinate identity and explicit compact-codec limits

**Entry points:** `BlockPos.toLong/fromLong`, `ChunkPos.asLong`, consumer cache
and saved-position keys. Native packed block positions provide only 12 signed
Y bits; Y and Y+4096 can alias. XZ chunk keys intentionally omit Y.
[Packed position][N-BlockPos], [chunk key][N-ChunkPos].
The signed-Y codec domain is −2048 through 2047. Riven's currently configured
`[-1664,384)` band fits it, so this is a custom/future-height and codec-domain
risk, not proof that current Riven positions already alias.

**Coverage:** Cubature extends `PacketBuffer` position encoding with a sentinel
and extra Y value. That fixes the owning wire path, not arbitrary direct
`BlockPos.toLong` keys or NBT longs. [Packet correction][C-Position-Packet].

**Candidate:** full-coordinate immutable identity for consumer-owned caches and
versioned three-int codecs for consumer-owned storage. Include dimension/world
incarnation where identity requires it; compact codecs must reject values beyond
their declared range. Native integer X/Y/Z NBT helpers can already encode full
positions: [`NBTUtil.createPosTag/getPosFromTag`][N-NBT-Pos].
Test Y−2049/−2048/2047/2048, Y versus Y+4096, equal XZ/different Y,
negative seams and data-version migration. Do not replace Cubature's protocol.

### W16 (P1) — Navigation nodes need full coordinate identity, owner follow-up

**Entry points:** `PathPoint.makeHash`, `NodeProcessor.openPoint`.
The hash retains only the low eight Y bits, and `openPoint` uses the resulting
integer as the sole `IntHashMap` lookup identity. Same XZ at Y and Y+256 can
therefore resolve to one node in that map. No corresponding correction was
found in the inspected Cubature source. [Hash][N-PathPoint],
[node lookup][N-NodeProcessor].

**Candidate:** collision-safe full XYZ keys for consumer search structures,
with explicit bounds for any compact representation. A native node-map repair
belongs to Cubature. A hash collision alone is not evidence that every high-Y
path fails: reproduce one search spanning both positions. Test negative Y,
256-separated nodes, both coordinates returned intact and one search's full
admission domain. Three arbitrary 32-bit axes cannot all fit losslessly in 64 bits.

### W17 (P1) — Sparse section access instead of a 16-section array

**Entry points:** `Chunk.getBlockStorageArray/setStorageArrays`.
Native sections are a fixed 16-element facade indexed from Y0. Direct consumers
can miss or misindex deep/high cubes. [Native section arrays][N-Chunk-Arrays].

**Coverage:** Cubature bridges internal accesses to cube storage while facade
entries remain limited to indices 0..15; replacing storage arrays on cubic
columns is explicitly rejected. Public `IColumn` already exposes loaded cubes.
[Cube-backed storage][C-Chunk-Storage], [replacement rejection][C-Set-Storage],
[column API][C-Column-API].

**Candidate:** sparse read-only section traversal over an explicit Y window and
loading policy. Test negative/high cubes, empty storage, sparse gaps and a very
large configured height without allocating a world-height-sized array.
Storage ownership and writes remain native.

### W18 (P1) — Entity queries instead of raw vertical section lists

**Entry points:** `Chunk.getEntityLists`, native AABB entity-query methods.
Vanilla exposes 16 entity lists and clamps section indices. Raw consumers can
miss entities outside that slab. [Native entity facade][N-Entity-Lists].

**Coverage:** Cubature already implements ordinary AABB entity queries through
cube containers. [Cube-backed entity queries][C-Entity-Queries].

**Candidate:** prefer corrected `World.getEntitiesWithinAABB` first; add bounded
query/snapshot helpers only for a concrete consumer that otherwise scans raw
lists. Test entities at different Y in the same XZ column, deduplication,
unloaded cubes, live mutation and caller-owned filtering. OrthLib does not
maintain a second entity index.

### W19 (P1) — Region admission, sparse traversal and cache budgets

**Entry points:** `BlockPos.getAllInBox/getAllInBoxMutable`,
`World.isAreaLoaded`, `ChunkCache` constructors and reads,
`CommandFill.execute` and `CommandClone.execute`. Whole-column loops
become enormous in tall worlds. Vanilla caches eagerly obtain XZ chunks;
cubic rectangular caches can allocate and obtain every cube in a 3D volume.
[Native box iteration][N-Block-Iteration], [native cache][N-ChunkCache].

**Coverage:** Cubature has sparse loaded-cube iteration and corrected cube
tests. Its selectable cache uses `Cube[dx][dy][dz]`, invokes `getCube` and can
return air for missing/out-of-view data. [Cube cache][C-ChunkCache],
[cube iteration][C-Cube-Iteration].

The native fill/clone commands multiply region dimensions in an `int` before
checking their 32,768-block limit. Expanded vertical ranges increase the useful
input space in which a product can overflow. Cubature already corrects their
height admission, and fill's residency checks, in the inspected mixins; no
checked-volume correction was found there. This is a static admission-risk
candidate, not a reproduced command failure.
[Fill volume][N-Fill-Volume], [clone volume][N-Clone-Volume],
[fill correction][C-Fill], [clone height correction][C-Clone].

**Candidate:** checked region-volume admission, sparse views or detached
snapshots with unavailable-cell metadata, and resumable budgeted traversal.
Reject excessive work before allocation, iteration or loading. Test overflowing
coordinate differences/products, long thin volumes, cancellation and unloaded
gaps. This is not a replacement native `ChunkCache` or a new scheduler.


### W20 (P1) — Loaded-only ray queries with explicit exhaustion

**Entry point:** `World.rayTraceBlocks`. Native traversal reads block states and
has a fixed 200-step limit. Cubature's corrected block access can load terrain;
no raytrace-specific correction was found. A long ray or unavailable region
cannot safely be interpreted as an unobstructed miss. [Native ray trace][N-Ray].

**Candidate:** bounded loaded-only ray observations distinguishing hit, miss,
unavailable and budget exhaustion, while delegating each block's collision shape
to the native API. Test rays over 200 cell steps, an unavailable cube before a
later obstruction, negative-Y seams, zero-length/invalid rays and custom shapes.

## Higher-level systems and context watchlist

### W21 (P1) — Bounded navigation search and residency footprints

**Entry points:** `PathNavigateGround.getPathToPos`,
`WalkNodeProcessor.getStart/getSafePoint`,
`PathNavigate.getPathToPos/getPathToEntityLiving/pathFollow`.
Native ground searches use zero and world-height bounds and create spatial
caches. [Ground search][N-Path-Ground], [walk search][N-Walk].

**Coverage:** Cubature already corrects vertical bounds and unloaded samples.
Its selectable navigation optimization supplies 3D cache regions and a 256-axis
cap, but defaults false; that cap cannot be assumed active for all worlds.
[Ground correction][C-Path-Ground], [walk correction][C-Walk],
[optional cache logic][C-PathNavigate], [default setting][C-Path-Config].

**Candidate:** reuse W08/W19's bounded searches and checked footprints for
consumer planning. Keep pathfinding, passability and door/swim behavior native.
Test all-air/all-solid columns, distant vertical targets, unloaded support,
negative fractional positions and both optimizer settings.

### W22 (P1) — Beacon beams and vertical effect queries, owner follow-up

**Entry points:** `TileEntityBeacon.updateSegmentColors/addEffectsToPlayers`,
`BlockBeacon.updateColorAsync`. Native beam scanning stops at 256, the effect
box expands by `world.getHeight`, and async descent uses zero.
[Native beacon][N-Beacon], [native async descent][N-Beacon-Async].

**Coverage:** the inspected beacon correction adjusts the lower base limit;
the async correction uses cached cubes and stops at unavailable data/sky
obstruction. No correction of the native upper beam limit was found.
[Base correction][C-Beacon], [async correction][C-Beacon-Async].

**Candidate:** bounded vertical occlusion/beam queries and continuation cursors
shared by mod machines/scanners. Native beacon effects and missing corrections
stay with Cubature. Test an obstructing roof/stained glass above 256, negative-Y
beacon, long loaded column, unload during continuation and very large effect
regions. Targeted gameplay reproduction remains pending.

### W23 (P2) — Local biome, precipitation surface and depth are different facts

**Entry points:** `World.getBiome`, `EntitySnowman.onLivingUpdate`,
`EntityRenderer.renderRainSnow/updateFogColor`.
Native weather/entity paths can sample a biome at Y0 or use absolute Y for void
fog. A deep local biome, the precipitation surface and depth beneath it can
legitimately differ. [Snowman biome][N-Snowman], [rain biome][N-Rain],
[void fog][N-Fog].

**Coverage:** Cubature already corrects local snowman biome, rain-surface biome
and cubic void-fog factor. [Snowman correction][C-Snowman],
[rain correction][C-Rain], [fog correction][C-Fog].

**Candidate:** an explicitly purposed environment observation only if consumers
need several facts together: local biome, surface elevation, depth and sky
visibility. A wrapper around `World.getBiome(realPosition)` alone adds little.
Test same XZ/different underground biomes, snow above a hot deep layer,
precipitation above a cavern and unavailable surface evidence. Rendering and
shader behavior remain native/consumer-owned.

### W24 (P2) — Resident, tickable and surface-column domains

**Entry points:** `WorldEntitySpawner.findChunksForSpawning/`
`getRandomChunkPosition`, `WorldServer.updateBlocks`.
Native spawning samples Y from zero to column height; block ticks and weather
also use different domains. [Native spawn sample][N-Spawner].

**Coverage:** Cubature installs cube-aware spawning and samples within cubes.
It separates column weather from player/forced tickable cubes and deduplicates
tick work. [Spawner correction][C-Spawner], [cube sample][C-Cube-Spawner],
[tick domains][C-Ticks].

**Candidate:** explicit domain selection for consumer queries/sampling, reusing
W03/W19. Add no spawn rules, mob-cap engine or competing tick scheduler.
Test players separated vertically in one column, forced cubes without players,
unsent/unloaded cubes and a cube present in multiple demand sets.

### W25 (P2) — Camera-relative vertical windows for overlays and selectors

**Entry points:** `ViewFrustum.setCountChunksXYZ/getRenderChunk`,
`RenderGlobal.renderWorldBorder`. Native rendering assumes 16 vertical sections
and a 0–256 border extent. [Native view window][N-ViewFrustum].

**Coverage:** Cubature already corrects vanilla vertical rendering and the
border; optional renderer integrations have their own floor/section handling.
[View correction][C-ViewFrustum], [border rendering correction][C-RenderGlobal].

**Candidate:** a pure bounded camera-relative vertical-window calculation for
consumer minimaps, inspectors and selectors, if needed. OrthLib does not take
ownership of terrain sections or GL state. Test negative section boundaries,
large camera Y, overflow in section counts and each renderer integration
separately. A plain `AxisAlignedBB` is not intrinsically invalid in a tall world.

## First helper family and implementation gate

The first coherent proposal combines W01–W06: bounds, nonloading observations,
conservative residency/collision admission, and owner-reported arrival results
bound to an incarnation. W08/W14/W19/W20 then share explicit vertical windows,
query budgets and unavailable/exhausted outcomes. Many later rows can use that
family without creating a separate API for every native method.

Keep immutable coordinates, bounds, plans, result states and budgets in
loader-independent core. Minecraft adapters can delegate to native collision,
material and event APIs. A separately qualified optional Cubature adapter can
reuse its existing provider/ticket interfaces. Cube scheduling, generation,
lighting, authoritative completion, packet delivery and actual transfer remain
with their owners. The development queue currently lacks an explicit completion
handle; that capability must be designed with Cubature before OrthLib promises
one.

Before promoting any row to implementation:

1. Name a real consumer and its required semantics, including loading policy.
2. Refresh the exact owner revision and confirm the gap is still present.
3. Reuse a sufficient shipped/native/owner API before proposing a hook.
4. Reproduce remaining native gaps in isolated cases; keep source inspection,
   standalone class probes and actual world behavior distinct.
5. State budget, thread, incarnation, cancellation and resource-lease behavior.
6. Qualify the selected optional integration/runtime separately; no compatibility
   range follows from a shared class name or an older successful build.

No production implementation is included by this catalogue. The source-backed
owner follow-ups W11, W12, W16 and W22 are particularly useful targeted
reproduction tasks; they are not authorization to patch the entire engine.

## Native source citations

Lines in the Vineflower 1.11.2 decompilation of the Cleanroom 0.7.12-alpha
MCP archive above; `verification/world_candidates/decompile.py` regenerates
it and `catalogue.py` checks every row.

| Citation | Class file | Line | Member |
| --- | --- | --- | --- |
| N-Attempt-Teleport | `net/minecraft/entity/EntityLivingBase.java` | 2356 | `EntityLivingBase#attemptTeleport(double, double, double)` |
| N-Beacon | `net/minecraft/tileentity/TileEntityBeacon.java` | 81 | `TileEntityBeacon#addEffectsToPlayers()` |
| N-Beacon-Async | `net/minecraft/block/BlockBeacon.java` | 114 | `BlockBeacon#updateColorAsync(World, BlockPos)` |
| N-Bed-Exit | `net/minecraft/block/BlockBed.java` | 207 | `BlockBed#getSafeExitLocation(World, BlockPos, int)` |
| N-Bed-Spawn | `net/minecraft/entity/player/EntityPlayer.java` | 1452 | `EntityPlayer#getBedSpawnLocation(World, BlockPos, boolean)` |
| N-Block-Iteration | `net/minecraft/util/math/BlockPos.java` | 165 | `BlockPos#getAllInBox(BlockPos, BlockPos)` |
| N-Block-Read | `net/minecraft/world/World.java` | 767 | `World#getBlockState(BlockPos)` |
| N-BlockPos | `net/minecraft/util/math/BlockPos.java` | 154 | `BlockPos#toLong()` |
| N-Border | `net/minecraft/world/border/WorldBorder.java` | 26 | `WorldBorder#contains(BlockPos)` |
| N-Change-Dimension | `net/minecraft/entity/player/EntityPlayerMP.java` | 549 | `EntityPlayerMP#changeDimension(int, ITeleporter)` |
| N-Chorus | `net/minecraft/item/ItemChorusFruit.java` | 25 | `ItemChorusFruit#onItemUseFinish(ItemStack, World, EntityLivingBase)` |
| N-Chunk-Arrays | `net/minecraft/world/chunk/Chunk.java` | 67 | `Chunk#storageArrays` |
| N-ChunkCache | `net/minecraft/world/ChunkCache.java` | 22 | `ChunkCache#<init>(World, BlockPos, BlockPos, int)` |
| N-ChunkPos | `net/minecraft/util/math/ChunkPos.java` | 14 | `ChunkPos#<init>(BlockPos)` |
| N-Clone-Volume | `net/minecraft/command/CommandClone.java` | 49 | `CommandClone#execute(MinecraftServer, ICommandSender, String[])` |
| N-Collision | `net/minecraft/world/World.java` | 1150 | `World#getCollisionBoxes(Entity, AxisAlignedBB, boolean, List<AxisAlignedBB>)` |
| N-Column-Height | `net/minecraft/world/World.java` | 649 | `World#getHeight(int, int)` |
| N-Command-TP | `net/minecraft/command/CommandTP.java` | 55 | `CommandTP#execute(MinecraftServer, ICommandSender, String[])` |
| N-Entity-Lists | `net/minecraft/world/chunk/Chunk.java` | 1161 | `Chunk#getEntityLists()` |
| N-Fill-Volume | `net/minecraft/command/CommandFill.java` | 58 | `CommandFill#execute(MinecraftServer, ICommandSender, String[])` |
| N-Fog | `net/minecraft/client/renderer/EntityRenderer.java` | 1642 | `EntityRenderer#updateFogColor(float)` |
| N-Gateway | `net/minecraft/tileentity/TileEntityEndGateway.java` | 175 | `TileEntityEndGateway#findExitPortal()` |
| N-Loaded | `net/minecraft/world/World.java` | 238 | `World#isBlockLoaded(BlockPos, boolean)` |
| N-NBT-Pos | `net/minecraft/nbt/NBTUtil.java` | 165 | `NBTUtil#getPosFromTag(NBTTagCompound)` |
| N-NodeProcessor | `net/minecraft/pathfinding/NodeProcessor.java` | 33 | `NodeProcessor#openPoint(int, int, int)` |
| N-Path-Ground | `net/minecraft/pathfinding/PathNavigateGround.java` | 38 | `PathNavigateGround#getPathToPos(BlockPos)` |
| N-PathPoint | `net/minecraft/pathfinding/PathPoint.java` | 46 | `PathPoint#makeHash(int, int, int)` |
| N-Pearl | `net/minecraft/entity/item/EntityEnderPearl.java` | 106 | `EntityEnderPearl#onImpact(RayTraceResult)` |
| N-Portal | `net/minecraft/world/Teleporter.java` | 82 | `Teleporter#placeInExistingPortal(Entity, float)` |
| N-Rain | `net/minecraft/client/renderer/EntityRenderer.java` | 1432 | `EntityRenderer#renderRainSnow(float)` |
| N-Ray | `net/minecraft/world/World.java` | 791 | `World#rayTraceBlocks(Vec3d, Vec3d, boolean, boolean, boolean)` |
| N-Respawn | `net/minecraft/server/management/PlayerList.java` | 465 | `PlayerList#recreatePlayerEntity(EntityPlayerMP, int, boolean)` |
| N-Snowman | `net/minecraft/entity/monster/EntitySnowman.java` | 97 | `EntitySnowman#onLivingUpdate()` |
| N-Spawner | `net/minecraft/world/WorldEntitySpawner.java` | 164 | `WorldEntitySpawner#getRandomChunkPosition(World, int, int)` |
| N-Spread | `net/minecraft/command/CommandSpreadPlayers.java` | 324 | `CommandSpreadPlayers#getSpawnY(World)` |
| N-Teleport | `net/minecraft/network/NetHandlerPlayServer.java` | 550 | `NetHandlerPlayServer#setPlayerLocation(double, double, double, float, float)` |
| N-Teleport-ACK | `net/minecraft/network/NetHandlerPlayServer.java` | 379 | `NetHandlerPlayServer#processConfirmTeleport(CPacketConfirmTeleport)` |
| N-Transfer | `net/minecraft/server/management/PlayerList.java` | 568 | `PlayerList#transferPlayerToDimension(EntityPlayerMP, int, ITeleporter)` |
| N-ViewFrustum | `net/minecraft/client/renderer/ViewFrustum.java` | 53 | `ViewFrustum#setCountChunksXYZ(int)` |
| N-Void | `net/minecraft/entity/Entity.java` | 457 | `Entity#onEntityUpdate()` |
| N-Walk | `net/minecraft/pathfinding/WalkNodeProcessor.java` | 40 | `WalkNodeProcessor#getStart()` |
| N-World-Bounds | `net/minecraft/world/World.java` | 225 | `World#isOutsideBuildHeight(BlockPos)` |

[N-World-Bounds]: #native-source-citations
[N-Border]: #native-source-citations
[N-Block-Read]: #native-source-citations
[N-Loaded]: #native-source-citations
[N-Collision]: #native-source-citations
[N-Teleport]: #native-source-citations
[N-Teleport-ACK]: #native-source-citations
[N-Respawn]: #native-source-citations
[N-Transfer]: #native-source-citations
[N-Change-Dimension]: #native-source-citations
[N-Attempt-Teleport]: #native-source-citations
[N-Chorus]: #native-source-citations
[N-Pearl]: #native-source-citations
[N-Bed-Spawn]: #native-source-citations
[N-Bed-Exit]: #native-source-citations
[N-Command-TP]: #native-source-citations
[N-Spread]: #native-source-citations
[N-Gateway]: #native-source-citations
[N-Portal]: #native-source-citations
[N-Column-Height]: #native-source-citations
[N-BlockPos]: #native-source-citations
[N-ChunkPos]: #native-source-citations
[N-NBT-Pos]: #native-source-citations
[N-PathPoint]: #native-source-citations
[N-NodeProcessor]: #native-source-citations
[N-Chunk-Arrays]: #native-source-citations
[N-Entity-Lists]: #native-source-citations
[N-Block-Iteration]: #native-source-citations
[N-ChunkCache]: #native-source-citations
[N-Ray]: #native-source-citations
[N-Path-Ground]: #native-source-citations
[N-Walk]: #native-source-citations
[N-Beacon]: #native-source-citations
[N-Beacon-Async]: #native-source-citations
[N-Snowman]: #native-source-citations
[N-Rain]: #native-source-citations
[N-Fog]: #native-source-citations
[N-Spawner]: #native-source-citations
[N-ViewFrustum]: #native-source-citations
[N-Void]: #native-source-citations
[C-MinMax]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/IMinMaxHeight.java#L39
[C-Cube-Provider]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubeProvider.java#L38
[C-Force-Cube]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubicWorldServer.java#L69
[C-Column-API]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/IColumn.java#L60
[C-World-Bounds]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld_HeightLimits.java#L97
[C-World-Height]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java#L242
[C-Provider]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorldProvider.java#L75
[C-Block-Read]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java#L313
[C-Loaded]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld_HeightLimits.java#L180
[C-Collision]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/selectable/common/MixinWorld_SlowCollisionCheck.java#L58
[C-Deferred-Mixin]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinNetHandlerPlayServer_DeferredArrival.java#L32
[C-Deferred]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/server/DeferredArrivals.java#L53
[C-Attempt-Teleport]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinEntityLivingBase.java#L59
[C-Chorus]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinItemChorusFruit.java#L43
[C-Respawn]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core_sided/vanilla/common/MixinPlayerList_Vanilla_Sided.java#L62
[C-Command-TP]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/noncritical/common/command/MixinCommandTP.java#L83
[C-Command-Teleport]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/noncritical/common/command/MixinCommandTeleport.java#L67
[C-Gateway]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinTileEntityEndGateway.java#L49
[C-Portal]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinTeleporter.java#L71
[C-Portal-Frame]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinBlockPortal_Size_HeightLimits.java#L45
[C-Surface]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java#L327
[C-Column-Height]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinChunk_Column.java#L180
[C-Position-Packet]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinPacketBufferBlockPosWrite.java#L48
[C-Chunk-Storage]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinChunk_Cubes.java#L151
[C-Set-Storage]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinChunk_Cubes.java#L942
[C-Entity-Queries]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinChunk_Cubes.java#L803
[C-ChunkCache]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/selectable/common/MixinChunkCache.java#L70
[C-Cube-Iteration]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java#L201
[C-Path-Ground]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinPathNavigateGround.java#L55
[C-Walk]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinWalkNodeProcessor_HeightLimit.java#L49
[C-PathNavigate]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/selectable/common/MixinPathNavigate.java#L61
[C-Path-Config]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/CubicChunksMixinConfig.java#L236
[C-Beacon]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/noncritical/common/MixinTileEntityBeacon.java#L37
[C-Beacon-Async]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinBlockBeaconAsyncUpdate.java#L69
[C-Snowman]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinEntitySnowman_MeltBiome.java#L24
[C-Rain]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/client/MixinEntityRenderer_RainBiome.java#L24
[C-Fog]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/client/MixinWorldProvider.java#L57
[C-Spawner]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorldEntitySpawner.java#L50
[C-Cube-Spawner]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/world/CubeWorldEntitySpawner.java#L248
[C-Ticks]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorldServer.java#L276
[C-ViewFrustum]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/client/MixinViewFrustum_RenderHeightFix.java#L48
[C-RenderGlobal]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/client/MixinRenderGlobal.java#L198
[N-Fill-Volume]: #native-source-citations
[N-Clone-Volume]: #native-source-citations
[C-Fill]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/noncritical/common/command/MixinCommandFill.java#L73
[C-Clone]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/noncritical/common/command/MixinCommandsHeightLimits.java#L45
[C-Void]: https://github.com/orthrus-research/Cubature/blob/7c43f694f7e8bc374fb2d2975e1d08f96f6b8346/src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinEntity_DeathFix.java#L48
[R-Runtime-Bounds]: https://github.com/orthrus-research/Riven/blob/b8ffcfd06e724ff11d7b2ff467c612bfbadef322/docs/RUNTIME.md#L24
