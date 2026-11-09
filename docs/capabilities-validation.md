# OrthLib 0.5 capability qualification

The frozen `0.5.0-dev` candidate passes its aggregate build, pure-core consumers,
program-resource acceptance profile, installed MUI presence/absence profile and
dedicated-server regression. The native rendering fixture also passes; subsequent
[live-world chunk qualification](chunk-native-validation.md) is recorded separately.
This report does not close
Master Plan 2 or qualify a full pack.

The [summary](../evidence/capabilities/qualification-20261106/summary.json) and
[file index](../evidence/capabilities/qualification-20261106/index.json) retain
the exact receipts, hashes and original paths. Full source archives, class-load
logs, native-load logs, launch inputs and artifacts were kept in the
qualification snapshot `qualification-0.5-01`, retired on 8 November 2026 and archived outside the repository ([workspace notes](workspace.md)). The later exported-program
consumer keeps its logs under resident `evidence/program-consumer/` and generated
classes under `build/verification/program-consumer/`; the index records their
exact locations. Copied receipts retain their original paths and bytes. Later
resident-workspace changes are separate inputs.

## Candidate identity

Qualification was collected on 6 November 2026 using exact Temurin
`26.0.2.1+1`, Cleanroom `0.7.14-alpha`, CleanroomGradle `0.23.0` and the loader's
LWJGL `3.4.3` artifacts. OrthLib production classes are ordinary Java 26 classfile
`70.0`; preview features are absent. The lock is copied as
[platform.json](../evidence/capabilities/qualification-20261106/platform.json).

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Root SRG `orthlib-0.5.0-dev.jar` | 324219 | `6e2c838a6f18f8d39425438a9ed61c4bb0e8798a82ed0cc75d435f0dc1b6c838` |
| Core `orthlib-core-0.5.0-dev.jar` | 224312 | `88ad70336ad34953de3f5161286a835565ae765a167113c12c1e8d19dfeeae90` |
| MUI SRG `orthlib-0.5.0-dev-mui.jar` | 9068 | `1e1213821cc8d20435634a4b3466dae5754bf3b6db06fbe8a0a3adb8703f082e` |

The bound source digest is
`4be9133d6f108e05d53e1d3a8e190d367ae1acbc382bdd82eb8d560008ad5c14`.
Every native preparation records the same source file map and root artifact as
the passing build. The index also identifies the development, testkit, source
and verification artifacts. A matching version label alone does not transfer
this qualification to another build.

## Build, structural and exported evidence

The [forced aggregate build](../evidence/capabilities/qualification-20261106/build/build.json)
passes 316 tests: core 237, root 59, testkit 11 and MUI 9. It binds fresh executed
tasks, unchanged source, artifacts and XML report hashes. This includes 21
program-resource tests, 17 picking tests and 27 observation/query tests.

A later optional-adapter integration exposed Renamer's automatic attachment of
every remapped archive to `assemble`. The build now explicitly limits that
aggregate to the shipped root/core/testkit and MUI artifacts. The separate
[build-isolation receipt](../evidence/capabilities/qualification-20261106/build-isolation/build.json)
passes the aggregate's 316 tests and compiles the chunk fixture in
`.worktrees/qualification-chunk-01`, with the default external Cubature input
absent and no Cubature identity task executed. Its root artifact hash matches
the candidate above. This later source generation is recorded separately and
does not rewrite the earlier build or native receipts; chunk runtime acceptance
requires its own evidence.

The independent [artifact/core inspection](../evidence/capabilities/qualification-20261106/consumers/infrastructure.json)
passes isolation checks and two fresh exported-core processes with 11 checks
each. Its `standalonePassed: null` remains intentional: aggregate test success
comes from the separate bound build receipt. The
[geometry/world consumer](../evidence/capabilities/qualification-20261106/consumers/geometry-world.json)
adds eight picking and 14 world-contract checks compiled against the exported
core artifact. These are pure Java checks, without Minecraft provider execution.

The [program consumer](../evidence/capabilities/qualification-20261106/consumers/program/receipt.json)
compiles both GUI replacement and full-image binding workflows against the
exported development JAR alone, with no production source-output directories on
its classpath. Its 24 executed checks cover public definitions, validation and
absent-context/thread admission. Actual GL execution is proved separately below.

The [Java Class-File API audit](../evidence/capabilities/qualification-20261106/classfiles/receipt.json)
passes structured parsing and policy checks across 452 archive class entries,
including embedded copies. It does not load inspected classes, perform full JVM
verification or prove runtime absence of reflective dependencies. The detailed
[scanner output](../evidence/capabilities/qualification-20261106/classfiles/scanner.json)
keeps symbolic references and literal reflection candidates distinct.

## Installed native evidence

All runs use installed SRG artifacts and the official Foundation bootstrap.
Collectors verify process identity, actual class origins, exact input hashes,
complete assertion/capture inventories, successful exit and absence of fatal
failure markers. Native-load logs identify the actual loaded LWJGL DLLs. The
client environment was Windows 11 x64, NVIDIA RTX 3060, driver `610.88`, OpenGL
`4.6` compatibility profile. The runtime's `3.4.3-snapshot` LWJGL label is retained
alongside exact `3.4.3` archive and native identities.

| Profile | Result | Retained evidence |
| --- | --- | --- |
| R1 programs | 50 assertions, four captures pass | [Collection](../evidence/capabilities/qualification-20261106/native/programs-native-01/collection.json) |
| R0 finite-view rendering | 37 assertions, five captures pass | [Collection](../evidence/capabilities/qualification-20261106/native/rendering-native-01/collection.json) |
| Common dedicated server | 15 assertions pass; client class isolation passes | [Collection](../evidence/capabilities/qualification-20261106/native/capabilities-server-01/collection.json) |
| A1 MUI present | 48 assertions, eight captures pass | [Collection](../evidence/capabilities/qualification-20261106/native/a1-mui-001/collection.json) |
| A1 MUI absent | Five assertions, one capture pass | [Collection](../evidence/capabilities/qualification-20261106/native/a1-base-001/collection.json) |

R1 executes both public workflows through real GLSL compilation and drawing.
It checks failed compilation/linking/uniform layouts, complete uniform inputs,
nested restoration while generations close or reload, bounded admission and
retirement. Normal cleanup records seven created/deleted programs and 16
created/deleted shaders. Context-loss testing exercises explicit host lifetime
notification with separate fixture cleanup; physical Minecraft context
destruction/recreation is outside this claim. Its ownership and consumer
responsibilities remain those in [program resources](program-resources.md) and
the [registered profile](acceptance/r1-programs.md).

R0 uses native block and item renderers, a borrowed buffer and atlas, real AO
and damage rendering, and a translucent cover draw against an instrumented
finite view. It verifies numeric vertex data, bounded reads, framebuffer regions
and state restoration, including exceptional exit. This synthetic view does not
prove live-world capture, chunk-worker publication or stale native rebuild
rejection. The later [chunk profile](chunk-native-validation.md) supplies that
separate gate within its documented scope; see [rendering seams](rendering-seams.md).

A1 uses the exact external CleanroomMC ModularUI `3.1.6` archive at upstream
commit `f2aa7210f42ffae4458c6777f723a55546a772bc`, SHA-256
`4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54`.
Its installed profile covers open-panel changes, manifest/texture reload,
fallbacks, explicit null, resize, close and reopen. The absence profile confirms
that root operation does not require the optional adapter or MUI. Neither
profile qualifies multiplayer behavior, physical input or a consumer migration.

## Remaining scope

G1's pure indexed-picking contract is qualified by its numeric tests and exported
consumer. No Minecraft adapter or client/server geometry parity is claimed.
W1/W2 have core and exported evidence here; the exact Cubature adapter and native
provider qualification are recorded for their separate candidate in the
[world native report](world-native-validation.md). World callbacks,
retention and arrival guarantees cannot be inferred from pure-core execution.

R2 mesh execution, R3 behavior coverage, conditional W3/U1
promotion decisions and Java 26 experiments remain tracked in the
[implementation ledger](implementation-status.md). No throughput, allocation,
VRAM or whole-game improvement is claimed by these functional receipts. Screenshots
support automated framebuffer oracles; human visual acceptance and full-pack
qualification remain explicitly false.
