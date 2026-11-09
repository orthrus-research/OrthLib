# World contracts: first implementation slice

`dev.orthlib.api.world` implements the first foundation from the
[25-group candidate catalogue](world-compatibility-candidates.md): explicit legal
bounds (W01), admitted loaded-only observations (W02), and full XYZ coordinate
identity (part of W15). It is independent of Minecraft, Cleanroom and Cubature.
There are no Mixins or new runtime dependencies.

## Legal domain and complete footprint

`VerticalBounds(minY, maxYExclusive)` is an immutable, nonempty integer interval.
Its `height()` uses `long`, including when the span exceeds `Integer.MAX_VALUE`.
A height is not an allocation size. The exclusive endpoint is itself an `int`;
this API does not represent a legal block at `Integer.MAX_VALUE` on Y.

`WorldBounds(vertical, minX, minZ, maxX, maxZ)` combines that interval with a
finite horizontal rectangle. Supply the legal domain explicitly, intersecting
the native coordinate limit and current border as appropriate. Legal bounds,
generator content range and void-damage threshold are different policies.
No helper derives one from another.

`containsPoint` has inclusive minima and exclusive maxima. `containsCell` tests
the entire unit block cell. `containsBox` tests the entire strictly positive
AABB. A cell or box may touch an upper boundary without crossing it. A point on
that upper boundary is outside. Nonfinite, reversed and degenerate query boxes
return false; invalid domain constructors throw. Queries never clamp or reorder
coordinates. For example, in `[-1664,384)`, a player's feet at Y383 are legal but
a body extending to Y384.8 does not fit.

`BlockPosition(x,y,z)` preserves the complete three `int` coordinates, including
Y values that alias in native packed `BlockPos.toLong()`. It defines no packed
codec, dimension key or world lifetime. Keep map ownership scoped to an actual
world incarnation, or pair the position with the consumer's world identity.
This does not patch native caches, path nodes or wire formats.

## Observation admission

`NonLoadingBlockView<T>` accepts the bounds snapshot, an access check and an
owner-supplied `Function<BlockPosition, Optional<T>>`. `observe` always runs the
access check first. Outside cells return `OutsideBounds` without invoking the
reader. Inside cells map a value to `Known<T>` and an empty result to
`Unavailable<T>`. Known AIR stays a known value. Reader exceptions and malformed
null results propagate, without retries or fallback reads.

The host must make the access check reject the wrong thread and a retired world
lifetime. Its reader must inspect only already resident, non-placeholder data
and return immutable states or independent snapshots. It must not load or
generate terrain. The core wrapper cannot enforce these properties on arbitrary
callbacks. No verified native adapter ships in this slice.

A bounds snapshot is not a live world border. Replace the view when legal bounds
change. Observations acquire no tickets, perform no collision queries and can
become stale immediately. Revalidate on the owner thread before an action. A
known block, even known AIR, does not establish full-volume residency, support,
collision clearance, lighting, delivery or successful player arrival.

## Validation and reproduction

Use JDK 25:

```powershell
.\gradlew.bat build
python verification\verify_world_contracts.py
```

The verification script reruns the full build without the build cache, checks
the test reports and exported class identities, then compiles and runs an
external consumer with only the exported core JAR and the JDK. It records
[source/artifact hashes and results](../evidence/world-contracts.json) and a
[build log](../evidence/world-contracts-build.log). The checkout root in the log
is redacted to `<root>` before it is written and hashed. Evidence is written
only after every check passes; a failed build leaves its log under
`build/verification/` instead.

The 12 focused tests cover negative and extreme bounds, feet/head/support and
horizontal footprint crossings, fractional borders, exact upper-face contact,
nonfinite and degenerate inputs, full XYZ key identity, known AIR versus missing
data, no outside reader admission, wrong-thread/retired access and callback
failure propagation. The external consumer performs seven checks and uses an
exhaustive switch over all observation variants.

An independent code review found no production correctness issues. This is JVM
and artifact evidence. No Minecraft client/server or world was launched, and no
Cubature adapter, installed runtime or full pack was qualified. The historical
native assumption probes in the catalogue remain separately scoped evidence.

## Workspace and next bundle

This slice is isolated on `feat/world-compatibility` in the
`.worktrees/world-compatibility` worktree, based on `a835d5e`. Earlier consumer
infrastructure in the resident checkout remains separate and unmodified.
Development artifact versions do not imply matching contents across branches;
use the source and artifact hashes in the receipt.

The next bundle will cover resident block and region admission. It requires an
exact Cubature API baseline before a native adapter can promise loaded-only
behavior. Collision policy and arrival completion follow that seam.
