# Observations, diagnostic capture and validated editing

These three Java 26 core packages provide consumer-owned state contracts without
Minecraft, GL, loader, GTCEu or MUI types. They do not change the presentation
registry, registration leases (closeable registration handles) or client resource-service semantics.

## Observed ownership

`OwnerIdentity` separates a bounded namespaced logical key from a UUID incarnation.
`ObservedHandle` adds a nonnegative revision. A replacement owner with the same
logical key is a different incarnation. A handle is ordinary reconstructible
data, not a lease, permission token or authorization grant.

`GuardedOwner` is thread-confined through the host's injected assertion. Every
operation checks that assertion before reading state or changing ownership. The
host must call `invalidate()` before relevant external changes, or create a new
owner when its lifetime ends. The primitive cannot discover native changes.

`execute(handle, contextCheck, mutation)` checks open state, incarnation and
revision before invoking the consumer's context check. A stale, closed or denied
entry calls no mutation. After admission, it advances the revision **before**
calling mutation, so even a partially applied callback that throws invalidates
older observations. Overflow rejects before mutation. This is an entry guard,
not an atomic transaction or a success counter. Exceptions and fatal errors keep
their type; the callback is not retained. Reentrant ownership mutation is rejected.

The host must supply actual permission, loading, formation and native identity
checks. It must serialize the check and action on the correct native thread.
Equality of observations cannot prove that an unrelated native object remains
loaded or valid. Close permanently invalidates observations and is idempotent.

## Passive status snapshots and scoped capture

`StatusSnapshot` contains a namespaced code, positional scalar arguments and
nonrecursive details. Scalars are exactly text, long, finite double and boolean.
No arbitrary object, exception, callback, evaluator or native identity can enter
this payload. Lists are copied, values compare structurally, and reads never run
an evaluator. `orthlib:none` is the reserved empty status without payload.

Limits are strict: code 128 UTF-16 units, text argument 256, eight arguments per
entry, sixteen details and 8,192 aggregate code/text units. Construction rejects
oversize data rather than truncating it. A consumer may deliberately build a
bounded summary with a visible truncation marker before construction. Localized
text, numeric formatting, codecs, synchronization and evaluation remain outside
this package. Text is untrusted display data, not rich markup or instructions.

`StatusCapture.capture(operation, fallback)` creates a fresh first-failure frame.
`record(status)` stores only its first nonempty status. A successful operation
returns empty even if it recorded a transient failure; a false result returns the
captured status or nonempty fallback. Recording outside an attempt is a no-op.

An inner capture neither replaces its parent's first failure nor publishes a
global status. The caller may explicitly `record(innerResult)` in the parent.
`finally` restores the outer frame after success, exceptions and fatal errors.
The 32-frame bound rejects before invoking an additional callback. `current()` is
a passive read of the current frame, not a sticky result from the last attempt.
There is no global `ThreadLocal`, listener or retained operation callback. The
consumer stores a returned immutable snapshot when it wants a displayed status.

## Validated snapshot edit sessions

`SnapshotEditSession<S, R extends AutoCloseable>` is synchronous and thread-confined.
Its policies deliberately stay consumer-owned:

- `SnapshotPolicy<S>` returns stable immutable data with no mutable caller aliases.
  Identity copies are valid for genuinely immutable values. Generic code cannot
  infer or verify a deep copy; a policy violating this contract is unsupported.
- `Stager<S, R>` returns a fresh, exclusively owned resource for the candidate.
  Ownership transfers on return. A stager that throws before returning must clean
  its own partial construction. It must not return a previously released resource.
- `Validator<S, R>` checks the complete candidate against its isolated resource.
  Consumer constraints, counts, permissions and native rules belong here or in
  the native adapter, not in the library.

`open` copies the initial baseline and current data, stages and validates the
initial publication, and returns no session if it fails. The fixed baseline
retains **data only**, not a second owned resource. There is at most one current
owned resource and one in-flight staging resource. A failed backend release can
still leak backend resources; the library reports that failure and cannot promise
physical reclamation.

`propose(observation, candidate)` checks freshness before copying or staging.
Validation runs before the guarded publication that advances revision. A normal
rejection closes staging and preserves the exact current data, resource, baseline
and revision. A stager returning the current borrowed resource is rejected without
closing that live resource. No baseline-resource alias exists because the
baseline stores no resource.

Acceptance publishes the new data/resource/revision, then detaches and releases
the old resource once. `reset(observation)` copies and stages the fixed baseline
through the same full validation path. It does not resurrect an old world or
reuse a previously closed resource. A new baseline requires a new session.

`snapshot()` and `baseline()` return the immutable data promised by the copy
policy. They remain readable after close. `useCurrent(handle, reader)` borrows the
resource for a synchronous callback after thread and freshness checks. The
callback must not retain, close or transfer it, mutate its published snapshot,
or edit/close the session during the borrow. It is not a native permission gate.
Copy, stage, validation, borrow and release callbacks may not reenter an edit.
Read-only snapshot/observation access can inspect the published state during
old-resource cleanup. Close is already logically complete before its release,
so reentrant close is a no-op.

## Rejection and operational failures

An `EditResult` is `ACCEPTED` with an empty status or `REJECTED` with a bounded
reason. A rejected result carries the unchanged current observation, including
when the supplied observation was stale.

`EditFailureException` is a separate synchronous operational exception. It carries
the phase, cause and suppressed cleanup failures, plus a state effect:

| State effect | Meaning |
| --- | --- |
| `UNCHANGED` | No new publication occurred. This includes rejected-staging cleanup failure. |
| `PUBLISHED` | The new publication remains current, even though the old resource failed to close. |
| `CLOSED` | The session is detached and closed, even though its last resource failed to close. |

The operational exception never becomes a `StatusSnapshot` argument. A consumer
can log it and choose its own bounded display code. A callback exception from a
different editor cannot report that other editor's publication as this editor's
effect. No rollback is attempted after publication. A release is never retried by
the session, including on repeated close.

Fatal `Error` values are never converted into ordinary rejection. Staging cleanup
is still attempted and operation state is restored. If cleanup also fails, the
primary fatal error is preserved; a fatal cleanup error takes precedence over an
ordinary operation failure and retains it as suppressed evidence. Code recovering
from a fatal error must inspect the current session state; this API does not
promise application recovery from JVM failure.

## Provenance and verification boundary

The design was informed by the GTCEu backport's immutable Q2 failure values,
nested attempt capture, Q3 stale-view guards, and Q4 full-layout staging and
publication. It is an independent generic contract: GT recipe semantics, machine
permission checks, configuration whitelists, multiblock validation, native worlds,
MUI packets and GL ownership remain consumer behavior. Existing OrthLib
`RegistrationHandle` and `ReleaseBatch` informed the one-shot detach/release and
failure-provenance rules; their implementation and semantics are unchanged.

Current compilation and runtime requirements are the set's platform (Java 26), which the
build and the verification harness read. The [implementation handoff](master-plan-2-completion.md)
links current aggregate regression evidence; older results below retain their
original toolchain and artifact identities.

Tests cover observation freshness and thread ordering, strict immutable status
bounds, nested capture restoration, rejected-edit conservation, accepted-edit
publication order, reset, alias rejection, staged resource cleanup, operational
phase/effect reporting, reentrancy and fatal-error propagation. At the historical
checkpoint, after coordinator source review, a JDK 25
`:core:cleanTest :core:test --no-build-cache --no-configuration-cache --rerun-tasks`
run passed 60 tests in 11 suites, with no
failures, errors or skips: 36 new tests and 24 existing core tests. The test compile
reported the existing unused try-resource warning and one test-only warning for
the fixture's broad `AutoCloseable.close()` signature. This establishes core
compilation and JVM tests only; no native or full-pack qualification is claimed.
