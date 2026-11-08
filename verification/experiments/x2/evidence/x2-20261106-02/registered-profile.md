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
python verification/experiments/x2/run.py prepare --run-id x2-20261106-01 --core-jar core/build/libs/orthlib-core-0.5.0-dev.jar
python verification/experiments/x2/run.py calibrate --run-id x2-20261106-01
python verification/experiments/x2/run.py measure --run-id x2-20261106-01
python verification/experiments/x2/run.py report --run-id x2-20261106-01
```

JMH is used as an isolated annotation-processed benchmark, following its
[official guidance](https://github.com/openjdk/jmh#usage). A coordinated quiet
window is required; concurrent builds, native probes and other experiments would
make this candidate-selection evidence unreliable.

## Result

Pending execution. No adoption or performance claim is made by this profile.
