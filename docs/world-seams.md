# World caller and provider audit

The refreshed sources establish demand for complete loaded-only diagnostics and
bounded vertical queries. They expose a sufficient public Cubature reader seam
for an optional adapter. The subsequent [installed qualification](world-native-validation.md)
passes W0/W1/W2 within its exact optional-provider scope; the source audit below
records the earlier requirements, not a new native execution. W3 lacks
authoritative owner completion and an adopter. U1 lacks a named consumer gap.

## Exact inspected inputs

[Source capture](../evidence/world-seams/source-20261106.json) records every
inspected file's SHA-256, source/artifact identity and before/after worktree
status. The capture is read-only and changed no owner source. Both worktrees
were clean, and their heads and relevant file hashes remained stable during
capture on 6 November 2026.

| Input | Identity |
| --- | --- |
| Riven | [`6be08046`](https://github.com/orthrus-research/Riven/tree/6be08046b6111ba2bb0295f3e98b50d1eb5f39f7) of orthrus-research/Riven |
| Cubature | [`70ed8b18`](https://github.com/orthrus-research/Cubature/tree/70ed8b18022f34476678f4222ec7b8a85a31bc01) of orthrus-research/Cubature |
| Owner lock | Riven [`dev/cc.lock.json`](https://github.com/orthrus-research/Riven/blob/6be08046b6111ba2bb0295f3e98b50d1eb5f39f7/dev/cc.lock.json); SHA-256 `9e1a9f772af239fdb0a15446d95d6ffc57c8a4042f5429cd0622a7bd80cc5e38` |
| Cubature binary | Riven `dev/pins/Cubature-cleanroom.jar` (a build output); 1,125,087 bytes; SHA-256 `8d8d56b1e04f957488f50c9c68d6952f01a04531c94c662a0f1742f83939a826` |
| Cubature sources | Riven `dev/pins/Cubature-cleanroom-sources.jar`; SHA-256 `97f56d6c752dc2e8e57aaebd1f9541fa1048fd7f56e89d8279e50ab346d93063` |

`evidence/world-seams/capture.py --check` regenerates this record from those
commits (read with `git show` from sibling checkouts) and the pinned JARs.

All 16 selected Cubature Java files match the pinned sources archive after line
ending normalization. The binary declares `ModType: CRL` and implementation
version `1.12.2-0.1.4.0`; ordinary class versions include 52.0 and 69.0. Those
describe an external dependency's bytes, not an OrthLib compatibility lane.
OrthLib's own source, tests, tools and runtime remain Java 26 only.

Riven's current `docs/RUNTIME.md` selects Cleanroom 0.7.9-alpha. OrthLib's
[platform lock](../verification/platform.json) selects 0.7.14-alpha and exact
Temurin 26.0.2.1+1. Historical Riven runtime evidence cannot qualify the pinned
owner on this OrthLib target. Owner sources were inspected without builds or
launches. Any later native receipt must identify the exact adapter, owner JAR,
runtime target and fixtures separately.

## W1: complete loaded observations

The real caller is `RivenCommand.trees` in
`src/main/java/cc/orthrus/riven/RivenCommand.java`:

- Lines 158–178 promise a loaded-cube diagnostic, check only the ground and
  ground+48 endpoints, then read ground-4 through ground+47. A missing middle
  cube and the lower four cells are not admitted by those endpoint checks.
- The site-grown check at line 202 ignores unavailable log cells, so incomplete
  observation can still be classified as grown.
- `cover` at line 235 checks endpoint residency; its neighbor read at `y-1` can
  extend beyond the admitted edge. `boulders` at line 423 admits a sender-height
  endpoint before reading a site's vertical footprint.
- `digest` at line 544 already checks every cube Y in its footprint at line 576.
  This is a useful owner-side pattern, while checked footprint arithmetic and
  explicit typed unavailable results remain reusable concerns.
- `animals` at line 483 ultimately reaches `FirstAnimals.fits` and a native
  `WorldEntitySpawner` callback. Foreign material/shape policy remains consumer
  work; residency does not prove that arbitrary callbacks stay nonloading.

The minimum shared contract is full XYZ identity, integer-domain half-open
bounds, checked volume arithmetic and complete synchronous capture. It needs
no retained residency lease, tickets, async scheduling or invented global world
revision. `WorldObservations` implements this pure contract under the
[registered W1 profile](acceptance/w0-world.md). The 52-cell tree fixture includes
known air, lower and middle gaps, placeholders and world replacement. No Riven
command or dependency was changed.

## Sufficient public owner seam

The shipped loader owns lifecycle/thread and resource contracts, but does not
own this optional cubic provider's resident XYZ map. The owner API is the
narrowest sufficient observation seam:

| Source | Observed behavior and consequence |
| --- | --- |
| `CubicChunksAPI/.../world/ICubeProvider.java` | Public `getLoadedCube(int,int,int)`/`CubePos` lookup. Prefer it to a new OrthLib Mixin or loading accessor. |
| `core/server/CubeProviderServer.java:335` | Loaded lookup directly reads `cubeMap.get(x,y,z)`. |
| `core/client/CubeProviderClient.java:176` | Loaded lookup directly reads `cubeMap.get(x,y,z)`. Its `getCube` at line 163 can substitute `blankCube`, so that method is unsuitable for known-state classification. |
| `CubicChunksAPI/.../world/ICube.java` and `core/world/cube/Cube.java:308` | Public state read goes directly to local storage. A resident cube with no allocated storage represents known air. |
| `core/world/cube/BlankCube.java` | Placeholder reads return air. Reject the placeholder before state access so unknown terrain cannot become known air. |
| `CubicChunksAPI/.../world/IMinMaxHeight.java` | Owner min/max heights are inclusive/exclusive. Use the actual owner domain instead of compatibility-oriented `World.getHeight`. |
| `core/asm/mixin/core/common/MixinWorld_HeightLimits.java:181` | Area-loaded logic includes a client `isRemote && allowEmpty` shortcut. It cannot prove complete volume readiness. The single-cell check at line 211 rejects `BlankCube` only when `allowEmpty` is false. |
| `core/asm/mixin/core/common/MixinWorld.java:294` | Ordinary block access reaches `getCube`, whose owner behavior can load/generate. It is not the admitted reader. |
| `core/asm/mixin/selectable/common/MixinWorld_CollisionCheck.java` | Direct resident storage access can be followed by shape/event callbacks. Those callbacks may read neighbors; this is not evidence for a strict detached-state query. |

Residency is the fact needed by the selected diagnostics. Generated, populated,
lit, client-delivered and safe-to-mutate are distinct owner facts. The adapter
must not invent one combined ready flag or obtain missing state by loading it.
The captured `OwnerIdentity` detects world replacement; it is not a per-block
version. Owner-thread nonreentrant execution must exclude mutation during the
operation. A later action must revalidate its own relevant footprint.

The preregistered native gate below is now covered by the exact optional
[Cubature qualification](world-native-validation.md) on the selected target,
with installed server and detached-client scope. Its requirements were to
instrument real client/server lookups and prove zero calls to
loading/generation paths for missing, placeholder and resident cubes. Exercise
ordinary edits, cube unload/replacement, world retirement, wrong-thread calls,
negative seams and high Y. Client parity is required only if that adapter claims
client support. A pure provider counter proves the core callback budget, not the
owner's internal behavior. The audit and adapter add no Mixin.

## W2: bounded vertical support query

`core/asm/mixin/fixes/common/MixinPathNavigateGround.java:54–101` is a real ordered
consumer: its downward air and upward solid searches intend to stop at unloaded
blocks. The first state read at line 57 occurs before loaded admission; the read
at line 83 can follow an unresolved interval. These are precise opportunities
for the same nonloading reader to supply a bounded ordered query.

The [W2 profile](acceptance/w2-support-query.md) admits one query with explicit
reference Y, direction and finite count. `VerticalQuery` results distinguish
first match, complete miss, unavailable, outside, exhausted, cancelled and
stale. First match requires a complete known prefix; a miss requires the whole
window. The predicate sees detached immutable state only. Read and predicate
counts have separate limits, with constant retained state and no continuation.

Navigation target selection, support/material classification and fallback after
an unresolved interval remain owner policy. No Cubature navigation source was
changed. Ray/AABB searches, collision callbacks and a generic search engine have
not been justified by this caller and are not part of the implementation.

## W3: authoritative completion and adopter still missing

The refreshed `core/server/delivery/DeferredArrivals.java` exposes a UUID-keyed
queue at line 62, boolean admission at line 74 and queue presence at line 135.
It does not expose a request token, cancellation result, application callback or
observer acknowledgement for an OrthLib request.

The tick path resolves the current player by UUID at line 158 rather than
binding the original connection incarnation. It removes a request at line 167
before applying native position setters at line 172. A timeout after 600 ticks
can force application despite readiness not being satisfied. Queue disappearance
or timeout therefore cannot prove no effect, application or acknowledgement.

`MixinNetHandlerPlayServer_DeferredArrival` intercepts position changes and keeps
pending corrections. The vanilla-client mixin's acknowledgement handling at
lines 212–231 tracks positional offsets; it does not expose request-scoped owner
completion. `CubeProviderServer.java:758–761` readiness can prepare/generate
columns and is not a complete collision or client-delivery proof.

No Riven `src` adopter of the arrival/defer/`teleportNow` path was found in this
inspection. W3 remains conditional. Promotion requires both a named consumer
and an owner-supported request identity/application/completion protocol with
defined failure, timeout, disconnect and acknowledgement effects. Polling
`holds`, comparing positions or wrapping `teleportNow` cannot fill that gap.
Do not implement a second movement owner to manufacture completion evidence.

## U1: text demand remains unestablished

The selected Cleanroom release ships Kirino
`9d446db2deaa505d5dd66b488a1af8c385ff27de`; its exact release relationship and
source comparison are recorded in [P0 API seams](p0-api-seams.md). The inspected
`SimpleTextRuntime` already supplies paired measurement/drawing, paragraph and
styled text entry points. `McTtfFontManager` owns the buffers returned from its
resource sources. Its native face/reload ownership must remain intact.

[Text source capture](../evidence/world-seams/text-source-20261106.json) records
four selected-commit object hashes. These were read with `git show` from
`reference/Cleanroom/module/kirino`; that clean worktree remains at historical
HEAD `4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6`. It was not repointed. The selected
`SimpleTextRuntime`, `McTtfFontManager`, text usage document and `KirinoClientCore`
bytes exactly match their historical objects. The evidence distinguishes the
selected source objects from the checkout HEAD.

The documented lack of advanced shaping, ligatures and bidi is not itself a
consumer requirement. Caller-controlled GL state likewise does not establish a
missing OrthLib service. Signal's presentation, assets and future migration
remain consumer-owned and outside this task. No named consumer has demonstrated
a requirement unmet by these shipped paired APIs. U1 remains conditional on that
evidence, followed by exact paired metrics/drawing/reload qualification. This
world work creates no parallel text engine or speculative native wrapper.
