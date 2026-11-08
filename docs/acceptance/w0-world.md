# W0/W1 world observation acceptance profile

Registered 6 November 2026 before implementation. This profile promotes only the
minimum domain and complete-volume observation needed by Riven's loaded-tree
diagnostic. It does not promote arrival, native collision callbacks or a general
world search engine.

## Frozen consumer and missing behavior

Riven `6be08046b6111ba2bb0295f3e98b50d1eb5f39f7`,
`src/main/java/cc/orthrus/riven/RivenCommand.java`, `trees`:
the comment promises observations over loaded cubes. Lines 172–178 admit only
the ground and ground+48 endpoints, then read ground-4 through ground+47. A
missing middle cube or the four cells below ground is outside that admission.
The later site test at line 202 ignores unavailable log cells when reporting
whether a tree has grown. No Riven source or runtime is changed by this profile.

The fixture models the same 52-cell vertical footprint with all cells known,
resident air, a missing middle cell, a missing lower cell and a placeholder.
Unavailable data must not become air, a complete comparison or a grown result.
Riven retains block classification, counters, command wording and adoption.

## Pure contract and limits

- Full signed 32-bit XYZ cells use three integer fields. Bounds are half-open
  `long` endpoints restricted to the integer cell domain, including
  `Integer.MAX_VALUE + 1` as a legal exclusive endpoint.
- Check differences/products and complete-volume limits before provider calls
  or result allocation. Overflow and budget rejection perform zero reads.
- A capture reads in Y/Z/X order, with X fastest. It returns a complete immutable
  reference list or a typed unavailable/outside/exhausted/stale result; it never
  returns a partially populated list as a complete snapshot.
- The default limit is 65,536 cells and reads; the caller may select a lower
  limit. The hard cap is 1,048,576 retained cells. Peak list storage is at most
  one private array of that many references wrapped by an unmodifiable view;
  capture transfers its list without retaining a mutable alias. This excludes
  immutable values supplied by the provider. No cache or retained scratch exists.
- The consumer supplies immutable cell values and one owner-thread assertion,
  world-incarnation identity, and nonloading reader. The reader must not mutate
  the world, call foreign material/shape callbacks or reenter observation. The
  implementation rejects reentry into the same service. Provider behavior is a
  qualification obligation, not a guarantee inferred from an interface name.
- World identity is checked before the first read and after every read. It is
  not a block revision. Coherence relies on synchronous owner-thread execution
  with no mutation/reentrancy in the admitted provider. Consumers reread the
  relevant footprint before acting; no cross-tick validity is promised.
- A missing cell stops capture immediately. Provider errors propagate with their
  original type; a failed callback is not converted into missing terrain.

## Required evidence

Subsequent qualification on 6 November 2026 passed the registered core, exported
consumer and exact optional-provider gates below. See the [capability report](../capabilities-validation.md)
and [installed world evidence](../world-native-validation.md), including the
explicit artifact inheritance record. The status column below preserves the
original preregistration checkpoint; Riven adoption remains separate.

| Gate | Oracle | Current status |
| --- | --- | --- |
| Consumer demand | Exact source identity, method and observed admission gap | Pass: refreshed source inspection |
| Provider seam | Public Cubature loaded-only accessor and exact implementation | Pass: source inspection; native gate below remains open |
| Domain correctness | Negative seams, full XYZ/Y+4096 identity, maximum integer cell, empty bounds, checked product overflow | Implemented; parent test execution pending |
| Complete capture | All-known, known air, middle/lower gap and placeholder; no partial snapshot | Implemented; parent test execution pending |
| Ownership and work | Wrong thread, same-service reentry, world replacement, thrown reader; exact read counts and zero reads on preflight rejection | Implemented; parent test execution pending |
| Exported artifact | Independent Java 26 consumer using only exported core JAR | Pending parent build and execution |
| Cubature adapter | Exact pinned owner on Cleanroom 0.7.14-alpha; instrument actual no-load/generation calls, ordinary edits and cube replacement | Incomplete; no adapter/runtime claim |
| Riven integration | Owner project adopts helper and verifies diagnostic wording/counts | Outside this OrthLib slice |

Correctness and forbidden loading have zero permitted violations. There is no
speedup claim or timing threshold in this slice. The confirmed navigation
support query has its own [W2 profile](w2-support-query.md); W3 and U1 retain
their separate promotion gates.
