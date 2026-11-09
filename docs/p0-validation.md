# P0 Java 26 platform qualification

P0 passed on 6 November 2026 for the tested Windows 11 x64 environment. The build
and verification harness have migrated to the exact target in
[`verification/platform.json`](../verification/platform.json): Temurin
26.0.2.1+1, Cleanroom 0.7.14-alpha, CleanroomGradle 0.23.0 and supplied LWJGL
3.4.3. Production classes require 70.0; preview bytecode is rejected. The current
artifact version is 0.4.0-dev.

The [completion receipt](../evidence/p0/completion-20261106/summary.json) binds
the final source generation, artifacts, builds and installed runs. The runtime
JAR is `build/libs/orthlib-0.4.0-dev.jar` (211,034 bytes), SHA-256
`74b7fb7a20b5018631b20b514752e8ecd952100245cc1bcb6d8931a4b688f90f`.
Official latest releases were rechecked [before delivery](../evidence/p0/completion-20261106/upstream-refresh.json)
and still match both selected pins.

## Preserved baseline

Before implementation, a baseline archive (`pre-p0-worktree.zip`, kept locally and
not published; [the completion summary](../evidence/p0/completion-20261106/summary.json)
records it) preserved
235 source, documentation, evidence and artifact files (5,094,073 bytes).
SHA-256: `21cdeae96f7eb3b317c148e4b93cb44016cd7c5475db57046489a6b71b5937d3`.
The sibling `manifest.json` records individual hashes, HEAD and Git status.
Pre-existing edits, worktrees, old artifacts and historical receipts remain
intact. No Signal installation, consumer dependency or public repository changed.

## Build and harness

`rootBuild` independently compiles, packages and checks root/core/testkit.
`build` additionally checks the optional MUI adapter. Both passed on the pinned
JDK; the aggregate contains 251 tests: 193 core, 38 root/client, 11 testkit and
9 MUI. Root/core/testkit tests and exported core consumers use
`--illegal-final-field-mutation=deny`.

The source-bound build receipt records the actual forced build, its return code,
log, source and platform fingerprints, artifact hashes and test-report hashes.
The artifact inspector independently checks metadata, ordinary classfile 70.0,
embedded core identity, core isolation and adapter/probe exclusion. Its observed
JUnit XML counts alone are not proof of a contemporaneous build.

The exported core fixture compiles with `--release 26` and executes 11 contract
checks in each of two fresh JVMs, including persisted readback. Source/build,
exported consumer, native execution and full-pack acceptance remain separate.

Final evidence:

- [Independent root build](../evidence/p0/p0-build-root-03/build.json): 242 tests.
- [Aggregate build](../evidence/p0/p0-build-all-03/build.json): 251 tests, 33 executed tasks.
- [Artifact inspection and exported consumer](../evidence/p0/p0-consumer-all-03/infrastructure.json).
- 32 Python regression checks passed: 12 userdev/platform/inspection and 20
  installed-runtime checks. They cover wrong targets, stale/mixed inputs,
  unsupported bytecode, malformed receipts, missing assertions, runtime errors,
  archive URLs, native identities and interrupted downloads.

No compiler warnings were reported. Gradle reports existing deprecated features
that will require attention before a future Gradle 10 upgrade; the pinned
Gradle 9.8.1 build passed.

## Installed runtime

The root-only platform probe and installed launcher are separate from production
artifacts. Each run copies the SRG root/probe JARs into a fresh OrthLib directory,
uses the official Foundation bootstrap and records actual mapping environment,
mod/code sources, exact Java/loader/LWJGL identity and input hashes. Collection
requires a successful assertion receipt and successful JVM exit. Client checks
exercise the actual resource manager and image validator and capture the current
GL context and framebuffer. Server checks require completed startup, ticks,
core contracts and a class-load log demonstrating client isolation.

Both installed runs passed with the optional MUI library and adapter absent:

| Run | Result | Evidence |
| --- | --- | --- |
| `p0-client-003` | 18 assertions; actual native resource/PNG checks, main-menu capture, SRG environment and successful shutdown | [Receipt](../evidence/p0/completion-20261106/client-receipt.json), [collection](../evidence/p0/completion-20261106/client-collection.json), [archive](../evidence/p0/completion-20261106/native-client.zip) |
| `p0-server-002` | 15 assertions; dedicated startup, three ticks, core execution and successful shutdown | [Receipt](../evidence/p0/completion-20261106/server-receipt.json), [collection](../evidence/p0/completion-20261106/server-collection.json), [archive](../evidence/p0/completion-20261106/native-server.zip) |

The server log contains 9,328 loaded classes and no OrthLib client, Minecraft
client, OpenGL or optional-adapter classes. Both logs pass the unhandled-runtime-
error check. Native runs use `--illegal-final-field-mutation=debug`; neither
produced a final-field mutation diagnostic or an Applet linkage failure. This
does not qualify unexercised dependency paths or third-party packs.

The [captured framebuffer](../evidence/p0/completion-20261106/main-menu.png) was
inspected and shows the ordinary main menu. The actual context is NVIDIA GeForce
RTX 3060, driver 610.88, OpenGL 4.6 compatibility profile (mask 2, flags 0).
The loader requested its default context. This observation does not establish a
portable OrthLib feature floor; R0/R1 choose that from concrete operations.
JVM library-load logs identify and hash the loaded `lwjgl.dll` and
`lwjgl_opengl.dll`; both match the prepared official native inputs. These logs
are not a complete operating-system module inventory.

The exact LWJGL 3.4.3 artifact reports `3.4.3-snapshot` under the installed loader,
and `3.4.3+4` in a standalone JVM. Inspection of its multi-release `VersionImpl`
confirms `-snapshot` is its metadata-lookup fallback. Receipts retain the raw
string, admit only the defined suffix forms, and validate the actual loaded JAR
and DLL identities rather than relying on that label alone.

The isolated fixture uses the documented `DISABLE_PATCH_MOD_CHECK=true` setting
to avoid the Fugue/Scalar recommendation prompt while keeping the root-only
mod inventory. The server uses noninteractive console settings, an ephemeral
loopback port and a fresh world. Explicit user EULA acceptance is retained in
its run evidence. Foundation uses its shipped default classloader.

Earlier failed/uncollected runs remain under `run/installed/`: client 001 reached
the recommendation prompt; client 002 exposed the version-label assumption;
server 001 exposed archive-URL parsing and a console linkage failure caused by
the harness's userdev classloader override. The corrected runs above are the
qualification evidence; earlier attempts were not rewritten or recollected.

Optional MUI has compile/JVM-test evidence only on this target; its A1 native
qualification remains separate. There is no full-pack, physical-input or human
visual acceptance claim. R1 program resources and R0 rendering feasibility are
the next implementation slices; this milestone does not implement those APIs.

## Dependency and JDK provenance

The [current API seam audit](p0-api-seams.md) records exact upstream revisions,
Kirino/native resource ownership and hidden userdev APIs. The inspected existing
seams remain sufficient; P0 adds no Mixin or native ownership replacement.
Its static Applet/reflective-write candidates do not establish executed failures.

The installed Temurin distribution matches the official Adoptium Windows x64
MSI: 118,657,024 bytes, SHA-256
`7983e6655af9fd546d1f5d9f9aa9ef83d2b5b32b32c51c77c2d44266826f3f95`.
Official release responses and the exact version API response were retained
locally and are not published. Runtime and compiler executable identities are
recorded by each qualification tool.

## Reproduction

```powershell
python verification/build_receipt.py --run-id p0-build-root-01 --profile root
python verification/build_receipt.py --run-id p0-build-all-01 --profile all
python verification/inspect_infrastructure.py --profile root --run-id p0-consumer-root-01
python verification/inspect_infrastructure.py --profile all --run-id p0-consumer-all-01
python -m unittest discover -s verification/native -p 'test_*.py' -v
python -m unittest discover -s verification/installed -p 'test_*.py' -v
```

Run names must be fresh. See [installed reproduction](../verification/installed/README.md)
and [userdev reproduction](../verification/native/README.md) for their distinct
launch/collection routes. Keep source and artifact inputs frozen from preparation
through collection; a changed candidate requires a new run.
