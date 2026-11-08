# Native mesh preparation result: native-plan-002

The shipped native builder remains production code. The private direct ITEM candidate passed exact parity and all eight registered packing-stage benefit gates. Root retained the shipped native builder for current R2: the native API is sufficient, six-face actual preparation is about 4 microseconds on this host, and there is no adopter preparation-frequency or budget evidence requiring a replacement. The faster direct ITEM candidate remains private verification code. This experiment made no production change.

Calibration passed 3/3 cases. Packing passed stability in 16/16 measurements; actual exported boundaries passed 11/12, and four-worker native piping passed 2/2. Six-quad selection is **inconclusive** because its maximum per-fork drift was 15.91%, exceeding the registered 15% limit. It was preserved without rerunning or retuning.

The exact exported MCP artifact is `orthlib-0.5.0-dev-mcp.jar`, SHA-256 `945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b`. It comes from `.worktrees/qualification-mesh-01/evidence/p0/mesh-build-01/build.json` (349 passing JVM tests). The separately installed native fixture is separate evidence; these measurements execute MCP-mapped native classes headlessly. The installed native phase-cost gate subsequently passed 47 checks: [native receipt](<root>/.worktrees/qualification-mesh-costs-02/run/mesh-native/mesh-native-costs-01/evidence/receipt.json), [collection](<root>/.worktrees/qualification-mesh-costs-02/run/mesh-native/mesh-native-costs-01/evidence/collection.json). Its [fresh build](<root>/.worktrees/qualification-mesh-costs-02/evidence/p0/mesh-costs-build-01/build.json) passed 349 JVM tests, with source digest `dddfbfb9cbd24f68c0e72f57cd7762fd5f2d369b4be5306ddb6a10718e25a464` and the identical exported MCP artifact. The independent installed SRG observations do not change this standalone CPU benchmark scope or establish a direct-candidate game speedup. Short native CPU samples may be reported as 0 at the coarse thread CPU clock resolution; that does not mean zero work. See the [consolidated mesh validation](<root>/docs/mesh-validation.md) for the native phase boundaries and evidence.

Temurin 26.0.2.1+1; Cleanroom 0.7.14-alpha; JMH 1.37; Windows 11; Intel Core i9-13900K (24 cores/32 logical processors). Three forks per case, fixed 512 MiB heap/G1; ordinary cases have 5 x 0.5 s warmup and 5 x 0.3 s measurements. Calibration has 5 x 1 s warmup and 6 x 0.5 s measurements. The root coordinated the quiet window; snapshots before and after calibration/comparison showed the unrelated idle Gradle daemon PID 56464 and no game JVM. There was no CPU affinity or broad system-isolation claim.

## Packing stage

Both strategies resolve the same admitted material catalog, qualify native ITEM format, check geometry after float conversion, sample and check atlas UVs, pack every attribute, group cull buckets and create immutable containers. Actual exported `MeshPlan.bake` is measured separately. Values below are per complete batch; N/D denotes native builder/direct ITEM. Confidence error is the relative 99.9% interval half-width; drift is the maximum per-fork first-two/last-two change. All rows passed the registered confidence, drift and benefit gates.

| Quads | Catalog | Native ns/op | Direct ns/op | D/N time | N/D allocation B/op | N/D CI error % | N/D drift % |
| ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 774.22 | 200.23 | 0.2586 | 3,296.02 / 1,728.00 | 2.54 / 6.42 | 1.36 / 8.53 |
| 1 | 32 | 996.27 | 410.90 | 0.4124 | 3,416.02 / 1,848.01 | 3.12 / 1.42 | 3.34 / 2.81 |
| 6 | 1 | 3,800.58 | 466.96 | 0.1229 | 13,024.09 / 3,616.01 | 3.43 / 4.60 | 0.50 / 4.67 |
| 6 | 32 | 4,017.97 | 666.61 | 0.1659 | 13,144.09 / 3,736.02 | 2.86 / 1.07 | 1.72 / 0.67 |
| 256 | 1 | 182,334.34 | 12,690.59 | 0.0696 | 493,180.26 / 91,776.30 | 1.59 / 8.42 | 2.51 / 1.91 |
| 256 | 32 | 152,156.72 | 12,612.41 | 0.0829 | 493,299.55 / 91,896.29 | 1.08 / 5.24 | 1.68 / 2.99 |
| 4096 | 1 | 2,779,059.89 | 191,300.63 | 0.0688 | 7,854,032.98 / 1,431,444.47 | 0.90 / 2.99 | 1.10 / 1.79 |
| 4096 | 32 | 2,357,779.92 | 189,234.64 | 0.0803 | 7,854,143.20 / 1,431,564.42 | 1.09 / 4.49 | 1.49 / 1.56 |

Direct/native time ratios range from 0.0688 to 0.4124; allocation ratios range from 0.1823 to 0.5410. Final native/direct batch graph bytes, objects and type counts are identical. Direct packing changes neither final plan retention nor the later native pipe boundary. A stage ratio is not a measured whole-plan or game improvement.

## Actual exported boundaries and native pipe

`sourceAdmission` constructs fresh Point3, MeshVertex, MeshQuad, MeshMaterial and MeshDefinition from detached primitive caller inputs; prior affine transformation is excluded. `oneInFourRebake` is the amortized operation with replacement on every fourth call, old plan live until success, then logical close. `selection` checks explicit standalone host identities. `pipe` is shipped BakedQuad.pipe into a bounded recording IVertexConsumer; it is distinct from installed BlockModelRenderer lighting, AO and BufferBuilder emission.

| Operation | Quads | Catalog | Workers | ns/op | Allocation B/op | CI error % | Max fork drift % | Stability |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| planBake | 6 | 1 | 1 | 3,896.05 | 13,264.09 | 1.70 | 0.90 | pass |
| planBake | 6 | 32 | 1 | 4,423.15 | 15,120.10 | 3.24 | 6.09 | pass |
| planBake | 4096 | 1 | 1 | 2,461,247.92 | 7,854,257.60 | 1.96 | 2.96 | pass |
| planBake | 4096 | 32 | 1 | 2,473,163.15 | 7,856,113.88 | 1.98 | 1.68 | pass |
| sourceAdmission | 6 | 32 | 1 | 4,069.06 | 9,576.09 | 3.78 | 3.14 | pass |
| sourceAdmission | 4096 | 32 | 1 | 760,338.20 | 2,496,633.76 | 0.91 | 0.77 | pass |
| oneInFourRebake | 6 | 32 | 1 | 1,096.38 | 3,784.03 | 1.85 | 0.48 | pass |
| oneInFourRebake | 4096 | 32 | 1 | 613,402.36 | 1,964,032.45 | 1.71 | 3.12 | pass |
| selection | 6 | 32 | 1 | 2.88 | 16.00 | 8.83 | 15.91 | **inconclusive** |
| selection | 4096 | 32 | 1 | 2.93 | 16.00 | 3.73 | 5.48 | pass |
| pipe | 6 | 32 | 1 | 1,284.28 | 336.03 | 2.15 | 0.45 | pass |
| pipe | 4096 | 32 | 1 | 897,490.39 | 229,396.82 | 0.96 | 0.96 | pass |
| pipe | 6 | 32 | 4 | 5,712.05 | 336.04 | 8.76 | 8.07 | pass |
| pipe | 4096 | 32 | 4 | 3,233,410.24 | 229,400.21 | 7.36 | 6.99 | pass |

Selection allocates 16 B/result. Native pipe allocation scales approximately with quad count: 336 B for six quads and 229,397 B for 4,096 quads, approximately 56 B/quad. There is no zero-allocation or fixed-floor claim. Both four-worker cases are stable but have higher elapsed ns/op than their separate one-worker cases; no scaling improvement or cause is inferred.

## Exact parity and retention

The standalone oracle passed **434,224 assertions**, covering every native ITEM word and metadata field, all six geometric faces and all queried cull buckets (two populated cull directions in the registered input generator), all 256 values in every color channel, transformed signed normals, exact negative half-rounding boundaries and adjacent floats, actual interpolated UVs, invalid numeric rejection, unchanged input arrays after native piping, four distinct concurrent sinks, and the maximum 16,384 quads/materials.

| Quads | Catalog | Packed payload B | Actual plan owned graph B | Completed old+new publication graph B |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 112 | 704 | 1,408 |
| 1 | 32 | 112 | 704 | 1,408 |
| 6 | 1 | 672 | 1,624 | 3,248 |
| 6 | 32 | 672 | 1,624 | 3,248 |
| 256 | 1 | 28,672 | 44,672 | 89,344 |
| 256 | 32 | 28,672 | 44,672 | 89,344 |
| 4096 | 1 | 458,752 | 705,152 | 1,410,304 |
| 4096 | 32 | 458,752 | 705,152 | 1,410,304 |
| 16384 | 16384 | 1,835,008 | 2,818,688 | 5,637,376 |

These graphs use Instrumentation.getObjectSize and bounded identity traversal, including real object/array headers and alignment. Explicit borrowed atlas/sprite/owner callback identities, native global format elements, cached offset Integer identities, global singleton arrays, enums/classes and borrowed source ID strings are excluded and recorded. Source-description graphs are separate. Trial setup retains additional shared/worker fixtures; its entire heap is not represented as one production plan.

Two completed plans at publication are not construction peak. Separate representative staging component snapshots report a populated native Builder graph of 880 B (including an 832 B nested-float-array subset), a 160 B float geometry scratch, resolved-sprite references, mutable buckets, copied containers and overlap. Those rows overlap and must not be summed into a peak. Copy helpers, temporary varargs, transition objects, JIT liveness, scalar replacement and unreclaimed garbage prevent a total-peak claim here. Allocation B/op is separately measured and is not live retention. Logical close does not establish physical GC reclamation. Production already discards UnpackedBakedQuad float arrays; its counterfactual retained graph is not a production saving.

## Evidence and decision boundary

Exact receipts, raw fork samples, commands, compiled classes, copied dependency JARs, source ZIP, process snapshots and oracle output are under `<root>/.local/mesh-native/native-plan-002`. The companion JSON records receipt SHA-256 values and all result fields. Preparation `native-plan-001` is preserved as superseded staging-accounting evidence; it has no timing results. The 002 correction excluded the exact shared ArrayList empty-array identities before timing, with unchanged protocol and production candidate.

The registered limits remain 20% relative confidence error and 15% maximum per-fork drift. A packing benefit requires at least 10% lower mean time plus disjoint 99.9% confidence intervals; adverse classification requires both over 15% and over 50 ns/op regression plus disjoint intervals. All failed/inconclusive rows remain in evidence. No direct packing production change, installed-native candidate requalification, game-time gain, total construction peak or full-pack acceptance is established by this result.
