# Program resources

`dev.orthlib.client.program` owns linked programs and their compilation
intermediates on one host-owned native context lifetime. It uses the selected
loader's LWJGL bindings. It creates no window/context, framebuffer, geometry,
texture, executor or resource-manager listener. The API is new development API;
the [R1 profile](acceptance/r1-programs.md) defines its acceptance gates.

## Context and complete use

The host supplies an owner-thread assertion and a stable identity token for its
actual context lifetime. Recreating a context requires a new identity and a new
`ProgramContext`. A wrapper that always returns the same token across native
context replacement violates the host contract. Opening returns typed
`Opened`/`Unavailable`; it requires OpenGL 2.0 shader operations. Driver/context
support does not follow from LWJGL's version number.

```java
var opened = ProgramContext.open(requireClientThread, currentContextIdentity);
if (opened instanceof ProgramContext.Opened available) {
    ProgramContext programs = available.context();
    ProgramResource panel = programs.createResource();
    var definition = new ProgramDefinition("panel", vertexText, fragmentText,
        List.of(new UniformSpec("u_resolution", UniformValue.Type.VEC2, false, null),
                new UniformSpec("u_alpha", UniformValue.Type.FLOAT, true,
                    new UniformValue.Float1(1))));
    var replacement = panel.replace(1, definition);
    if (replacement instanceof ProgramResource.Applied) {
        var borrower = panel.borrow().orElseThrow();
        try (var binding = borrower.bind(Map.of("u_resolution",
                new UniformValue.Float2(width, height)))) {
            drawConsumerGeometry();
        }
    }
    panel.close();
    programs.drainRetirements();
    programs.close();
}
```

No GL object IDs are public service handles. A borrower identifies its context,
resource and exact generation through object identity. It is unpinned until
`bind`; a replacement or close makes future binding through an old borrower
stale. Bindings must close in LIFO order. A wrong-thread close is rejected even
for an already closed binding.

Each active linked uniform must have a matching declaration. A required
declaration must be active; an optional declaration may be optimized away. An
active declaration still needs an explicit typed value or a defined default on
every binding. Unknown names, incorrect types, missing active inputs and invalid
sampler indices reject before binding/pinning. Float values must be finite.
Supported types are float, float vectors of length 2–4, int, bool, column-major
4×4 matrices and 2D sampler-unit indices. Uniform arrays, structures and other
native types reject staging explicitly. A boolean is distinct from an integer.
Sampler-unit validation does not bind or own any texture.

Definition construction validates Unicode without making an encoded copy. Its
absolute ceilings are 16 MiB source and 4096 declarations; the context's admitted
limits are checked before native work (defaults: 1 MiB and 64). Immutable source
strings can be shared among resources. There is no shared compiled-shader cache.

## Replacement, reload and deferred cleanup

`replace(revision, definition)` is synchronous on the context thread. Revisions
are positive and strictly increase for accepted attempts. Requested revision and
applied generation remain distinct when compilation, linking, layout validation,
allocation or intermediate cleanup fails. Ordinary native failure returns
`Failed`; the complete old generation stays available. Invalid caller input
throws before accepting a request. Errors retain their fatal type after cleanup.

A successful replacement publishes the entire program and its validated uniform
layout atomically. Its shaders are detached and deleted before publication. The
previous program retires, rejects new borrows/binds, and remains alive while an
existing scope pins it. This supports A bound → B bound → close/reload A → exit B
and restore pinned old A → exit A → delete old A at retirement drain. Nested
binding of the same generation restores the outer scope's complete uniform
values, so inner draws do not contaminate resumed outer draws.

Reload is another explicit replacement. The host reads/validates source resources
and forwards a new revision from its lifetime-long resource listener. OrthLib
does not register a listener that the loader cannot later unregister. A host may
prepare immutable definitions elsewhere and submit them to its existing owner-
thread dispatcher. If dispatch fails, no program request or native ownership was
accepted; discard that CPU definition according to the caller's policy. A late
dispatch to a closed resource rejects before native creation. Executors, pending
task cancellation and result publication remain with the host or its
`LatestTaskGate`; there is no hidden preparation thread to wait on during close.

Close permanently rejects acquisitions and queues unpinned owned programs. It
does not claim deletion has completed. `drainRetirements()` attempts each pending
deletion once; failures remain bounded and visible for an explicit subsequent
drain. Outstanding pins postpone queuing until their scope exits. A cleanup
dispatch failure therefore leaves the context's ledger intact; the host drains
it on the context thread. Before destroying a healthy context, close resources,
exit scopes and drain to zero.

If the context is already lost, call `contextLost()` on the owner thread. It
marks all owned handles abandoned, makes outstanding scopes inert and performs
no GL operations, including if another context is already current. Abandonment
is explicit loss of a cleanup opportunity, not successful deletion. This object
cannot be revived. No finalizer or arbitrary cleaner invokes GL.

If binding restoration itself fails, the pin and stack entry remain owned.
`recoverBindings()` retries the unresolved top entry before admitting another
binding. The diagnostic records the failure. Context loss is the terminal
alternative when restoration cannot be performed; deleting a still-bound owned
program is not used as a recovery shortcut.

## State boundary and existing native APIs

A binding restores exactly the previous `GL_CURRENT_PROGRAM` plus a resumed
outer OrthLib binding's uniform values. The host guarantees that a borrowed
foreign prior program remains alive for the scope. Framebuffers, viewport,
blend/depth/cull state, texture bindings, buffers and matrix state remain with
the host. Full-image use follows the same scope while the host borrows its own
FBO, performs the draw and restores its own framebuffer/viewport state.

The selected Kirino engine has [direct GL program wrappers](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/gl/shader/ShaderProgram.java#L50-L60)
and a [renderer](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/engine/render/core/pipeline/Renderer.java#L37-L84)
that records pipeline state in a host-owned
[`KnowledgeRuntime`](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/engine/semantic/KnowledgeRuntime.java#L10-L59).
There is no global
native current-program cache to patch. OrthLib therefore uses the public GL20
program operations at a host-owned draw boundary. A host inside a Kirino pipeline
must end/suspend its program-state claim or reassert it when it resumes; changing
native GL does not update a foreign semantic claim. This contract is explicit,
not a promise to intercept Kirino internals. The new service supplies the missing
generation/pin/replacement/retirement protocol rather than replacing the engine's
renderer or assuming ownership of its shader cache. No Mixin is required.

Snapshots are passive owner-thread reads with bounded counts and diagnostics.
They describe logical ownership and GL deletion attempts, not physical driver
memory reclamation. Performance and VRAM improvements are not claimed.

## Exported consumer verification

[`ProgramConsumerProbe.java`](../verification/ProgramConsumerProbe.java) is an
external source consumer of the exported root artifact. Its GUI replacement,
draw and disposal methods and independent full-image binding method compile
against only the packaged MCP JAR, with an empty production source path. The
full-image host remains responsible for borrowing, binding and restoring its
framebuffer and texture. The executable branch checks immutable definitions,
typed values, invalid inputs and absent-context/thread admission without a
Minecraft or LWJGL runtime classpath; it does not pretend to execute those GL
workflows in a standalone JVM.

```powershell
python verification/inspect_program_consumer.py --run-id programs-exported-01 `
  --artifact build/libs/orthlib-0.5.0-dev-mcp.jar
```

Use a fresh run ID. `--build-receipt <path>` additionally binds the consumed JAR
to a matching successful build receipt. The runner records exact artifact,
consumer, toolchain and runner hashes, compiler/runtime commands, diagnostics
and class-loading evidence. It rejects input changes during execution and keeps
the 24 executable checks separate from the compile-checked native workflows.
Actual GL behavior is qualified by the separate installed `program` profile and
its exact root/probe artifacts. A successful standalone result alone cannot
qualify drawing or native cleanup.

## Current qualification

The [exported consumer](../evidence/program-consumer/programs-exported-02/receipt.json)
passed its 24 standalone checks and compiled both workflow methods against the
packaged MCP artifact, with a matching successful build receipt and no
production source outputs on its classpath.

The 0.5.0-dev installed `program` run passed 32 program assertions alongside its
18 root/platform checks on the registered Java 26/Cleanroom target and NVIDIA
OpenGL 4.6 compatibility context. This includes the GUI and borrowed-framebuffer
workflows, all exported uniform kinds, actual compile/link/layout failures,
nested close/reload, stale borrowers and completed retirement drains. The
[capability validation report](capabilities-validation.md) records the exact
artifact, build and native receipts.

The context-loss case simulates the host's notification without destroying
Minecraft's real context; its known abandoned object is then deleted separately
by the verification host. Failure injection and actual driver failure are
distinct evidence. No consumer migration, full-pack acceptance, universal
OpenGL hardware qualification or measured VRAM improvement is implied.

## Provenance and scope

This implementation is independently authored from the registered behavior
requirements. The read-only Reloaded shader consumers at revision
`e966fcccd423444fb38dd90a61b142eb9f448f6c` were inspected as references:

| Consumer source | SHA-256 |
| --- | --- |
| `api/gui/resources/ShaderTexture.java` | `cd0c4720e4f69e0d9b2c32b28580105893a9ec525343170f92f61378f12df389` |
| `client/shader/Shaders.java` | `2479d2b59dbffc78d2b8fed8ccd1eac9da235d369d6e99386afadc17574b87a8` |

Reloaded remains responsible for source resources, draw adapters, cached-resource
policy, shader effects and migration. This is not a CCL facade and does not
preserve CCL/Reloaded types. Build, instrumented backend tests, exported fixture
and installed native qualification have separate receipts. No full consumer
migration or full-pack acceptance follows from the library fixture.
