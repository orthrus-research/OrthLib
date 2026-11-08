# X2 Vector API affine-kernel experiment

Registered 6 November 2026 before compiling or measuring a candidate. This is an
isolated experiment; production core and the mod retain ordinary Java 26 without
`jdk.incubator.vector`.

## Question and scope

Does a vectorized batch version of G1's double-valued affine point arithmetic
justify an incubator dependency for a future admitted batch-transform consumer?
The reference is the exact nested FMA expression in exported `Affine3.toQuery`:
two fused operations for the linear terms, followed by a separate translation
addition. Consumer admission, object construction, inverse calculation, picking,
Minecraft and GL remain outside the timed kernel. This is not an end-to-end G1
or rendering speed comparison.

The candidate uses `DoubleVector.SPECIES_PREFERRED`, structure-of-arrays buffers
and a scalar tail. Both methods receive the same coefficient/input/output layout,
reuse output storage, and leave the scalar JVM's auto-vectorization enabled.
Both paths hoist the twelve coefficients once per batch; the scalar baseline
does not depend on the JIT proving that coefficient/output arrays cannot alias.
Vector types remain private to the experiment. The selected JDK is the exact
Temurin 26.0.2.1+1 from the platform manifest, with
`--add-modules=jdk.incubator.vector`; no preview flag is required by this module.
The API is Java 26's eleventh incubator. See the official
[module API](https://docs.oracle.com/en/java/javase/26/docs/api/jdk.incubator.vector/module-summary.html)
and [DoubleVector API](https://docs.oracle.com/en/java/javase/26/docs/api/jdk.incubator.vector/jdk/incubator/vector/DoubleVector.html).

## Acceptance registered before results

- Zero correctness violations. Compare raw double bits, including signed zero,
  between scalar, vector and exported G1 arithmetic for admitted fixtures.
- Correctness sizes include zero, one, vector width minus/plus one, twice the
  width minus/plus one, 64, 257, 4,096 and 65,536. Output sentinels guard the tail.
  Include subnormal/normal boundaries, cancellation, ULP neighbors, large finite
  values and explicit invalid-input/output rejection cases.
- Timed sizes are 1, 7, 64, 257, 4,096 and 65,536, each with ordinary local values
  and a deterministic adverse mix of cancellation, subnormals and large values.
  Sizes 257 and 4,096 are the primary prospective batch cases; 1 and 7 are the
  small-operation regression cases. All rows are retained.
- Use JMH 1.37 with annotation-generated harnesses, three fresh JVM forks, one
  worker, three 300 ms warmup iterations and five 300 ms measurement iterations.
  Record raw per-fork/per-iteration results, JMH's 99.9% confidence intervals, GC-profiler
  allocation per batch, exact flags, host CPU, source/JAR hashes and elapsed time.
  Benchmark order is fixed and recorded; unrelated forks are not paired samples.
- First measure a scalar-only calibration over sizes 7, 257 and 65,536 with both
  data distributions. Before any candidate comparison, freeze the minimum clear
  benefit as the greater of 15% and twice the maximum calibration relative 99.9%
  confidence half-width. If any calibration interval exceeds 20% of its mean or
  first/last measured iterations in any individual fork differ by more than 15%
  of that fork's mean, timings are
  inconclusive for promotion; retain them without tuning thresholds afterward.
  The same per-fork drift guard also applies to the candidate comparison; opposing
  drifts in separate forks cannot cancel one another in this check.
- For a clear benefit, every primary row's vector upper confidence bound must be
  below the scalar lower confidence bound by that calibrated benefit. Small-row
  vector upper bounds must not exceed scalar lower bounds by over 10%. Remaining
  rows must have no statistically separated regression over 10%. A favorable
  aggregate cannot erase an adverse case.
- Warmed allocation must not grow with point count. At most one measured byte
  per batch is allowed for fractional GC-profiler bookkeeping; a larger value
  requires attribution and blocks this promotion gate. The deliberate retained data
  is six double arrays plus twelve coefficients: at most 3,145,824 payload bytes
  for the largest batch, plus array/object headers. No retained vector cache,
  scratch allocation proportional to points, thread local or compiled plan is
  introduced. Per-call broadcasting cost remains inside the timed candidate.

The reused arrays measure warm data. They do not establish cold-cache behavior,
streaming working sets larger than cache, setup cost amortization, or another
CPU's behavior. A single hybrid x86 CPU and ordinary OS scheduling cannot qualify
an architecture range. Adding a batch contract to G1/R2, compiling/remapping it
into a production artifact and installed client/server flag qualification remain
separate promotion requirements. Without that demonstrated consumer benefit,
the default decision is to retain the ordinary scalar production implementation.

## Reproduction

The standalone runner under `verification/experiments/x2/` copies the chosen core
JAR, downloads exact JMH dependencies from Maven Central with published checksum
verification, compiles only experimental sources, and writes fresh ignored
`runs/<id>` directories. It never invokes Gradle or Minecraft. The runner refuses
measurement if its recorded source, JDK, core artifact or dependency identities
have changed.

```powershell
python verification/experiments/x2/run.py prepare --run-id x2-reproduction-01 --core-jar core/build/libs/orthlib-core-0.5.0-dev.jar
python verification/experiments/x2/run.py calibrate --run-id x2-reproduction-01
python verification/experiments/x2/run.py measure --run-id x2-reproduction-01
python verification/experiments/x2/run.py report --run-id x2-reproduction-01
```

JMH is used as an isolated annotation-processed benchmark, following its
[official guidance](https://github.com/openjdk/jmh#usage). A coordinated quiet
window is required; concurrent builds, native probes and other experiments would
make this candidate-selection evidence unreliable.

## Result

**Retain scalar production.** The experiment completed on 6 November 2026 and
proved numerical parity for its fixtures, but did not establish the registered
promotion benefit. Calibration was inconclusive; the results do not establish
Vector API inferiority or a general failure of short warmups. No production
dependency or runtime flag was added.

The final run is `x2-20261106-02`. Its
[evidence index](../../verification/experiments/x2/evidence/x2-20261106-02/README.md),
[decision](../../verification/experiments/x2/evidence/x2-20261106-02/decision.json)
and [manifest](../../verification/experiments/x2/evidence/x2-20261106-02/manifest.json)
retain all rows, original logs, the frozen profile, source snapshots and hashes.
Run `x2-20261106-01` is a superseded preparation-only run; no timings came from it.
The reference core JAR SHA-256 is
`88ad70336ad34953de3f5161286a835565ae765a167113c12c1e8d19dfeeae90`.

The host was Windows 11 build 26300 on an Intel i9-13900K, 24 physical cores and
32 logical processors, with the exact pinned Temurin 26.0.2.1+1. Preferred vectors
were 256 bits, four double lanes. The standalone oracle passed 22 cases covering
139,964 points, tail sentinels and three explicit G1 rejection checks. Calibration
took 47.860 seconds; the 24-row comparison took 190.283 seconds. Each row contains
three forks with five measured iterations. The other OrthLib agents suspended
builds, native checks and measurements during this window; ordinary OS activity
and hybrid-core scheduling remained uncontrolled.

### Calibration diagnosis

The frozen minimum benefit was 48.9924%, derived exactly as registered from the
maximum relative 99.9% confidence half-width of 24.4962%. Both that interval and
the 77.6794% maximum per-fork first/last drift exceeded the registered limits.
Both failures originate in scalar size 7 with adverse inputs, fork 2:

| Phase | Iteration times, ns/batch |
| --- | --- |
| Warmup | 292.645, 305.060, 330.109 |
| Measurement | 559.840, 346.144, 304.306, 283.275, 283.723 |

Forks 1 and 3 remained approximately 283–297 ns. Every other calibration row had
less than 8% per-fork drift and less than 9% relative confidence half-width. The
isolated elevated first measurement followed by convergence suggests a transient;
without compilation or scheduler traces, its cause cannot be assigned to JIT,
scheduling, frequency changes or another host effect. No rows were removed and no
threshold, warmup or candidate was changed after calibration.

### Descriptive comparison

These means describe this run; they are not qualified production speedups.
The ratio is scalar time divided by vector time. Full 99.9% confidence intervals
and every raw fork/iteration are in the evidence. JMH 1.37's interval level is
defined in its [Result implementation](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/results/Result.java).

| Points | Input | Scalar ns/batch | Vector ns/batch | Ratio | Maximum reported B/batch |
| ---: | --- | ---: | ---: | ---: | ---: |
| 1 | ordinary | 3.537 | 4.337 | 0.815 | 0.000101 |
| 1 | adverse | 3.596 | 4.314 | 0.834 | 0.000100 |
| 7 | ordinary | 7.217 | 9.025 | 0.800 | 0.000210 |
| 7 | adverse | 335.851 | 339.848 | 0.988 | 0.007874 |
| 64 | ordinary | 54.191 | 16.209 | 3.343 | 0.001255 |
| 64 | adverse | 1,855.568 | 1,815.373 | 1.022 | 0.043004 |
| 257 | ordinary | 222.028 | 67.675 | 3.281 | 0.005141 |
| 257 | adverse | 8,189.434 | 7,267.615 | 1.127 | 0.190183 |
| 4,096 | ordinary | 5,019.515 | 4,530.062 | 1.108 | 0.116320 |
| 4,096 | adverse | 116,609.650 | 113,888.023 | 1.024 | 2.703443 |
| 65,536 | ordinary | 80,035.477 | 79,511.065 | 1.007 | 1.854940 |
| 65,536 | adverse | 2,122,053.793 | 1,834,846.165 | 1.157 | 49.010511 |

The ordinary 257-point row met the frozen interval benefit test, but its vector
fork 1 drifted 17.22%. The other three primary rows did not meet the interval
benefit test. Scalar 257/adverse fork 2 drifted 15.44%; scalar 65,536/adverse
fork 3 drifted 55.27%. The single-point cases and ordinary seven-point case
also exceeded the separated 10% regression criterion. These are observations
of this candidate and workload, subject to the failed calibration guard.
At one point the candidate executes only its scalar tail, so that regression
measures candidate dispatch/tail overhead and says nothing about SIMD arithmetic.

Allocation attribution also remains incomplete. Both methods reported an almost
constant 0.022 JMH MB/s across all counts and distributions. Normalizing that
background rate by fewer operations produces values above the one-byte gate for
the largest/slowest batches, including scalar. JMH's
[GC profiler](https://github.com/openjdk/jmh/blob/1.37/jmh-core/src/main/java/org/openjdk/jmh/profile/GCProfiler.java)
normalizes snapshot allocation by all operations and prefers a global thread
allocation counter when available. The common rate is consistent with measurement
or harness overhead; it does not identify an allocation site in either kernel.
The report conservatively retains those gate failures. It does not claim that
the vector kernel allocates 42 bytes per call, or that either path has proven
zero allocation. Both implementations reuse the same six arrays; their maximum
deliberate retained payload is 3,145,824 bytes plus object/array headers.

### Adoption decision and limits

Numerical parity passed. Production adoption remains rejected for this experiment:
timing stability and allocation attribution did not qualify, the complete workload
did not meet the benefit/no-regression gates, and there is no admitted production
batch consumer or installed incubator qualification. The ordinary 64/257-point
results give a reason to revisit a concrete batch consumer, rather than a reason
to add an incubator module speculatively. A future consumer needs a separately
registered measurement campaign with a stable calibration and attributed resource
costs; this run remains intact and was not rerun.

The JMH dependency emitted its own `sun.misc.Unsafe::objectFieldOffset` warning;
the logs preserve it. This was an isolated Java experiment, with warm reusable
arrays on one CPU, and provides no Minecraft, native adapter, complete picking,
cold-cache, frame-time or cross-architecture qualification.
