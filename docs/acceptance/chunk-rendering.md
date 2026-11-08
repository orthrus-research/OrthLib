# R0 live chunk seam acceptance

Registered before fixture implementation on 2026-11-06. This profile supplements
the synthetic native rendering profile; it does not freeze a production mesh API.
Only the exact Java 26 / selected Cleanroom / supplied LWJGL target is eligible.

The isolated client creates a fresh flat integrated world under its own game
directory. A fixture-owned `RenderChunk` and `ChunkRenderDispatcher` use native
capture, native worker CPU emission, native upload scheduling and native compiled
chunk publication. The normal world renderer remains independently owned by
Minecraft. The fixture subclass delegates publication unconditionally: observation
must not reject stale publications and thereby manufacture a passing result.

The host records request, world incarnation and resource generation when a native
request captures its real `ChunkCache`. The cache is a live view of captured
native chunks, not an immutable snapshot. Instrumented overrides count actual
native block/light reads and their threads without replacing returned values.

Required cases are successful worker emission and owner-thread VBO upload;
supersession after CPU preparation; actual resource reload after explicitly
cancelling an in-flight native request; and world retirement after cancellation.
The host owns those cancellation boundaries. No automatic world/atlas revision
checking is attributed to vanilla `RenderChunk.setCompiledChunk`.

The fixture holds a worker only after the native rebuild has completed CPU work.
The owner continues ticks, performs the applicable invalidation, then releases
the bounded latch. A stale native publication is recorded as a failure rather
than suppressed. A fresh replacement must publish after supersession and reload.
Native buffers must contain finite BLOCK-format positions/UVs and valid packed
light data, then be deleted on their context thread. Fixture worker threads must
be stopped before context destruction.

Assertions are an exact inventory in `verification/chunk/runtime.py`; receipts
also retain numerical thread/request/generation/read/upload/retirement evidence.
Native world and returned-main-menu PNGs supplement the assertions. They do not
constitute human visual acceptance. Source/build, installed execution, collector
acceptance and any consumer/full-pack integration remain separate statuses.

Limits: no strict nonloading world-query claim; no immutable live-cache claim;
no custom consumer model, full machine/pipe matrix, normals/tint/emissive coverage,
renderer replacement, global dispatcher ownership, or consumer migration. Those
remain separately gated by the plan and obligation inventory. The standalone
probe is excluded from every production artifact and accepts only its isolated
launcher identity. The integrated client does not write a dedicated-server EULA
file. Existing authorization covers OrthLib's isolated test servers.

Publication-thread assertions cover the tested nonempty solid-layer rebuild
whose upload futures run on the context owner. They do not generalize to empty
rebuilds, for which native completion scheduling can differ. The numerical
`currentRequestId` / `publishedRequestId` pair records the successful post-reload
publication; the subsequent cancelled request is separately `retiredRequestId`.

Accepted on 2026-11-06 for this scope: `chunk-build-02` passed 316 build tests;
installed `chunk-native-01` passed all 26 native checks and collector admission.
Independent source, attempt-record, hash and capture review found no blocking
defect. [Exact evidence and limits](../chunk-native-validation.md) preserve the
failed first build and distinguish the world-renderer image from private VBO
upload evidence. No full-pack or human visual acceptance is implied.
