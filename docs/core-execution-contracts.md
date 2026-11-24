# Core execution contracts

These Java 26 APIs are caller-driven and loader-free. They do not schedule work,
register listeners, read world state, consume resources or commit external effects.
Minecraft, Cleanroom, GTCEu, AE2 and UI objects belong in consumer adapters.

## Wake decisions

`WakeGate` starts awake. `isDue(now)` is a pure probe. Only `beginAttempt(now)`
acknowledges existing notifications; completion preserves every wake requested
during the attempt. Close an incomplete attempt to make the next callback eligible.
Completed handles are harmless to close and cannot complete twice.

`CONTINUE` permits the next caller callback. `RETRY_LATER` anchors a positive delay
to attempt entry; explicit wakes bypass it. `AWAIT_WAKE` has no automatic timeout.
A clock value before that anchor, an overflowing elapsed difference, or an elapsed
interval at least as large as the delay makes a retry due. Pure probes do not track
the clock between calls. A caller resetting its clock epoch can request a wake.

The caller owns clock units, offset/phase alignment, enablement, active-work
admission, source identity/revision observation and periodic safety wakes. Skip
entry when disabled; do not consume a wake with a speculative attempt. The
injected thread guard runs before probes and state changes. State is transient.

## Rules

`Rule` is an immutable, ordered expression. `RulePlan.compile` validates the whole
tree before any leaf runs, including branches evaluation may later skip. Limits
are 256 node occurrences, depth 32 (root depth 1), and 128 uniquely identified
leaf occurrences. Shared subtrees still count at every occurrence. IDs are
nonblank, at most 128 characters, with no ISO control characters. Child lists and
evaluation observations are copied.

| Composition | Decisive evidence | Otherwise |
| --- | --- | --- |
| `all` | First `FAIL` | `UNAVAILABLE` if any child is unavailable, otherwise `PASS` |
| `any` | First `PASS` | `UNAVAILABLE` if any child is unavailable, otherwise `FAIL` |
| `not` | Invert `PASS` / `FAIL` | Preserve `UNAVAILABLE` |

Empty `all` passes; empty `any` fails. Leaves execute in declared order and the
result records only evaluated leaves. Invalid bounds/IDs/duplicate identities
throw `IllegalArgumentException`; null structural arguments are programming
errors (`NullPointerException`). Neither becomes unavailable evidence. A null
leaf result or runtime callback exception aborts with `RuleEvaluationException`,
including the leaf ID and cause. `Error` propagates unchanged. Plans have no
evaluation cache. Callbacks must be observational; tree bounds cannot bound their
execution time or enforce purity. Concurrent use requires safe callbacks/context.

## Owned transformation attempts

`TransformPipeline` copies a list of at most 32 steps with unique bounded IDs.
`beginAttempt` captures a stable caller-provided context and thread guard. Within
one attempt, at most 256 source identities are memoized, including cancellation
and failure. Equality does not merge distinct identities; returned values are not
aliases for source keys. There is no global cache. Source values and context must
stay stable until the attempt closes.

`OwnedValuePolicy.copy` must detach all mutable reachable state. Immutable values
may retain identity. The pipeline copies and validates even with no steps. Every
step receives an owned input copy; continued values are copied before retention.
Validation runs on another detached snapshot so retained validator references
cannot mutate the working value. Every successful public result receives a fresh
owned copy, including memo hits. The policy is trusted to satisfy its copy
contract; generic code cannot prove deep ownership.

Cancellation stops subsequent steps and publishes no partial value. Failures
carry a status, phase, optional step location and bounded reason code, without
callback exception text or a partial value. Runtime exceptions produce `FAILED`,
unsupported operations produce `UNSUPPORTED`, and null results/copies or rejected
validation produce `INVALID`. A public result-copy failure replaces that source's
memo entry with failure. Invalid plan arguments and closed-attempt use throw.

Recursive transformation during any copy, validation or step poisons the entire
attempt with `REENTRANT`, even for an already memoized source and even if a
callback ignores the nested result. Closing during evaluation throws and poisons
the outer attempt as well. No further hooks run after poison. Hook `Error`s escape
unchanged, clear retained memo values and make the attempt unusable until closed.
Normal close releases memo/context references; thread rejection changes no state.

These operations plan values only. Consumers must revalidate live ownership and
revisions immediately before applying effects. They own rollback, completion,
persistence and transaction semantics. Callback side effects cannot be undone.

## Scope and validation

The design generalizes wake gating, pure eligibility and attempt-local modifier
ownership audited in the GTCEu backport source at
`f05858afffd1b105421a538139720850510598f9` (`AutoOutputCache`,
`RecipeConditionSet`, and `RecipeModifierAttempt`). The contracts are independently
expressed for OrthLib; no GTCEu runtime types or code dependencies are required.

The accompanying standalone tests cover retry boundaries, preserved notifications,
rule truth tables and structural budgets, ordered transformations, copy/validation
failures, identity memoization, reentrant hooks, fatal errors and thread guards.
They do not establish native consumer integration or whole-pack performance.

Current compilation and runtime requirements are the set's platform (Java 26), which the
build and the verification harness read. The [implementation handoff](master-plan-2-completion.md)
links current aggregate regression evidence; older results below retain their
original toolchain and artifact identities.

The historical checkpoint was verified on Temurin JDK 25.0.3 with
`gradlew.bat --no-build-cache :core:cleanTest :core:test`: 79 tests across 13 suites
passed, with no failures, errors or skips (55 contract tests and 24 existing core
tests). This is standalone core compilation and test evidence; the command does
not launch Cleanroom or build the root mod artifact.
