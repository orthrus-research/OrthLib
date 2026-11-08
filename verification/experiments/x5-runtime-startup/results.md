# X5 result: trained caches benefit this exported-core workload

Run `x5-20261106-02` completed all 90 registered measured launches. Both trained
caches met the local benefit gate against the ordinary JDK default-CDS baseline.
The streamed format demonstrated no qualifying improvement over the mapped
format. **No native Minecraft cache or consumer collector policy is promoted.**

The exact workload invokes the unchanged geometry and mesh consumer probes once
each: 8 geometry checks and 36 named mesh checks, followed by runtime-condition
observations. The measured interval covers process launch, both consumer
workloads and normal exit, including allocation and rejection paths. It is not
class-loading-only time or a Minecraft startup measurement.

## Registered comparison

The host was Windows 11 `10.0.26300`, Intel family 6/model 183/stepping 1, with
32 logical processors. Every process used exact Temurin `26.0.2.1+1`, explicit
G1, a 256 MiB initial/maximum heap and two active processors. All three exact G1
MXBeans, seven actual VM options and zero active JFR recordings at the fixture's
observation were required. Runtime artifacts remained the consumer JAR and the
unchanged frozen exported core only.

| Condition | Median completion | Median process CPU | Median peak working set |
| --- | ---: | ---: | ---: |
| Default CDS | 102.67 ms | 156.25 ms | 58.78 MiB |
| Trained mapped format | 70.28 ms | 93.75 ms | 50.40 MiB |
| Trained streamed format | 71.79 ms | 101.56 ms | 49.77 MiB |

The registered benefit statistics use paired observations within each block;
they are not differences or ratios of the arm medians above.

| Paired comparison | Median elapsed reduction | Median percentage reduction | 95% paired percentage interval | Decision |
| --- | ---: | ---: | ---: | --- |
| Mapped versus default CDS | 31.83 ms | 31.41% | 28.26% to 33.16% | Local workload benefit |
| Streamed versus default CDS | 29.65 ms | 29.52% | 27.91% to 30.75% | Local workload benefit |
| Streamed versus mapped | −1.61 ms | −2.36% | −6.02% to +1.56% | Benefit not demonstrated |

The baseline median's 95% interval was 101.84–104.10 ms. Its relative interval
half-width was 1.10%, below the 5% gate; first/last-third median drift was 1.12%,
below the 10% gate. Both trained-versus-default comparisons also passed the
10%/5 ms minimum benefit and CPU/working-set guards. Their median paired CPU
ratios were 0.631 and 0.667; peak-working-set ratios were 0.856 and 0.844.
Streamed versus mapped had an interval crossing zero and a 1.167 paired CPU
ratio, so it did not qualify. This does not establish general API inferiority.

All six condition orders appeared five times. Two complete untimed conditioning
rounds preceded the 30 measured blocks. Input re-reading and conditioning make
this a **warm-filesystem-cache, fresh-JVM** result. There was no cold-cache test,
filesystem flush, reboot or automatic timing retry. Admission logging was absent
from measured children; strict cache admission remained enabled.

## Preparation and storage costs

These are single retained preparation observations, not separately benchmarked
distributions. Compilation, diagnostics and negative fixtures are outside the
startup comparison.

| Artifact/operation | Observed cost | Retained size |
| --- | ---: | ---: |
| Shared positive training configuration | 390.37 ms training | 12,189,696 bytes (11.625 MiB) |
| Mapped cache assembly | 360.53 ms | 13,697,024 bytes (13.0625 MiB) |
| Streamed cache assembly | 315.59 ms | 13,828,096 bytes (13.1875 MiB) |

Training plus the selected assembly took 750.89 ms for mapped or 705.95 ms for
streamed in these observations. Cache creation, storage and invalidation remain
real costs; this result does not install a cache or promise amortization for a
consumer with a different workload or launch frequency.

## Admission, identity and review

The ordinary baseline actually used the selected JDK default archive. Both
custom caches passed strict admission with the expected full module graph,
AOT-linked classes, five consumer/core shared-class witnesses and the intended
object-format loader path. Missing caches, corrupted magic and changed-JAR
inputs each failed before the workload for both formats. The private mutation
fixture passed in both modes before its JAR changed at the same path. No timed
stderr, missing samples or output-checksum differences were accepted.

The append-only [result index](evidence/x5-20261106-02/result-index.json) reconciles
116 command receipts, including 20 preparation commands, 6 conditioning runs and
90 measured runs. It hashes 374 retained run files and verifies the experiment
inputs, JDK/runtime files, artifacts, logs and all 465 source hashes in the frozen
build receipt. Independent read-only review reproduced every reported analysis
field exactly. No Java, build, game, tests or performance workload was rerun for
this review.

Corrupt-cache copies had command/rejection evidence but no separate hash fields
in the original preparation receipt. The result index records their current
hashes as **post-run reconciliation** and verifies that only the first four bytes
differ from their positive caches. It does not retroactively label those hashes
as contemporaneous preparation records. The earlier 51-test Python pass was
observed/reported before preparation; no preserved console log or contemporaneous
source-bound test receipt is available, and no new test execution is claimed.

The failed first preparation remains preserved and contributes no timing
samples. Its target-specific fixture correction is documented in the registration.
Measured sources, profile, tests, condition note and captured registration are
unchanged. This result report and the index are separate post-run additions.

## Decision boundary

The evidence supports an optional trained cache for this exact verification
workload. It does not establish whole-game performance, cold-storage startup,
steady-state throughput, arbitrary consumer reuse or cross-collector cache
compatibility. The streamed-versus-mapped comparison addresses one G1 format
choice; the trained-versus-default gain cannot be attributed solely to JEP 516.

JEP 522 is already integrated into the required JDK. There is no same-JDK
counterfactual without that change here, so no synchronization-improvement
contribution is inferred. Existing native receipts are not backfilled with this
experiment's explicit collector/JFR observations. OrthLib imposes no collector.

Native AOT remains unpromoted: the exact native launcher's final-field debug
option conflicts with the full module graph required for AOT-linked classes,
and classes outside the built-in loaders are excluded from AOT-linking
candidates. These pinned-source conditions do not disable all CDS; native
default-CDS use was observed separately. No native flags were changed to make
this experiment pass. See the [pinned-source assessment](aot_conditions.md).

The runtime opportunity has now been measured within a stable, bounded scope.
No further final-documentation delay or speculative collector/cache campaign is
needed to retain the present production policy.

## Evidence

- [Captured registration](evidence/x5-20261106-02/registered-document.md)
- [Preparation and cache identities](evidence/x5-20261106-02/prepare.json)
- [Raw samples and complete analysis](evidence/x5-20261106-02/measurement/result.json)
- [Post-run file/command reconciliation](evidence/x5-20261106-02/result-index.json)
- [Failed preparation 01](evidence/x5-20261106-01/failed-prepare.json)

Result-index SHA-256:
`ef07c51ebfb93b26b4009b5278acba121ea8669cc6a0ef303209dfe2a2aaff51`.
