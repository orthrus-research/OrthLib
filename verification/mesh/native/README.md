This experiment measures OrthLib's native mesh preparation stage and selected
exported API boundaries. Production uses the shipped `UnpackedBakedQuad.Builder`
and eagerly retains ordinary packed `BakedQuad` objects. `DIRECT_ITEM` is a
private verification candidate; this experiment does not select or install it.
The registered cases and gates are in [profile.json](profile.json).

The exact target is Temurin `26.0.2.1+1`, ordinary Java 26 classfiles, Cleanroom
`0.7.14-alpha` and its supplied native classes, as locked by
[platform.json](../../platform.json). JMH is `1.37`; dependency hashes come from
[dependencies.json](../dependencies.json). These are standalone MCP-mapped
native-class executions. Installed SRG world lighting, AO, chunk cancellation,
publication, GL upload and retirement require the separate native fixture.

The selected exported development artifact is
`<root>\.worktrees\qualification-mesh-01\build\libs\orthlib-0.5.0-dev-mcp.jar`,
SHA-256
`945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b`.
Its passed build receipt is
`<root>\.worktrees\qualification-mesh-01\evidence\p0\mesh-build-01\build.json`.
Preparation verifies that artifact's bytes against the fresh development output
in the receipt, checks the exact platform and all mesh/G1 production source
hashes, and preserves the receipt. The build's 349 passing JVM tests remain
build evidence; benchmark and native qualification results have their own
receipts.

Prepare from `<root>` after all benchmark Java sources are settled:

```powershell
Set-Location <root>
$meshCandidate = '<root>\.worktrees\qualification-mesh-01\build\libs\orthlib-0.5.0-dev-mcp.jar'
$meshBuildReceipt = '<root>\.worktrees\qualification-mesh-01\evidence\p0\mesh-build-01\build.json'
$meshClasspath = '<root>\.local\master-plan-2-implementation-20261106\mesh-classpath.json'
python verification/mesh/native/run.py prepare --run-id native-plan-001 --candidate $meshCandidate --build-receipt $meshBuildReceipt --classpath-manifest $meshClasspath
```

Preparation requires a fresh run identifier. It compiles the verification source
with the pinned JDK, runs semantic and retained-graph oracles, and writes under
`<root>\.local\mesh-native\native-plan-001`. It performs no statistical
timing. The `testTask` manifest supplies ordered external dependency JARs only:
repository outputs and all class directories are excluded. The exported
candidate, pinned JMH dependencies and admitted external JARs are copied into
the run's `classpath` directory. The Java process uses those copies through a
small manifest classpath JAR; it does not resolve resident production classes.

Measure calibration only after the coordinating agent grants a quiet CPU
window. The flag records that coordination; it must not be supplied in advance.

```powershell
python verification/mesh/native/run.py measure --run-id native-plan-001 --suite calibration --quiet-window-confirmed
```

Proceed only when the calibration receipt reports `calibrated` and the next
quiet measurement window has been granted:

```powershell
python verification/mesh/native/run.py measure --run-id native-plan-001 --suite packing --quiet-window-confirmed
python verification/mesh/native/run.py measure --run-id native-plan-001 --suite boundary --quiet-window-confirmed
python verification/mesh/native/run.py measure --run-id native-plan-001 --suite concurrent --quiet-window-confirmed
```

An unstable or failed attempt is preserved. A run or suite directory cannot be
overwritten. Every comparative suite verifies the exact preparation identity
and rereads the calibration's raw case files, aggregate, hashes, registered
configuration and stability. A calibration from another candidate or dependency
snapshot cannot unlock measurement. Benchmark source, profile or validation
tool changes require a new preparation; thresholds are not adjusted after
comparative results.

| Suite | Exact registered work | Cases | Workers |
| --- | --- | ---: | ---: |
| Calibration | Native builder packing: 1, 7 and 4096 quads; 32-material catalog | 3 | 1 |
| Packing | Native builder and direct ITEM packing; 1, 6, 256 and 4096 quads; 1- and 32-material catalogs | 16 | 1 |
| Boundary | Actual plan bake at 6/4096 quads and both catalogs; source admission, one-in-four rebake, selection and native pipe at 6/4096 quads with 32 materials | 12 | 1 |
| Concurrent | Native pipe at 6/4096 quads with 32 materials | 2 | 4 |

All cases use three forks, five warmup iterations and five measurement
iterations. Ordinary suites use 0.5-second warmups and 0.3-second measurements;
calibration uses 1-second warmups and six 0.5-second measurements. Forks use
`-Xms512m -Xmx512m -XX:+UseG1GC --illegal-final-field-mutation=deny`.
The allocation profiler is `gc`; timings are nanoseconds per whole operation.
The retained-graph oracle uses the same heap/GC flags, with its instrumentation
agent and reflective access added only to that separate JVM.

The runner requires complete registered rows and every fork/iteration sample.
Both reference and candidate must have relative 99.9% confidence error at most
20% and maximum per-fork first-two/last-two mean drift at most 15%. A stage
benefit additionally requires at least 10% lower time and disjoint confidence
intervals. The adverse gate requires both over 15% and over 50 ns/op regression,
with disjoint intervals. These are per-stage classifications, not automatic
production selection. A declared 32-material catalog uses only
`min(quads, 32)` distinct materials for smaller batches.

`pack` compares warmed, equivalent packing stages over already admitted source.
Both strategies resolve the same sprite catalog, copy native ITEM format,
validate geometry after float conversion, sample and validate interpolated UVs,
and construct equivalently grouped immutable packed quads. Temporary arrays,
builder work and container allocations inside that stage are included. The
semantic oracle compares every packed word, cull bucket, face, tint, sprite,
diffuse flag and native attribute sequence against the actual exported
`MeshPlan`, including channel endpoints, all six faces, reflection, shear,
nonuniform scale, nonfinite UV rejection and float-collapse rejection.

`planBake` measures actual exported `MeshPlan.bake`, including its owner checks,
resource identity, validation and grouping. `sourceAdmission` constructs fresh
`Point3`, `MeshVertex`, `MeshQuad`, `MeshMaterial` and `MeshDefinition` objects
from detached primitive caller inputs; affine transformation of those input
coordinates happened earlier and is excluded. `oneInFourRebake` prepares a new
plan on every fourth invocation, keeps the prior plan until preparation
succeeds, then logically closes and replaces it. It reports the amortized whole
operation, not an isolated replacement latency. `selection` exercises actual
capture identity checks with a standalone host; those object identities do not
represent a Minecraft rebuild request.

`pipe` invokes the actual packed native `BakedQuad.pipe` implementation and
writes every attribute to a preallocated bounded sink. Four-worker cases share
the same immutable packed input and use separate sinks. They measure this CPU
boundary without world lighting, AO, borrowed `BufferBuilder` writing, upload or
chunk publication. Trial setup, class loading and prior input transformation
are outside timed operations. These measurements therefore establish warmed
costs, not first-use startup or complete chunk rebuild costs.

Retained memory is measured separately by bounded identity graph traversal and
`Instrumentation.getObjectSize`, using the exact running JVM's shallow object
sizes, including headers and alignment. Shared identities are counted once.
The reported primitive-array shallow bytes include array headers; the explicit
packed payload is separately `quadCount * 4 * 28` bytes. Owned quad arrays,
formats, lists, maps and plan/model objects are included. Borrowed source input,
atlas tokens, sprites, owner callbacks, native global format elements and
shared global objects are excluded from plan ownership. The immutable source
description graph is reported separately, with borrowed material ID strings
excluded.

Both packing strategies finish with the same ordinary packed native object
graph; the oracle requires equal bytes, object counts and type counts. A graph
that deliberately retains `UnpackedBakedQuad` and its float arrays is reported
as a counterfactual. Production already discards that staging representation,
so its larger graph is not a production-retention saving available to direct
packing. JMH `gc.alloc.rate.norm` reports total allocation per timed operation,
including temporary construction work, separately from retained graph sizes;
it is not peak live memory.

The JSON field `completedOldPlusNewPublicationGraph` denotes the union of two completed
plans at the publication boundary, with shared objects counted once. It does
not include all transient builder allocations during construction and is not
a measured maximum construction peak. Logical close does not imply physical
garbage collection, and none of these CPU graphs includes driver memory.

Inspect `preparation.json`, `oracles.json` and each suite's `receipt.json` for
actual status. The run preserves source ZIP and hashes, build/classpath input
manifests, copied JARs, generated classes and JMH metadata, exact argument files,
logs, CPU identity, complete raw fork samples and allocation metrics. A prepared
run or a favorable packing ratio alone establishes no installed-native or
full-pack qualification, and no production optimization is automatic.

The runner's evidence-admission tests launch no JVM:

```powershell
python -m unittest discover -s verification/mesh/native -p 'test_*.py' -v
```
