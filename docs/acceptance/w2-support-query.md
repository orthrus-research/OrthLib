# W2 bounded vertical query acceptance profile

Registered 6 November 2026 before W2 implementation. This profile admits one
finite vertical state scan. Native ray/shape searches and navigation policy are
outside this slice.

## Caller and gap

Cubature `70ed8b18022f34476678f4222ec7b8a85a31bc01`,
`src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinPathNavigateGround.java`,
`getPathToPos` lines 54–101, scans downward for support and upward through solid
blocks while intending to stop at unloaded blocks. The first state read at line
57 precedes loaded admission, and the later read at line 83 can follow an
unresolved interval. `World.getBlockState` can enter the loading cube path.

The reusable operation is an ordered scan over detached state values. The owner
keeps the choice of direction, reference Y, finite window, material predicate,
path target and fallback after an unresolved interval. This profile does not
change Cubature, claim its adoption, or copy its implementation.

## Contract

- A request names full integer X/Z, an explicit integer reference Y, direction
  and a finite cell count. The reference cell is first. Negative counts and
  counts above the full integer Y span are invalid. A final Y outside the integer
  cell domain yields `Outside` before callbacks; arithmetic uses long values.
- Traversal returns the first matching cell only after every earlier cell was
  known and did not match. A complete miss requires the whole requested window.
  An unavailable cell, world-domain boundary, budget or cancellation terminates
  the scan. No later candidate can bypass an unresolved prefix.
- A world-domain boundary encountered after an earlier match does not invalidate
  that match. A boundary reached first returns `Outside` with the completed
  prefix and performs no read for the outside cell.
- Results distinguish first match, complete miss, unavailable, outside,
  exhausted, cancelled and stale. Prefix counts include the matching cell for a
  match; other outcomes count only fully tested nonmatching cells. Stale prefix
  counts describe work and do not authorize an action in another incarnation.
- Limits separately bound visited cells, reader calls and predicate calls.
  Defaults are 65,536 each; the hard cap is 1,048,576. A scan can return a valid
  early match within a larger requested window. At exhaustion no next read or
  predicate occurs. No result-sized list or continuation is allocated.
- Cancellation is checked before each admitted cell, at most once per visited
  cell. Identity is checked initially and after every cancellation, reader and
  predicate callback. A changed incarnation wins over a returned match or
  cancellation result. Ordinary block edits have no invented global revision.
- The predicate receives only an immutable detached state value. The reader,
  predicate, identity and cancellation callbacks must not mutate, cause loading,
  invoke foreign world callbacks or reenter observations. Same-service capture
  and query reentry is rejected. Thread checks occur before ownership changes.
  An arbitrary callback cannot acquire a strict guarantee from its type alone.

## Required evidence

Subsequent qualification on 6 November 2026 passed the registered core, exported
consumer and exact optional-provider gates below. See the [capability report](../capabilities-validation.md)
and [installed world evidence](../world-native-validation.md). The status column
below preserves the original preregistration checkpoint; owner adoption remains
separate and no additional query families are promoted by these results.

| Gate | Oracle | Status |
| --- | --- | --- |
| Real caller | Refreshed exact source and navigation read gap | Pass: source inspection |
| Ordered result | UP/DOWN, reference inclusion, negative seams, first of multiple matches, complete miss | Tests pending |
| Incomplete prefix | Missing middle and placeholder prevent later hit; boundary stops before provider | Tests pending |
| Bounds and work | Integer endpoints, overflow preflight, zero/exact budgets, predicate/read/cancellation counts, empty request | Tests pending |
| Lifetime and failure | World replacement at each callback, cancellation, wrong thread, capture/query reentry, original exception propagation | Tests pending |
| Exported artifact | Independent Java 26 fixture consumes the exported API | Parent build/execution pending |
| Native provider | Exact optional owner adapter on pinned Cleanroom, instrumented forbidden load/generation calls | Incomplete |
| Owner adoption | Cubature/Riven consumer migration and policy acceptance | Outside this OrthLib slice |

Correctness and forbidden loading have zero permitted violations. There is no
speedup claim. The bounds cover OrthLib callback counts and retained references;
adapter-internal allocation, state creation, work and latency need separate
qualification. Native callbacks that can access neighbors remain outside the
strict detached-state query contract.
