# Resident workspace

OrthLib resides at `<root>`, owned by Orthrus Research and managed by
Zestehl. `origin` is `https://github.com/orthrus-research/OrthLib`. Auxiliary
worktrees stay under `.worktrees/`.

Observed on 29 October 2026: the resident checkout starts from local `main`
commit `a835d5e` and the consumer-infrastructure work is on
`feat/consumer-infrastructure`. The changes are local; this task has not pushed,
opened a PR or published artifacts. Existing retained auxiliary worktrees are:

| Path | Branch |
| --- | --- |
| `.worktrees/control` | `contracts/control` |
| `.worktrees/presentation` | `contracts/presentation` |
| `.worktrees/validation` | `contracts/validation` |

The 6 November implementation also retains `.worktrees/world-compatibility`
on `feat/world-compatibility`. It was qualified through detached snapshots,
listed here by name because evidence and docs cite them:

| Snapshot | Recorded scope |
| --- | --- |
| `.worktrees/qualification-0.5-01` | First capability candidate: programs, picking, world core and MUI. |
| `.worktrees/qualification-world-01` | Exact optional Cubature owner and installed world observations. |
| `.worktrees/qualification-chunk-01` | Real native chunk capture, worker and publication feasibility. |
| `.worktrees/qualification-mesh-01` | Mesh build, exported consumers, native output and same-artifact regressions. |
| `.worktrees/qualification-mesh-costs-02` | Same production artifact with independently collected native phase-cost observations. |
| `.worktrees/qualification-coverage-lifetime-01` | Retained failed build candidate; no native qualification. |
| `.worktrees/qualification-coverage-lifetime-02` | Accepted native worker, staging and shared-plan lifetime profile. |
| `.worktrees/qualification-coverage-01` | Accepted native item profile; retained geometry collector, support cleanup and facade fixture failures remain unqualified. |
| `.worktrees/qualification-coverage-02` | Accepted registered geometry profile; support reaches corrected program retirement but fails its post-reload particle check. |
| `.worktrees/qualification-coverage-03` | Accepted surfaces profile; first build receipt rejects a changing tooling log, while the fresh build receipt passes. Support's native checks pass but collection rejects premature camera admission. |
| `.worktrees/qualification-coverage-04` | Accepted support profile after exact initial pose admission; production artifacts remain unchanged. |

The snapshot directories were retired on 8 November 2026 and no longer exist
in the workspace; the copied uncommitted source they held was archived outside
the repository. Source and artifact identities in the recorded evidence, not
the directory names above, identify each tested candidate. The unbuilt
`qualification-mesh-costs-01` snapshot was a superseded fixture candidate; its
cleanup/collector review fixes are in `-02`. New qualification candidates are
committed on named local branches under `.worktrees/`, based on the working
branch tip, so a commit identifies the tested source.

The current [master plan 2](master-plan-2.md) pins Java 26 and the latest released
CleanroomMC. The build/harness now read the exact Java 26 target from
`verification/platform.json`; [P0 validation](p0-validation.md) records the
current checks. Root runtime, optional MUI runtime, standalone
core and development-only testkit artifacts are distinct; see the root README.
Userdev checks create fresh project-owned `run/native/<id>` directories;
installed SRG client/server checks use `run/installed/<id>`. Neither reuses a
user instance. Source and artifact identities in the evidence, rather
than an old branch name or version label, identify the tested candidate.

The completed [infrastructure sequence](development-sequence.md) and
[validation report](consumer-infrastructure-validation.md) preserve the historical
local handoff. Master plan 2 defines the next work. Consumer migrations, Signal
rework and publishing remain separate.

The supplemental C08 nested-item qualification uses `.worktrees/qualification-coverage-06` (349 aggregate tests; native collection `coverage-nested-items-02` passed 31 checks). Candidate05 retains the failed GUI depth-scaled run and a launcher-log source-binding failure; `coverage-build-05b` passed after that log was moved to evidence. Candidate06 changes only GUI depth scaling and its preregistration text. No production artifact changed.

Supplemental C13 uses `.worktrees/qualification-coverage-07`: `coverage-build-07` passes 349 tests; `coverage-item-transparency-01` passes 22 native checks, 32 cases and 66 captures. Collector tests pass 274. All ten production artifacts retain their prior bytes.

C01/C02/C03/C05/C06 composition uses `.worktrees/qualification-coverage-08`: `coverage-build-08` passes 349 tests; `coverage-composition-01` passes 27 checks, 304 cases, 623 passes and 120 pixel tiles. The collector checks 1,661,700 pixels with zero channel error; its tests pass 278. All ten production artifacts retain their prior bytes.

C14 effect failures uses `.worktrees/qualification-coverage-11`: `coverage-build-11` passes 349 tests and `coverage-effect-failures-03` passes 35 checks, four cases and three captures. Its collector suite passes 285 tests. Candidates09/10 preserve the unqualified shutdown deadlock and queued-packet attempts; candidate11 adds a paused native server stop and channel/client-queue drain before world release. All ten production artifacts retain their prior bytes.

C04/C11 actual-world lighting uses `.worktrees/qualification-coverage-13`: `coverage-build-13` passes 349 tests; `coverage-world-lighting-02` passes 36 checks, 96 cases, 288 draws and 2,654,208 checked pixels with maximum channel error one. The collector suite passes 351 tests. Candidate12 retains a failed active-texture restoration attempt; candidate13 repairs the fixture state cache without changing pixel tolerances or production artifacts.

C07 and C09/C10/C12 use `.worktrees/qualification-coverage-14`: `coverage-build-14` passes 349 tests, and 370 collector tests pass. `coverage-tile-failures-01` passes 53 checks and four failure/recovery pairs; `coverage-surface-lifecycle-02` passes 29 checks and 12 cases. All ten production artifacts retain their prior bytes. Candidate13 preserves the unqualified first surface lifecycle attempt.
