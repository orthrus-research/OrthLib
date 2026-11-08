# X5 runtime startup: timing not started

Registered 6 November 2026 against the frozen candidate 11/12 exported core,
SHA-256 `1f0d1ed91a6fff90295b6c3896b8a5577e722bca5a7ac3f2ab3c6649b254121f`.
This registration prepares a bounded answer to Master Plan 2's runtime
opportunity gate. Revision 02 corrects target-specific fixture conditions exposed
by preparation attempt 01. No timing result or production promotion is claimed.
The coordinator reviews and runs the commands; preparation of this revision did
not launch Java, Gradle or Minecraft.

## Question and scope

Does a trained cache reduce completion time for an existing exported-core
consumer process, and how does the Java 26 streamed object format compare with
the mapped format on that same workload? An experiment-only launcher invokes
the unchanged `GeometryConsumerProbe` (8 checks) and `MeshConsumerProbe`
(36 named checks) exactly once each. Their complete output inventories remain
independently validated. The mesh probe includes allocation, a maximum-size
definition and rejection paths: the metric includes that work, VM startup and
normal process exit. It is not an isolated class-loading or per-probe timing.

The runtime classpath contains only the experiment consumer JAR and an unchanged
copy of the frozen exported core JAR. Compilation uses an empty source path.
No production output directory, Minecraft artifact, preview/incubator API,
benchmark dependency or third-party classloader participates. This result cannot
qualify Minecraft startup, steady-state game throughput, frame time, world
loading, a whole pack or arbitrary consumer cache reuse.

## Fixed protocol

The executable registration is
[`profile.json`](../../verification/experiments/x5-runtime-startup/profile.json).
Its exact options and pinned-source prerequisites are documented in
[`aot_conditions.md`](../../verification/experiments/x5-runtime-startup/aot_conditions.md).

| Condition | Cache policy |
| --- | --- |
| `baseline` | Ordinary launch retaining the selected JDK default CDS archive; no AOT mode or custom cache flag. |
| `mapped` | Explicitly trained and assembled mapped-format cache; strict `AOTMode=on` admission. |
| `streamed` | Same training configuration, assembled with diagnostic `AOTStreamableObjects`; strict `AOTMode=on` admission. |

All conditions use exact Temurin `26.0.2.1+1`, G1, a 256 MiB initial/maximum heap,
two active processors, compressed ordinary/class pointers and noncompact object
headers. Those collector choices belong only to this experiment. Each workload
requires the three exact G1 collector names, maximum heap, processor count and
zero active JFR recordings. Named `HotSpotDiagnosticMXBean` queries separately
require/report seven actual VM options, including compressed class pointers.
Their deprecated explicit command-line flag is omitted; its observed value must
still be `true`. Launcher-injection environment variables are cleared and
their prior presence/hash retained. JFR is not requested; there is no external
profiler or artificial `System.gc()` call.

Training and explicit cache assembly are untimed preparation. Separate diagnostic
launches must prove the selected default/custom archive, admitted full module
graph and AOT-linked classes, expected consumer/core shared-class witnesses, and
the intended object-format loader path. The mapped-format label does not promise
an OS memory-mapping operation on Windows. Missing, corrupted and changed-JAR
caches must fail strict admission before executing the workload. A valid private
negative fixture is admitted before its JAR is changed. Cache or oracle failure
stops the campaign and cannot become a performance sample.

Timing begins only after an explicit coordinator quiet-window grant:

1. Execute two untimed conditioning rounds in baseline/mapped/streamed order.
2. Execute exactly 30 three-condition blocks: every permutation appears five
   times, shuffled once with seed `52251626`. The full order is retained before
   measurement. There are 90 measured fresh JVMs.
3. Measure host launch-through-exit elapsed time, Windows process CPU time and
   peak working set. Keep every process command, stdout, stderr, exit code,
   elapsed/resource observation and exact output checksum. Timed children omit
   verbose admission logging; custom caches retain strict admission.
4. Validate output and file identities outside the timed span. Re-reading input
   artifacts before each block deliberately maintains a warm filesystem-cache
   condition. No filesystem flush, reboot, cold-storage or cold-boot claim is
   made. File-cache state is controlled only by this stated conditioning.
5. Never drop slow samples. Missing/failed samples invalidate the campaign.
   The per-process watchdog is 30 seconds (120 seconds for assembly). There is
   no automatic timing rerun or warmup extension after looking at results.

Results use per-block paired ratios/differences, not independent-sample claims.
The percentile bootstrap has 10,000 resamples, seed `51652226` (fixed offsets per
comparison), and a 95% interval. The ordinary baseline is stable only if its
median interval half-width is at most 5% of its median and the first/last ten
sample median drift is at most 10%. Otherwise timing is inconclusive under this
registration, with all observations preserved.

A local workload benefit requires a median paired reduction of at least 10%
and 5 ms, a paired interval excluding zero improvement, and median paired CPU
and peak-working-set regressions no greater than 10%. Apply these declared gates
to mapped versus baseline, streamed versus baseline, and streamed versus mapped.
Report every comparison even if none qualifies. An unqualified result does not
establish API inferiority. Any benefit applies only to this exact consumer
process; no consumer flags or native cache are promoted by the result.

## Identity and execution

Bind the passed aggregate build receipt and its source inventory; exact frozen
probe sources and exported core; wrapper, runner, registration and oracle tests;
JDK executables, VM/native DLLs, modules, release and default archives; consumer
classfile inventory; ordered JAR classpath; cache/configuration bytes; host and
flags. Preserve file sizes, SHA-256 and modification timestamps. Check the
binding before timing and after completion; recheck the runtime JARs/caches
before each block. Retain training/assembly time and cache size separately from
startup timing. A changed JDK, JAR, classpath, option or cache requires a new run.

```powershell
python verification/experiments/x5-runtime-startup/run.py prepare --run x5-20261106-02 --candidate .worktrees/qualification-coverage-12 --build-receipt .worktrees/qualification-coverage-12/evidence/p0/coverage-build-12/build.json
python verification/experiments/x5-runtime-startup/run.py measure --run x5-20261106-02 --quiet-window-granted
```

The runner refuses an existing run/measurement directory. Its files stay under
`verification/experiments/x5-runtime-startup/evidence/<run>/`; it does not modify
the selected frozen tree, production sources, build scripts or native launcher.
The quiet-window switch records the coordinator's actual grant; it must not be
used to assume one.

## Preparation 01 correction

The preserved [failed preparation receipt](../../verification/experiments/x5-runtime-startup/evidence/x5-20261106-01/failed-prepare.json)
records successful compilation and all 8 geometry plus 36 mesh checks. The
wrapper then rejected the selected JDK's actual three collector beans because
its original expectation listed only two. The exact native implementation
creates and returns `G1 Young Generation`, `G1 Old Generation` and
`G1 Concurrent GC`; the Java management factory exposes all three. Revision 02
requires their complete sorted inventory, with no allowance for other collectors
or omitted/duplicate beans.
[Pinned G1 monitoring implementation](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp#L90)

The same attempt emitted a deprecation warning for explicitly setting
`UseCompressedClassPointers`. The pinned source marks that flag deprecated in
Java 25 and keeps its default enabled. Revision 02 removes the explicit setting
and checks its actual value through the diagnostic MXBean, together with G1,
ordinary pointer compression, object headers, both heap sizes and processor
count. Strict stderr checks remain; no warning is broadly suppressed or ignored.
[Pinned flag lifecycle](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/arguments.cpp#L539),
[pinned default](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/globals.hpp#L1397).

Attempt 01 stopped at the ordinary baseline before training, cache admission or
timing. Its files are unchanged. The workload, block count/order, conditioning,
bootstrap, noise gates and benefit/resource thresholds are unchanged. The next
attempt uses fresh evidence ID `x5-20261106-02`; this correction is not a timing
retry or evidence of an AOT performance result.

## GC and native AOT decision

JEP 522 is integrated into the required JDK 26. This campaign has no controlled
same-JDK counterfactual without that change. A G1-versus-another-collector test
would compare collectors, not attribute a JEP 522 contribution. No observed
consumer problem currently justifies imposing GC policy. Existing X2/X3
allocation/timing results and R2 native phase costs are not such a counterfactual.
[Java 26 runtime changes](https://docs.oracle.com/en/java/javase/26/migrate/significant-changes-jdk-26-release.html)

The current native launcher requests 256 MiB initial/2 GiB maximum heap and two
active processors, but no explicit collector, trained cache or JFR recording.
Its earlier receipts do not directly identify the selected collector; G1 is an
ergonomic expectation rather than an observed receipt field. Accepted geometry
02 class-load evidence does directly show default CDS use. GC/JFR conditions
must be described at that precision; this experiment's explicit G1 observations
must not be backfilled into native receipts.
[Java 26 ergonomics](https://docs.oracle.com/en/java/javase/26/gctuning/ergonomics.html)

Do not promote a trained native cache. The pinned implementation classifies the
native launcher's `--illegal-final-field-mutation=debug` as incompatible with the
archived full module graph required by AOT-linked classes. Classes outside the
built-in loaders are also excluded from AOT-linking candidates. These source
conditions justify withholding native promotion without altering qualified
launcher flags. They do not mean all CDS is disabled; the observed default CDS
is consistent. The pin supports `--add-opens` in this machinery, so an older
generic restriction must not be substituted for the selected source.
[Pinned argument classification](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/arguments.cpp#L344),
[cache eligibility](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/filemap.cpp#L1714),
[loader boundary](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotClassLinker.cpp#L126).

The format comparison addresses the JEP 516 streaming choice on G1. It does not
test cross-collector reuse or establish a general JEP 516 performance benefit.
Cache reference/header layouts still have to match. No arbitrary application
state, meshes, worlds or native resources are persisted by this fixture.
