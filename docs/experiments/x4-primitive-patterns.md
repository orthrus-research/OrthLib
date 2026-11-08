# X4 primitive patterns: retain ordinary G1 admission

Decision recorded 6 November 2026: **do not adopt primitive patterns in G1**.
The isolated preview candidate preserves the tested outcomes, but it does not
simplify an existing G1 conversion. G1 coordinates, reach and fractions already
use `double`; shape budgets and indices already use `int`. No production source,
compiler setting or dependency changes as a result of this experiment.

The [registered profile](../../verification/experiments/x4/acceptance.json)
implements the X4 gate in [Master Plan 2](../master-plan-2.md): preserve numeric
admission semantics and adopt only for a demonstrated clarity/correctness benefit.
This is a bounded comparison of admission operations, not a replacement picking
implementation or a repeat of the complete G1 qualification suite.

## Comparison and decision

The runner compiles the current `Point3`, `Segment3`, `ShapeHit` and `BoxFace`
sources unchanged, with ordinary `--release 26`. An experiment-only package peer
calls the actual package-private difference check. The preview candidate uses
guarded `double` patterns for coordinates, hit fractions, unit-segment
interpolation, positive reach along the unit X direction, and finite endpoint
differences. It compares values and rejection type/messages directly with G1.
`ShapeSet` is a hashed design reference for its existing integer shape budget;
the experiment does not compile or execute that class.

| Operation | Finding | Decision |
| --- | --- | --- |
| Finite coordinate/difference | `case double v when Double.isFinite(v)` retains the same condition and adds switch/default syntax. | Keep the existing condition. |
| Fraction/reach | Finite and interval/positive checks remain explicit. Signed-zero handling must still follow each operation's contract. | Keep the existing condition. |
| Exact integral conversion | `value instanceof int result` combines exactness checking and the converted binding. | Useful potential decoder idiom; no such G1 callsite exists. |
| Exact floating conversion | A primitive pattern expresses representability; finite-value policy remains a separate check. | No float narrowing is required by G1. |
| Shape budget | The production parameter is already `int`, with an explicit `0..65,536` domain. | Do not introduce a `double` decoder to justify a feature. |

`OrdinaryAdmissions` and the candidate's narrowing methods are **exploratory
conversion oracles**, not existing production contracts. The experiment's strict
double-to-int helper rejects negative zero. G1's double coordinate contract
preserves it, and its hit-fraction contract canonicalizes it. Those are deliberately
different operations. No floor, rounding, truncation or saturation fallback is
introduced, and no timing or speedup claim is made.

## Language semantics and provenance

Java 26 provides this feature as its fourth preview. The exact-conversion rules
reject a floating negative zero when converting to an integer; floating-to-floating
patterns accept signed zeros, NaNs and infinities. A successful conversion pattern
therefore does not establish G1's finite-domain policy. `Object`/`Number` selectors
also do not imply arbitrary `Number` coercion: the tested `int` pattern accepts an
`Integer` object, while a `Double` requires explicit primitive unboxing before the
numeric test. [Java 26 preview specification, sections 5.7 and 5.7.1](https://docs.oracle.com/en/java/javase/26/docs/specs/primitive-types-in-patterns-instanceof-switch-jls.html)

This repository's G1 implementation is the ordinary behavioral reference. The
conversion oracles and harness are original experiment code derived from the
specified language rules; no donor implementation is copied. The finite results
compare exact bits, including zero signs. NaNs compare classification through
canonicalized bits; the experiment does not promise NaN payload preservation.
The `long`/`double` oracle uses `BigDecimal` on represented values to avoid a
saturating cast-back false positive. The `int`/`float` oracle compares both values
after promotion to `double`.

## Recorded run

Run `20261106-x4-02` passed on **Eclipse Adoptium 26.0.2.1+1**, selected through
the production platform lock and its exact `verify_jdk` check. The reference
classes are version **70.0**. `PatternAdmissions.class` is **70.65535** and requires
the experiment's `--enable-preview` flag. Negative compilation and launch checks
both rejected it when that flag was absent.

The corpus uses seed `53020261106`, 8,192 random raw values per primitive kind,
plus boundary neighbors: 8,285 doubles, 8,222 longs and 8,210 ints. **99,257 checks
passed in each of default mixed execution and `-Xint`**, with identical result
streams. This is finite deterministic sampling, not exhaustive proof. Coverage
includes integer bounds, floating overflow/underflow, rounded fractions, adjacent
representable values, NaN variants, both infinities, both signed zeros, wrapper/
null inputs and the `Integer.MAX_VALUE`/`Long.MAX_VALUE` cast-back traps. A harness
self-check verifies that rejection subclasses remain distinct.

- [Receipt and exact commands](../../verification/experiments/x4/evidence/20261106-x4-02/receipt.json)
- [Results and per-group outcome hashes](../../verification/experiments/x4/evidence/20261106-x4-02/results.json)
- Source inventory SHA-256: `d8a953f58716ce2a85170898c2ebacf5fd34e31de7bf75e8f271df6389e55363`.
- Results SHA-256: `9af45f20057a926fb7272d53537b3afaae172a005ab2627024e9a0d8f6b1f83c`.

Run `20261106-x4-01` remains an immutable earlier receipt; use run `02` for the
final source and rejection-type checks.

The receipt also preserves the target, exact source-file and compiler-output
hashes, executable hashes, command exit statuses and hashed stdout/stderr. Its
source inventory is limited to experiment inputs and the referenced platform/G1
contracts, rather than unrelated concurrently developed workspace files.

To reproduce from the repository root, choose a fresh run ID:

```powershell
python verification/experiments/x4/run.py --run-id x4-review-02
```

The runner refuses an existing evidence directory. It compiles into
`build/verification/experiments/x4/<run-id>/` and records results under
`verification/experiments/x4/evidence/<run-id>/`. The inspected input files must
remain unchanged during execution. Preview is enabled only for the candidate
compile/launch commands; the ordinary reference compilation has no preview flag.

No Gradle, Minecraft, remapper or exported production consumer was run for X4.
Future adoption needs a concrete decoder callsite and the compiler, test,
remapper, exported-consumer and installed client/server checks through the actual
launch route, with recorded preview flags. The current experiment resolves X4 for
G1 by retaining its ordinary implementation; it does not reject future uses of the
feature or qualify Java majors other than the pinned Java 26 build.
