# Installed native mesh qualification

This harness installs the exact SRG root and standalone mesh probe in a fresh
`run/mesh-native/<id>` directory, using the verified official runtime cache and
the Java 26 platform lock. It imports a private instance of the installed
bootstrap and supplies its own profile, artifact inspection and plan validator.
The installed and chunk harness sources are unchanged.

`profile.json` preserves the original 46 assertions and adds `mesh_native_costs`,
for 47 assertions, seven ordered native requests, and the
two complete 960x540 captures `screenshots/mesh-world.png` and
`screenshots/mesh-main-menu.png`.

```powershell
python verification/mesh_native/runtime.py prepare mesh-001 `
  --runtime .local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json `
  --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-mesh-probe.jar
python verification/mesh_native/runtime.py launch mesh-001
python verification/mesh_native/runtime.py collect mesh-001
```

Use the actual matching artifact version and a fresh identifier. Freeze source
and build outputs from preparation through collection. This harness does not
build its candidate artifacts or refresh the official runtime cache.

The archive must contain `dev.orthlib.verification.mesh.MeshProbeMod`, with all
class files in that fixture namespace and exactly one `mcmod.info` entry for
`orthlib_mesh_probe`. Production classes come from the separate root artifact.
The world must be newly created at
`<run>/client/saves/orthlib-mesh-<id>`, persisted, and unloaded before the fixture
returns to the main menu. The hashed Java argument file bounds processor count
to two. No user instance, existing world, or dedicated server is involved.

The collector retains exact source, target, artifact, loaded class and native
library identities. It rejects failed JVM exits, fatal process errors, omitted
assertions, foreign code sources, incomplete screenshots, and resource leaks.
Native attempts are independently reconciled with the summary observations;
successful summary counters alone cannot establish stale-work rejection.

| Native request | Case | Held after preparation | Published | Direct result after invalidation |
| --- | --- | --- | --- | --- |
| 1 | Baseline | No | Yes | None; separate exception cleanup/recovery and AO comparison |
| 2 | Superseded | Yes | No | `Rejected(REQUEST_CHANGED)` |
| 3 | Replacement | No | Yes | None |
| 4 | Reload stale | Yes | No | `Rejected(ATLAS_CHANGED)` |
| 5 | Reload current | No | Yes | None |
| 6 | Callback invalidated | No | No | `Invalidated(REQUEST_CHANGED, 24)` |
| 7 | World retired | Yes | No | `Rejected(WORLD_CHANGED)` |

All seven native attempts must finish CPU work and return on one of the two
owned workers. Capture and publication use the client owner thread. Published
request, world incarnation and atlas generation must match the captured values;
unpublished attempts must have no publication callback metadata. Atlas generation
is one for requests 1 through 4 and two for requests 5 through 7. Every attempt
must record native machine, overlay and plate callbacks, bounded block/light
reads, no foreign-thread reads and no worker GL context. Summary callback/read
counts must equal the baseline attempt, rather than an aggregate over retries.
Uploaded native output must independently contain 24 machine vertices, 24 plate
vertices and exactly 112 overlay bytes. The fixture isolates the two solid shapes
by complete-quad bounds and checks the overlay's separate nonempty cutout layer.

Each attempt also calls the exported direct emitter with a separate caller-owned
buffer. This buffer is distinct from the native chunk builder. Its initial four
sentinel vertices occupy 112 bytes. `Written(24)` appends six faces, leaving 28
vertices/784 bytes; rejection leaves all 112 bytes unchanged. Callback invalidation
returns `Invalidated` after 24 appended vertices and must finish the actual native
task before the worker can schedule an upload. These bytes cannot be published.
The injected exception may leave partial output, but must preserve the sentinel
and allow the borrowing host to finalize and reset the buffer. Every direct call
records these outcomes independently of the fixture's assertion booleans. A
subsequent `exceptionRecovery` result must be `Written(24)` using the same captured
emission guard, proving it is reusable after the injected callback failure.

The collector also requires all four native layer VBOs to be deleted and every
created body/overlay/plate plan to be retired after world teardown. Host-scoped
buffer reset is not evidence of immediate reclamation of off-heap allocation.
The source snapshot, detailed attempts, saved world identity and runtime logs
remain attached to the collected result.

This fixture covers its registered machine, overlay, plate and lifecycle paths.
Its separately registered [native cost protocol](../../docs/acceptance/r2-native-costs.md)
records bounded wall/thread-CPU observations for two actual plan-bake generations,
15 direct calls and seven whole-chunk rebuilds. Direct calls separate fresh-buffer
setup, emission, output inspection and host finalization/reset; actual retained
CPU capacity and used bytes distinguish them from native whole-chunk layer buffers.
Only successful requests have owner publication timing. Worker-return-to-publication
latency includes native scheduling, owner queue/frame waiting and upload completion;
it is not isolated GPU time. Held/adversarial waits are separately recorded.
The collector validates this inventory independently and binds a retained copy of
the preregistration by SHA-256 in the launch and collection records. Historical
46-check receipts remain historical correctness evidence and do not satisfy the
new cost protocol.

The observations do not establish general consumer parity, R3 coverage, a performance benefit,
physical-input handling, full-pack qualification, or human visual acceptance.

Run the focused tooling checks without launching Java or Minecraft:

```powershell
python -m unittest discover -s verification/mesh_native -p 'test_*.py' -v
```

The preparation test uses synthetic Java 26 class archives with the real
bootstrap copy, hashing, source-snapshot and argument-file code. It stubs JDK
inspection and runtime inputs; these tests are tooling evidence only.
