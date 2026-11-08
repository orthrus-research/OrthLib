# Master Plan 2 implementation handoff

OrthLib 0.5.0-dev implements the plan's required library scope. The final review
accounts for the conditional work explicitly: arrival and a new text service
remain unpromoted, and consumer migration remains a separate project. No new
production Mixin, preview/incubator requirement or compatibility lane was added.

The exact target is Temurin **26.0.2.1+1**, production `--release 26`,
Cleanroom **0.7.14-alpha**, CleanroomGradle **0.23.0**, and the target's supplied
LWJGL **3.4.3**. The [final official-release checkpoint](../evidence/platform-checkpoints/final-20261106.json)
confirms these pins. Earlier targets and other loaders remain unsupported.

## Implemented and qualified scope

| Plan area | Delivered behavior and evidence |
| --- | --- |
| P0 | Exact Java 26 build, artifact/classfile inspection, installed client and dedicated-server qualification. [Platform report](p0-validation.md). |
| R0/R1 | Public native rendering seams, actual chunk capture/publication, context-owned shader programs and generation/state/retirement contracts. [Capabilities](capabilities-validation.md), [chunk evidence](chunk-native-validation.md), [program API](program-resources.md). |
| G1 | Immutable indexed local shapes, deterministic intersections and consumer-owned priority. [Picking contract](local-picking.md). |
| R2 | Bounded mesh/material descriptions, native model construction, atlas/request admission and explicit borrowed-buffer ownership. [Mesh qualification](mesh-validation.md). |
| R3 | Twelve accepted native profiles, all fourteen supplemental checks, and reconciliation of 4,668 source occurrences in 611 members across 188 files, sixteen groups and fifteen gap families. [Native evidence](rendering-coverage-validation.md), [semantic reconciliation](acceptance/r3-final-reconciliation.md). |
| W0/W1/W2 | Full-coordinate domain contracts, bounded loaded-only observations and complete-prefix finite support queries; exact optional Cubature adapter. [World evidence](world-native-validation.md). |
| A1 | Exact external ModularUI 3.1.6 adapter, presence/absence and native lifecycle qualification. [MUI integration](mui-integration.md). |
| Tooling | Java Class-File API audit, source/build/native receipts, independent numeric/pixel/state collectors and frozen source snapshots. [Classfile audit](classfile-audit.md). |

Core remains free of Minecraft, OpenGL, loader and optional-mod dependencies.
The root artifact embeds core and owns the client services. MUI and Cubature
remain separate optional integrations. Consumer content, geometry selection,
gameplay, catalogs and native adapters remain consumer-owned.

## Java 26 experiments

X1 structured preparation, X2 vector kernels, X3 lazy data and X4 primitive
patterns have completed their registered evaluations. Their measured or semantic
gates did not justify production promotion. This preserves ordinary scalar,
eager/cached and consumer-owned preparation paths; it is not a general claim
that the experimental APIs are inferior.

[X5 startup](../verification/experiments/x5-runtime-startup/results.md) completed
90 fresh-process measurements with warm filesystem cache. For the exact
exported-consumer workload, mapped and streamed trained caches reduce paired
median completion time by 31.41% and 29.52%. Streamed versus mapped does not meet
the registered benefit gate. Cache admission, invalidation, output parity and
runtime conditions are retained. No native Minecraft cache, collector policy,
JEP 522 attribution or whole-game improvement is claimed.
Those cache files and timing results belong to the earlier core artifact; they
are not qualified for the subsequent ray-admission repair.

## Artifact and validation identity

The installable root artifact is
[`orthlib-0.5.0-dev.jar`](../build/libs/orthlib-0.5.0-dev.jar), SHA-256:

```text
6dbce5aa32159bf576330065e35a71d59580075c477ddb6e0c965d068d050d10
```

The repaired candidate passes **351 Java tests**. The earlier native-collector
suite passed **370 tests**; those collector sources are unchanged. These are
separate suites, not a performance result.
Every accepted native profile retains its own source/probe, installed artifacts,
logs, raw data and captures. The [completion audit](master-plan-2-closeout.md)
records the single changed production class and its fresh qualification.
Unchanged classes inherit only the earlier recorded test scope.

The [world inheritance record](../evidence/world-owner/final-inheritance-20261106.json)
identifies 277 unchanged archive entries, including all 248 earlier classes,
seven unchanged world/adapter source files and the twenty added mesh classes.
Historical world execution is not relabelled as a fresh run. G1's earlier
exported consumer likewise retains a separate class-entry inheritance bridge.
Current-root server and optional-adapter regressions remain separately bound.

The [original resident build](../evidence/p0/master-plan-2-final/build.json) and
[original handoff index](../evidence/master-plan-2-final-20261106.json) retain
their exact earlier source and artifact identities. The [completion audit](master-plan-2-closeout.md)
binds the repaired candidate, current source and fresh regression evidence.
Failed attempts remain preserved and unqualified; corrections use fresh builds
and runs. Detached worktree HEADs alone do not identify the tested source.

## Evaluated boundaries

W3 arrival requires an authoritative owner application/completion/cancellation
protocol and an identified adopter; neither condition is established. U1 needs
a named unmet requirement in the supplied paired text APIs; none is established.
All twenty-five world families retain individual promotion or owner-work
dispositions. These are completed scope decisions, not implemented services.

The source occurrence ledger preserves its original proof states. Reconciliation
qualifies shared operations and sufficient native seams without claiming that
the donor's members, dependency signatures or gameplay were migrated. Reloaded
binary/metadata/ABI reconciliation, final CCL removal, Signal rework, owner
repairs, connected/full-pack acceptance, physical input, human visual acceptance,
publishing and release-license selection remain separate work.

The original Signal installation was not modified or launched. All native
qualification uses isolated project-owned instances. No publishing is configured.
