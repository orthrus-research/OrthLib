# R2 exported consumer acceptance

Registered 6 November 2026 against the settled public mesh API, before the
external fixture implementation or execution. This gate is separate from R2's
native output, lifecycle and performance acceptance.

`verification/MeshConsumerProbe.java` compiles independently against the exported
core JAR and the exported root MCP JAR, then executes with only that artifact and
the consumer classes. It covers all six box orientations, nonunit downward UV
mirroring, reflection/nonuniform transforms, explicit culling policy, immutable
ordered geometry/material snapshots, bounded numeric/catalog/list admission and
malformed/degenerate/nonconvex geometry. Maximum counts and hostile list sizes
must be checked without trusting a caller's unbounded copying implementation.

`verification/inspect_mesh_consumer.py` additionally materializes a fixed Java
consumer source from its recorded runner. Its separate nested workflow compiles
the real `MeshPlan.bake`, atlas model borrowing, request selection, native
flat/smooth emission and owner retirement calls against the exported MCP artifact
and explicitly supplied native compile JARs. The generated outer class executes
only public `MeshCapture` and `MeshEmission` data/admission checks, with those
native compile dependencies absent at runtime. Constructing a capture does not
evaluate its host callbacks; this gate does not claim to execute request/atlas
assessment, baking or buffer writes.

Acceptance requires:

- The exact Java 26 target, ordinary classfile major/minor, and artifact platform
  identities match `verification/platform.json`.
- One successful source-bound build receipt contains both tested artifact hashes.
  Its source inventory must match the current checkout before and after this
  consumer run; historical artifacts cannot qualify a newer checkout.
  Record its source digest, the fixture/runner/helper/profile hashes, every native
  compile JAR, generated source/classes, commands, outputs and class-loading logs.
  Recheck retained inputs and the selected JDK after execution.
- No production source or output directory is on a compile/runtime classpath.
  Compile with an empty source path and annotation processing disabled. Additional
  compile dependencies must be JARs and must not supply `dev.orthlib` classes.
  Require the selected Cleanroom version in its native compile JAR manifest,
  unique providers for the required Minecraft/Forge signatures, and no hidden
  manifest classpath. Named manifest sections cannot override main identity.
- Both pure executions report exactly the named check inventory. The root data
  execution reports its independent named inventory. No Minecraft, Forge,
  Cleanroom or LWJGL class loads during any execution; the native workflow class
  must remain unloaded.
- All three compile/execute stages succeed. Reject missing/duplicate checks,
  input mutation, wrong artifacts and changed class-loading boundaries. Preserve
  a failed receipt instead of treating compilation alone as a pass.

The generated native workflow accepts caller-owned sprites, renderer, view,
state, position and a begun buffer. It does not construct a renderer, start or
finalize buffers, upload, own native resources or claim native correctness.
Those obligations remain in the separate installed fixture.

## Execution

Root executes the runner after producing the exact final artifacts; this fixture
never invokes Gradle or starts Minecraft. Supply a fresh run identifier, exported
`--core-artifact`, exported root `--artifact`, successful `--build-receipt`, and
one or more `--native-compile-jar` arguments. The runner records all passed paths
and hashes in `evidence/mesh-consumer/<run-id>/receipt.json`.

## Result

Pending exact-artifact execution. No native or full-pack qualification is claimed.
