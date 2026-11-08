# R2 native phase-cost registration

Registered on 2026-11-06 before execution of the instrumented fixture. The earlier
`qualification-mesh-01` / `mesh-native-01` result remains correctness evidence;
its timeouts are not phase-cost observations. The next run must preserve all 46
registered geometric/lifecycle checks and add `mesh_native_costs`. This document
is copied and SHA-256 bound by preparation, independently of the source archive.

The workload remains the seven requests registered in [R2 native acceptance](r2-native.md):
baseline, superseded, replacement, reload-stale, reload-current,
callback-invalidated and world-retired. Only requests 1/3/5 publish. Requests
2/4/7 deliberately wait on a bounded latch after their initial CPU/direct work.
Those waits are measured separately and never interpreted as ordinary cost.

Measurements use `System.nanoTime` elapsed intervals and enabled
`ThreadMXBean.getCurrentThreadCpuTime` CPU intervals on the executing platform
thread. The exact sample records, count and thread identities are retained; no
warmup, steady-state claim, confidence interval, speedup or performance acceptance
threshold is inferred from this small correctness workload. Initial observations
can include class initialization/JIT/cold caches; subsequent and reload labels
identify sequence only. Counter/clock overhead is not subtracted. All durations
are nonnegative integers bounded by the fixture's 300-second deadline.
Relative timestamps are bounded by the launcher's 1,200-second maximum; they
include startup before the fixture's own deadline starts.

* Preparation records both actual model-bake generations, each with body (6),
  overlay (1) and plate (6) quads. A separate setup interval covers native sprite
  lookup and consumer definition construction. Each `MeshPlan.bake` interval
  includes its validation, native quad packing and model construction; excludes
  atlas stitching, source construction, model registration and the surrounding
  resource reload. Packed payload bytes count the ITEM int-array contents only
  (112 bytes/quad), excluding object headers, maps and metadata.
* Every direct call retains its own setup, `MeshPlan.emit`, inspection and host
  finalization/reset intervals. Setup includes a fresh `BufferBuilder(4096)`
  (4096 ints requested, not bytes), BLOCK begin, four sentinel vertices and the
  before-state copy. Emission includes native world/light/tint/AO reads and
  injected-exception recognition; it excludes setup, result classification,
  after-state copies, comparison,
  finalization/reset and upload. Record actual before/after buffer capacity,
  vertices and used bytes, smooth/flat mode and normal/exception/cancellation
  outcome. This is a separate mesh-only host buffer, never the chunk sink.
  Rejected, invalidated and exceptional calls remain in the data, with their
  actual partial-output counts. Initial/smooth/flat/recovery calls are separate
  samples, not paired benchmark estimates.
* Native rebuild wall/CPU intervals bracket only `super.rebuildChunk`. They cover
  the whole native chunk, including vanilla terrain, mesh callbacks, lighting,
  counters, layer buffer begin/finalize and native visibility/sorting work;
  they exclude the later direct-oracle calls, latch waits, upload and publication.
  Per-layer staging capacity and used vertices/bytes are observed immediately
  afterward, before the worker returns. These whole-chunk counts must not be
  presented as mesh-only counts. No allocation or GC measurement is inferred.
* Relative monotonic timestamps identify request capture, worker entry, native
  rebuild start/end, worker return and publication callback entry/exit. The
  post-rebuild-to-publication interval includes fixture direct checks. The
  worker-return-to-publication interval excludes those checks and deliberate
  latch waits, but includes native scheduling, owner frame/queue waiting and
  upload submission/completion as observed by the native upload future. It is not
  isolated GPU execution time or isolated upload-call CPU
  time. The public publication callback has its own owner wall/CPU interval;
  uploads already completed before this callback. Unpublished attempts retain
  null publication timestamps/latencies, not zero-cost samples. No polling wait,
  sleep, GPU query, forced synchronization or extra GL call is added.

The receipt carries bounded structured `nativeCosts`, linked by request/world/
atlas identities to its original detailed attempts. The collector independently
checks exact sample inventory, timing order, thread identity, output sizes,
capacity bounds and phase exclusions. It rejects omitted/tampered/nonfinite/
boolean/negative/excessive timings and cross-attempt substitutions even if the
fixture assertion passes. The collection binds receipt bytes, registration,
source archive, launcher input fingerprint, runtime and installed artifact hashes.
All published observations belong to those exact inputs and hardware only.

No production source change, consumer integration, general performance benefit,
allocation improvement, full-pack qualification or human visual acceptance is
authorized or established by this measurement addition. Private JMH preparation
comparisons remain a separate evidence lane.
