# R1 program resources acceptance profile

Registered before implementation, 6 November 2026. Platform:
`verification/platform.json`; ordinary Java 26 bytecode, no preview flags.

## Consumer obligations

Read-only consumer reference: Reloaded commit
`e966fcccd423444fb38dd90a61b142eb9f448f6c` and the current files
`gregtech/api/gui/resources/ShaderTexture.java` (`createRawShader`,
`updateRawShader`, `draw`, `dispose`) and `gregtech/client/shader/Shaders.java`
(`initShaders`, `renderFullImageInFBO`). Source is behavior reference only; the
implementation is independently authored. Reloaded migration remains separate.

Current consumer-file SHA-256 values are
`cd0c4720e4f69e0d9b2c32b28580105893a9ec525343170f92f61378f12df389`
and `2479d2b59dbffc78d2b8fed8ccd1eac9da235d369d6e99386afadc17574b87a8`,
respectively; a Git revision alone does not identify this dirty consumer checkout.

Required workflows are a GUI program's create/use/replace/reload/close and shared
immutable sources used by a full-image draw into a consumer-owned framebuffer.
Program resources own compilation intermediates and linked programs. The caller
owns geometry, framebuffer, texture/sampler binding, draw order, executors and
resource loading. A replacement keeps the applied generation on compilation,
link or uniform-layout failure; this intentionally improves the reference's
dispose-before-compile behavior.

## Registered semantic oracles

- Wrong thread or context rejects before allocation, ownership change or binding.
- Every successful create has one terminal deletion or explicit context-loss
  abandonment. Deletion failure stays visible and retryable in the retirement
  ledger; logical close does not claim completed physical deletion.
- Failure at allocation, compilation, linking or uniform discovery attempts all
  independent cleanup. Current generation survives failed replacements.
- Requested revision and applied generation differ after failed replacement.
- Borrowers bind only their exact current generation. Already active scopes pin
  retiring generations; nested B exit can restore pinned retiring A.
- Bindings close in LIFO order. Normal and exceptional scope exit restore the
  prior program, including a borrowed foreign binding whose lifetime the host
  guarantees. No other GL state is claimed to be restored.
- Every active uniform is declared and gets a complete typed value/default on
  every use. Optional means permitted absence from the linked program; omitted
  inputs never retain a previous draw's values.
- Close invalidates acquisitions immediately. Remaining scopes keep their
  objects alive until exit. Context loss abandons old IDs and performs no GL
  calls; the context cannot be revived for another lifetime.
- Retirements are held by the context until explicit drain or context loss. No
  worker dispatch, executor, finalizer or cleaner can own GL deletion.

## Limits and native evidence

Defaults: at most 64 resources and 128 retained native objects per context,
128 nested bindings, 64 declared uniforms per definition, 1 MiB UTF-8 source
per definition, 32 diagnostic entries and 4096 characters per native log.
Admission rejects excess before native creation. Limits include retiring and
failed-deletion objects. Definition data is immutable and caller-owned.

Unit tests use an instrumented backend, operation traces and injected failures.
Ownership/state violations permit zero exceptions to the oracle. Native checks
must independently verify GL object liveness/deletion, actual compile/link
failure, complete uniforms, nested restoration including close/reload,
wrong-thread/context admission, repeated cleanup and borrowed-FBO preservation.
Framebuffer checks require exact solid-color interiors (one 8-bit channel unit
tolerance), with edge/rasterization regions excluded. Source/build, exported
consumer and installed native evidence are separate gates.

The exported consumer gate compiles `verification/ProgramConsumerProbe.java`
against the exact packaged root MCP artifact with no production source-output
directory or implicit source lookup. GUI and full-image workflow methods are
compile-checked; 24 immutable-definition, validation and absent-context/thread
checks execute in a fresh JVM with no Minecraft/LWJGL classpath. The runner's
class-load log must confirm that boundary. The receipt must identify the actual
consumer and artifact bytes; native drawing and cleanup remain the installed
profile's separate evidence.

## Qualification recorded on 6 November 2026

The [exported consumer receipt](../../evidence/program-consumer/programs-exported-02/receipt.json)
passes all 24 standalone checks against the exact packaged 0.5.0-dev MCP JAR,
bound to the successful `capabilities-build-02` receipt. Both workflow methods
compile against that JAR without production source outputs, and the executable
branch loads no Minecraft, loader or LWJGL classes.

The `programs-native-01` installed SRG run passed its exact 50-check inventory:
32 program assertions plus 18 root/platform checks. It ran the actual
`orthlib-0.5.0-dev.jar` and matching program probe with MUI absent, on the pinned
Java 26/Cleanroom target and NVIDIA OpenGL 4.6 compatibility context. Actual
class-load sources, source archive and artifact/log hashes were checked against
the receipt. See the [capability validation report](../capabilities-validation.md)
for the retained build and native evidence.

This proves the registered GUI/full-image workflows, native compile/link/layout
failure handling, complete typed uniform uploads, nested restoration, deferred
retirement and the fixture's declared host-state boundary. It does not establish
GL 2-only hardware support, physical driver-memory reclamation or consumer-pack
acceptance. Allocation/deletion failure injection belongs to the instrumented
backend tests. Context-loss evidence is an explicit host-notification simulation
whose abandoned ID is separately deleted by the verification host; it does not
claim actual destruction and recreation of Minecraft's context.

No throughput or VRAM reduction claim is made. CPU layout, shared compiled
shader caching and asynchronous structured preparation are not selected by this
profile; their experiments need separate measurements after this reference
implementation exists.
