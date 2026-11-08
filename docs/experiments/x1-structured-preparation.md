# X1 structured shader-source preparation experiment

Registered 6 November 2026 before execution. This experiment remains isolated
from production source sets and runtime artifacts. It tests Java 26's sixth
preview `StructuredTaskScope` against ordinary virtual-thread futures for two
bounded CPU/source-preparation children. No GL work is performed and no native
context or executor is added to the production program service.

## Hypothesis and registered protocol

Structured concurrency may simplify sibling cancellation and lexical child
lifetime, but must also preserve owned-result cleanup after cancellation. Both
variants use the same synchronized ownership escrow. A deliberately unsafe
structured variant omits escrow to expose whether the API owns discarded
`AutoCloseable` results automatically.

Cases are successful preparation, failure of either child, cooperative timeout, caller
interruption, a result produced after cancellation, and an interruption-ignoring
child. Start and release latches fix selected failure/release ordering. Every ordinary cooperative case
must terminate, leave zero live payloads and satisfy its expected outcome. Source
buffers are bounded to 4096 bytes each; at most two children/payloads are admitted.
The negative late-result case must expose the missing ownership behavior before
the fixture explicitly cleans it up. It is an expected negative observation,
never a production success claim.

The join deadline is 100 ms. It is not a claimed hard execution or close deadline.
Every isolated JVM has an external watchdog (2 seconds for the stubborn-child
case, 8 seconds otherwise). Watchdog termination is recorded and reaped. The
stubborn cases must show live workers after cancellation; structured close must
not report completion before they finish. No runaway worker JVM is retained.

Three independent JVM runs per cooperative variant/scenario exercise scheduling
variation. Durations describe semantic join/close behavior only; this is not a
throughput benchmark and no speed threshold or improvement claim is registered.
The ordinary reference consumes completions as they arrive, so failure in either
source cancels the sibling without waiting on an earlier submitted future. A
successful pair becomes one owned prepared bundle with explicit ordered stages;
the caller closes that bundle once, releasing both source payloads.

## Primary API evidence

The [Java 26 API](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/util/concurrent/StructuredTaskScope.html)
specifies cancellation by interruption and owner-only scope operations. Closing
still waits for children, including children that ignore interruption. It also
specifies that results completed after cancellation are unavailable. The installed
JDK's `src.zip` confirms this in `StructuredTaskScopeImpl`: cancellation after a
callable returns skips storing the result and skips the joiner callback. Scope
ownership covers child execution, not automatic disposal of returned payloads.
`Future.cancel(true)` has the analogous late-result ownership issue, so the
ordinary reference uses the same escrow rather than receiving an unfair shortcut.

Compiler/runtime identities, flags, classfile versions, process exits, event
traces, payload counts and source hashes belong in the experiment receipt. The
ordinary reference must compile and run without preview; only the candidate
enables preview. A production promotion would additionally require remapping,
exported-consumer and installed native gates from Master Plan 2.

## Result

**Do not promote X1 into the current synchronous program service.** The scope
makes sibling cancellation and lexical task containment concise, but the complete
owned-result protocol still requires explicit escrow. It does not establish a
bounded close operation for arbitrary consumer work. R1 already leaves source
preparation and executor policy with the consumer; this experiment demonstrates
no sufficient ownership simplification to add preview requirements there.

The authoritative [second-run receipt](../../verification/experiments/x1/results/x1-20261106-02.json)
records 44 isolated JVM cases on exact Temurin `26.0.2.1+1`. All registered
oracles passed. Its SHA-256 is
`de59f2bb0ecf305f75a4a9cb139589418277211bc32ced9053e7f92c28079137`.
The earlier first-run receipt remains historical: the second run added failure
in either child, completion-order failure handling, and the single owned result
bundle before repeating every case.

| Observation | Recorded result |
| --- | --- |
| Success, failure of either child, cooperative timeout, caller interruption, and late result; both implementations, three JVMs each | 36 cases; zero remaining workers and zero live payloads before fixture cleanup |
| Successful preparation ownership | Each of six cases transferred two ordered payloads into exactly one bundle; one bundle close released both |
| Structured late result without escrow | Three cases produced one unreachable-by-subtask payload each; subtask state was `UNAVAILABLE`, and the fixture had to close that payload explicitly |
| Owner interruption at the structured close boundary | Three cases stayed blocked until the child was released; close took 150.7–151.6 ms after the join timeout, and the owner's interrupt flag was restored |
| Child that permanently ignores interruption | Both cases reached the 100 ms join timeout; the ordinary operation returned with a live child, while structured execution entered close and did not return |
| External process bound | The two stubborn cases were killed and reaped after 2.031 and 2.033 seconds; the other 42 JVMs exited normally |
| Preview isolation | Seven ordinary/helper classfiles are `70.0`; only `StructuredPreparation.class` is `70.65535`, with preview enabled only for that candidate |

Independent receipt review confirmed `ExecutionException` for ordinary child
failures, `FailedException` for structured child failures, `TimeoutException` for
cooperative deadlines, and `InterruptedException` for caller cancellation. The
fixture asserts success versus failure and ownership counts; this exact exception
classification is a recorded-result review, not an additional automatic oracle.
The ordinary late-result case permits either escrow registration before abandonment
or immediate cleanup after abandonment; it does not deterministically exercise
both orderings. The close-interrupt latch marks entry to the close boundary, so it
does not locate interruption within the JDK's internal close implementation.

The cooperative timeout operations took 106.3–107.7 ms for the ordinary reference
and 107.6–109.9 ms for the scope candidate. These are event observations with
startup and scheduling effects, not performance comparisons. A 100 ms join
deadline limits waiting for a join result; it cannot force an uncooperative child
to stop. The watchdog is an experiment safety boundary, not a proposed production
cancellation mechanism.

Source hashes in the receipt match the final Java fixtures and runner. No
experiment JVM remained after completion. The runner verifies the pinned JDK,
removes inherited Java option injection, compiles with `--release 26`, and runs
with `--illegal-final-field-mutation=deny`. Reproduce with a fresh run ID:

```powershell
python verification/experiments/x1/run.py --run-id x1-local-01
```

No production source, artifact flags, Gradle invocation or Minecraft launch is
part of X1. Preview remapping, exported-consumer and installed native promotion
gates were not run, because this candidate was rejected before promotion. This
decision applies to the demonstrated workload, not to every potential use of
structured concurrency. A future consumer with bounded, interruption-cooperative
preparation may reopen the gate with its own ownership and lifecycle evidence.
