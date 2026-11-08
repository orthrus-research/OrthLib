# X3: lazy immutable generation metadata

Decision: **reject production adoption of `LazyConstant` for this reloadable
metadata workload**. Keep ordinary eager data when the generation's table will
be used, or an ordinary cache when measured sparse use justifies deferral. The
preview implementation passes correctness, but demonstrates no qualifying
advantage over those references. This is a workload-specific selection, not a
general rejection of Java preview features.

The [frozen profile](../../verification/experiments/x3/profile.json) compares
ordinary eager data, an ordinary synchronized/volatile cache and Java 26
`LazyConstant` for bounded immutable CPU lookup tables. Each reload replaces
the entire generation. There is no GL initialization, resource lease or native
ownership in this experiment. Production compilation and runtime flags remain
unchanged.

The exact JDK is Temurin `26.0.2.1+1`. Java 26's second-preview lazy constant API
is confined to the experiment artifact. The
[Java 26 API contract](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/lang/LazyConstant.html)
defines first-caller initialization, serialized publication and retries after
failed computation. It supplies no cancellation or timeout. Its documented
constant-folding opportunity requires a trusted chain from a static final root;
a replaceable generation does not satisfy that condition. A lazy holder does
not make its payload immutable or improve individual array-element access.

The ordinary cached reference matches publication, retry, null/reentry checks
and supplier release after success. Measurements separate unused construction,
construction plus first use, first access after construction, warm access and
ten-percent use. The invocation-setup first-read case excludes construction from
timing; its allocation profiler can include setup, so the combined case is the
fair total-cost comparison.

JMH 1.37 used three independent JVM forks, the exact heap/collector and warmup/
measurement parameters in the profile. CPU timing ran in a scheduled quiet
window after native/build JVMs stopped and before the next experiment. Functional
oracles exercise concurrent publication, failure and whole-generation
replacement. Retention uses bounded weak-reference/GC observations, not a promise
of deterministic reclamation. The profile defines payload caps before results.

Adoption requires a measured benefit over the best ordinary strategy within the
registered regression/noise limits. A CPU result alone does not qualify preview
production use: remapping, exported-consumer and installed client/server launch
routes would still need their own exact-flag qualification.

## Measured selection

The [raw JMH result](../../verification/experiments/x3/evidence/x3-20261106-02/jmh.json)
contains all 30 parameter rows with three forks and five measurement iterations
per fork. [Analysis](../../verification/experiments/x3/evidence/x3-20261106-02/analysis.json)
retains fork means, iteration distributions, allocation and all registered
selection gates. Measurements ran on Windows 11, Intel family 6/model 183/stepping
1, 32 logical processors, one JMH worker, fixed 512 MiB heap and G1. JFR/AOT
training was not enabled. These are standalone CPU measurements, not game-frame
or target-CPU coverage claims.

Times below are nanoseconds per operation, with JMH's 99.9% confidence error.
The ten-percent-use operation is normalized per created generation, including
its share of one table read per ten generations.

| Workload | Entries | Eager | Ordinary cached | Lazy constant |
| --- | ---: | ---: | ---: | ---: |
| Construct and first read | 16 | 13.86 ± 1.21 | 18.61 ± 4.54 | 41.14 ± 4.06 |
| Construct and first read | 4,096 | 4,577.79 ± 162.75 | 5,135.10 ± 489.81 | 4,647.25 ± 427.82 |
| Ten-percent use | 16 | 19.92 ± 4.93 | 8.75 ± 2.56 | 11.91 ± 1.04 |
| Ten-percent use | 4,096 | 5,117.51 ± 486.14 | 488.88 ± 57.46 | 492.09 ± 48.75 |
| Unused generation | 16 | 19.06 ± 3.90 | 5.32 ± 0.51 | 11.23 ± 2.71 |
| Unused generation | 4,096 | 4,802.42 ± 369.53 | 5.34 ± 0.71 | 11.00 ± 3.22 |
| Warm access | 16 | 0.748 ± 0.010 | 0.788 ± 0.087 | 1.128 ± 0.077 |
| Warm access | 4,096 | 0.790 ± 0.089 | 0.763 ± 0.056 | 1.068 ± 0.006 |

No case meets the required ten-percent benefit against the best ordinary
reference with disjoint intervals and acceptable noise. Several tiny allocation
cases exceed the profile's twenty-percent relative error limit, including the
16-entry cached total-first-use result; those comparisons remain inconclusive.
The large sparse-use cached/lazy intervals overlap. Their similar benefit over
eager creation demonstrates deferred work, not a benefit unique to lazy constants.

The observed 16-entry lazy total-first-use mean is 2.21 times the cached mean;
that pair fails the registered twenty-percent regression limit and the cached
row's noise requirement. For 4,096 entries, the total-first-use regression gate
passes, but the required benefit over the best ordinary implementation does not.
Warm lazy access adds 0.30–0.38 ns over the best ordinary result. It passes the
registered combined relative/absolute regression rule because the difference is
below 1 ns. The selection does not incorrectly reject it on relative percentage
alone. Both table sizes fail the complete adoption gate.

| Allocation observation | Eager B/op | Ordinary cached B/op | Lazy constant B/op |
| --- | ---: | ---: | ---: |
| Construct and first read, 16 entries | 104 | 104 | 152 |
| Construct and first read, 4,096 entries | 16,424.1 | 16,425.4 | 16,472.2 |
| Unused generation, 16 / 4,096 entries | 120 / 16,440.1 | 48 | 64 |
| Ten-percent use, 4,096 entries | 16,440.1 | 1,690.4 | 1,706.4 |
| Warm access, either size | approximately 0 | approximately 0 | approximately 0 |

The isolated first-read case excludes construction from its timed region. At
4,096 entries it reports 25.9 ns eager, 4,744.4 ns cached and 4,797.4 ns lazy;
the eager table has already been built in invocation setup. These are not equal
total-work comparisons. The allocation profiler includes that setup, so its
allocation numbers are not interpreted as allocation caused by `get()` alone.

Ordinary eager preparation also reports invalid metadata at construction.
Deferral moves failure to arbitrary first use and can retry a persistent failure
repeatedly. The lazy API supplies neither cancellation nor a latency bound for
that computation. With no qualifying measured advantage, the ordinary options
are sufficient and keep production flags unchanged. A different concrete
workload may justify a new profile; these results do not qualify a static-final
singleton, lazy list, GL object or another processor.

## Functional and retention evidence

The source-bound [preparation receipt](../../verification/experiments/x3/evidence/x3-20261106-02/prepare.json)
records the exact JDK executables, dependencies, source hashes and artifact.
`Reference.java` compiles first with `--release 26` and no preview flag; the
separate lazy implementation compiles with `--enable-preview --release 26`.
All classes are major version 70. The ordinary reference is minor version 0;
the preview implementation is minor version 65535.

Three fresh JVMs each passed 61,936 functional checks: lookup parity at 16 and
4,096 entries, immutable input copying, eight-thread same-reference publication,
failure retry/null/reentry recovery and whole-generation replacement. A successful
contended initialization invokes one supplier; cached and lazy suppliers run on
one of the requesting threads. Contention elapsed values are functional fixture
observations, not statistical comparisons; eager construction occurs before that
fixture's timed call phase. The fixture releases its supplier after every worker
has reached the call boundary; it does not prove that every worker was blocked
inside initialization or model worst-case contention. The original exception
object survives failed access.
Repeated persistent failures produce another attempt on every call, and a later
successful attempt becomes the single stored value.

The retained-input adverse fixture creates 128 generations, each capturing a
64 KiB input and eventually producing a 16 KiB primitive table payload. In all
three JVMs:

| Observation | Eager | Ordinary cached | Lazy constant |
| --- | ---: | ---: | ---: |
| Captured input payload retained before first access | 0 | 8 MiB | 8 MiB |
| Captured input payload after successful initialization | 0 | 0 | 0 |
| Live table payload after all generations initialize | 2 MiB | 2 MiB | 2 MiB |
| Tracked input/table/generation referents remaining after owner release | 0 | 0 | 0 |

These payload counts exclude object headers, holders, weak references and runtime
overhead. They are bounded weak-reference observations after explicit GC requests,
not full-heap size measurements or a guarantee of collection timing. Deferral can
retain a larger captured input than the derived table; it is not automatically a
memory reduction. The eager fixture already computed its table before the
first-access stage; that stage does not pretend its work disappeared.

Run `python verification/experiments/x3/run.py prepare --run <fresh-id>` to build
and repeat the oracles. During an agreed quiet CPU window, run
`python verification/experiments/x3/audit_run.py --run <same-id>`, then
`python verification/experiments/x3/summarize.py --run <same-id>`.
Preparation and measurement reject source/artifact changes and never overwrite
an existing benchmark result. The audit verifies prepared source, artifact,
dependency and JDK executable/release hashes before and after timing; it also
binds the runtime modules and JVM library across that window. Both
[before](../../verification/experiments/x3/evidence/x3-20261106-02/identity-before.json)
and [after](../../verification/experiments/x3/evidence/x3-20261106-02/identity-after.json)
audits passed. The analysis result records its script hash and raw-result hash.
The earlier `x3-20261106-01` preparation is historical; the final defensive-copy
assertion required the fresh `-02` receipt.

The retained JMH log includes a deprecated `sun.misc.Unsafe::objectFieldOffset`
warning attributed to JMH 1.37's `org.openjdk.jmh.util.Utils`. It is experiment
tooling behavior; no production warning suppression or flag was added.
