# Consumer infrastructure validation

OrthLib **0.3.0-dev** implements the authorized presentation, lifetime and data
sequence on Java 25 and Cleanroom 0.7.12-alpha. Changes are local on
`feat/consumer-infrastructure`; no consumer migration, push or publication is
included.

## Delivered contracts

| Stage | Delivered behavior | Consumer example |
| --- | --- | --- |
| Presentation | Bounded PNG validation, separately packaged MUI image/region/color bindings, current-epoch resolution, native fallback and explicit native theme selection. | [MUI host](mui-integration.md) |
| Lifetimes | Exclusive closeable scopes with identity leases and reverse cleanup; cooperative cancellation and latest-request publication through existing guarded ownership. | [Resource and task ownership](resource-task-lifetimes.md) |
| Data | Bounded original bytes, strict UTF-8, complete forward migration routes, original rejected-data retention and required-atomic file replacement with explicit failure effects. | [Documents and persistence](documents-and-persistence.md) |

Core remains free of Minecraft, loader, GL and MUI linkage. Root embeds core;
the optional adapter and development-only testkit remain separate. No Mixin or
global screen/resource/executor hook was introduced.

## Build and standalone verification

Executed on Temurin JDK `25.0.3+9-LTS`:

```powershell
.\gradlew.bat build nativeProbeJar --rerun-tasks --no-build-cache --console=plain --max-workers=4
python verification/inspect_infrastructure.py --run-id consumer-infrastructure-02
python -m unittest discover -s verification/native -p 'test_*.py' -v
```

The fresh build passes **251 JVM tests**: 193 core, 38 common/client, 9 MUI
integration and 11 testkit. There are no failures, errors, skips or compiler
warnings under `-Xlint:all`. Gradle reports existing deprecated features; this
does not establish Gradle 10 compatibility. Three Python tool checks pass.

The exported standalone core JAR compiles an external JDK-only consumer and
passes **11 checks in each of two fresh JVMs**. The second process reads the
persisted current-version document without running migrations again. Both check
one-shot/reverse cleanup, stale completion rejection, admitted publication,
complete migrated values, preserved original bytes and persisted readback.

Artifact inspection checks Java 25 classfiles, identical embedded/standalone
core bytes before remapping, absence of optional integration linkage in core and
root, a common entrypoint without client linkage, and exclusion of probe/testkit
classes from production artifacts. The build independently verifies the exact
official MUI runtime/development hashes before adapter compilation.

Evidence: [build log](../evidence/consumer-infrastructure-build.log),
[artifacts, tests, source fingerprints and consumer results](../evidence/consumer-infrastructure.json).
The source digest in that record is
`8d4f566c4d8de6ba17f5949927495e3b82fa115fd9598739e1198f913785ccb6`.

## Isolated native presentation

| Final run | Result | Evidence |
| --- | --- | --- |
| `presentation-mui-02` | **48 assertions, 8 framebuffer captures** | [collection](../evidence/presentation-native/presentation-mui-02/collection.json), [receipt](../evidence/presentation-native/presentation-mui-02/receipt.json) |
| `presentation-base-01` | **5 assertions, 1 framebuffer capture**, with MUI and adapter absent | [collection](../evidence/presentation-native/presentation-base-01/collection.json), [receipt](../evidence/presentation-native/presentation-base-01/receipt.json) |

Each run starts in a fresh project-owned directory and never opens a player
world or connects to a server. The same **145-file source inventory** and actual
candidate/dependency hashes are verified before launch and at collection. Full
receipts and captures are retained under `evidence/presentation-native/`; the
original runs additionally retain candidate JAR snapshots and complete logs
under `run/native/<id>/`.

Actual framebuffer pixels verify the production adapter's initial image/style,
named UV region, manifest binding/color changes on the same open panel, changed
PNG bytes at the same resource path after native texture reload, native fallback
and resized layout. Assertions also cover missing/corrupt/wrong-size PNGs,
rejected manifests, explicit null/default reset, native theme selection, three
close/open cycles, provider removal/cache invalidation and survival of a
borrowed Minecraft texture after OrthLib cleanup.

Representative captures: [initial](../evidence/presentation-native/presentation-mui-02/screenshots/01-initial.png),
[manifest reload](../evidence/presentation-native/presentation-mui-02/screenshots/02-manifest-reload.png),
[same-path texture reload](../evidence/presentation-native/presentation-mui-02/screenshots/03-texture-reload.png),
[resized](../evidence/presentation-native/presentation-mui-02/screenshots/07-resized.png).
These are procedural functional fixtures, not consumer artwork or human design
acceptance. [Reproduction and collection](../verification/native/README.md).

MUI 3.1.6 retains wrappers when closing to the main menu because Minecraft
substitutes a menu before MUI's null-screen cleanup branch. The fixture releases
its bridge at `ModularScreen.onClose` and invokes the pinned native cleanup
branch only after confirming that every retained wrapper belongs to its own
screen. This uses a public event handler on an internal MUI class. It is explicit
fixture-host compatibility glue, not a production adapter feature or a global
hook. Consumer screen lifetime and mixed/foreign stack behavior remain with the
consumer. The failed `presentation-mui-01` fixture rehearsal is preserved and
excluded from qualification.

## Exact artifact identities and limits

| Artifact | SHA-256 |
| --- | --- |
| Installable `build/libs/orthlib-0.3.0-dev.jar` | `5630deba2b8b9b512d9f930bd0c9264a68bb2ae10079d4c0c882b5b452c5fa5d` |
| Installable `build/libs/orthlib-0.3.0-dev-mui.jar` | `aa90f93b46033743e90a1e9cb75af1c0ef57425c677200df8932aa420eefcede` |
| Native-tested MCP `build/libs/orthlib-0.3.0-dev-mcp.jar` | `9bbbbe2a1fba6e94687e3e2fe4e3033a4a9c79eeb9908836cec0f25488b21aa2` |
| Native-tested MCP `build/libs/orthlib-0.3.0-dev-mui-mcp.jar` | `194c4c4355c9e2a4f8f91f6e7a5ded061e97ff296063b71211d41e83fa851f70` |

Native qualification covers the packaged **MCP development JARs on Cleanroom
userdev**. The distinct installable SRG JARs were built, inspected and retained;
they were not launched in an installed game. No full-pack, dedicated-server,
machine/network synchronization, physical-input, human acceptance or whole-game
performance claim follows from these checks.

File persistence tests cover the actual local test filesystem and injected
write/force/close/move/cleanup failures. A required atomic move can be unsupported
on another provider. Forcing the temporary file does not establish directory or
power-loss durability. `ResourceScope` detachment cannot prove that a failing
backend physically reclaimed a resource, and a task cancellation signal does not
stop an executor. Those limits are part of the documented public contracts.
