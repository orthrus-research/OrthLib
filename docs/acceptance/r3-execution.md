# R3 numeric fixture preparation

Registered 6 November 2026 before execution. This packet prepares the R3-01,
R3-02, R3-07, R3-08 and R3-09 cases from the
[coverage map](r3-coverage.md), using the actual exported mesh API. It changes no
production API and does not promote R2 or qualify R3 native rendering.

The [common profile](../../verification/r3/profile.json) and family profiles under
`verification/r3/` freeze cases and thresholds. Pure fixtures compile against an
exact exported core JAR, independently of production source directories. The
optional color-packing oracle uses the exported MCP root JAR plus separately
hashed external JARs. It invokes CPU `MeshPlan.bake` only; it launches no Minecraft
instance and creates no GL context.

## Independent oracles

| Family | Cases and independent evidence | Boundary |
| --- | --- | --- |
| Geometry | Parametric face/corner tables, UV associations, cofactor-based transformed normals, all face orientations and registered transforms. | Tests descriptor geometry. Float packing, culling, draw output and native thread/lifetime remain separate. |
| Color | All 1,296 tuples from channels `0,1,127,128,254,255`; logical ARGB retention, donor RGBA conversion boundary, tint and diffuse metadata. Native color bytes compare against the original channel tuple. | Logical ARGB is not an assertion about native integer memory layout. Installed tint callbacks, blending, lightmaps and emissive output are not tested here. |
| Pipes | All 64 connection masks over the exact pinned thickness values, plus terminal cap/cover variants. Independent semantic face counts and rectangle bounds. | Connectivity/material selection remains fixture-owned consumer policy. No owner implementation executes. |
| Frames/borders | All 64 frame cover masks and six orientations × 16 border masks. | Independent direction tables and expected faces; native texture ordering/depth still needs its fixture. |
| Covers | Six sides, presence, layers, positive/zero thickness, front/back eligibility, plate color and reversal. | Optional absence represents no emission. No degenerate zero-thickness quad is invented to satisfy the nonempty mesh API. |

Integer policies and bytes must match exactly. Family profiles declare floating
tolerances before execution; no nonfinite value may pass a tolerance check.
Two fresh normal JVMs and one interpreted JVM must produce identical assertion
stream digests and family counts. Deliberately false, duplicate-ID and nonfinite
checks must make their isolated harness processes fail. Processes have a bounded
deadline; this is correctness evidence, not a timing benchmark.

Independent oracles use mathematical tables and supplied policy facts rather
than copying donor rendering routines or the implementation under test. The
family input records retain exact owner file hashes. Their consumer decisions
are explicitly separated from the library's geometry contract.

## Recorded execution

[Run `r3-numeric-003`](../../verification/r3/evidence/r3-numeric-003/receipt.json)
passed on Temurin `26.0.2.1+1`, with both source and artifact inputs unchanged.
It binds the frozen `qualification-mesh-01` exported artifacts to the passing
`mesh-build-01` build receipt. The two normal JVMs and the interpreter each
completed **247,851 checks** with the same assertion stream SHA-256,
`9a6b8b65c01be6e08468ad73b2e507c6e566add0af6ce29379439446b1cfdfd1`.
All three deliberate harness failures produced their expected assertion error.
Both fixture compilations completed with `--release 26 -Xlint:all -Werror`.

| Family | Executed corpus | Checks per pure-core JVM |
| --- | --- | ---: |
| Geometry | 36 face cases; 336 transformed faces; admission, immutability and local-coordinate preparation | 9,580 |
| Color | 1,296 channel tuples and explicit byte-oracle rejection cases | 9,079 |
| Pipes, borders, frames | 1,280 pipe meshes and 21,120 quads; 96 border orientations plus 192 negative-policy cases; 64 frame masks and 192 faces | 132,272 |
| Covers | 2,304 policy cases; 576 drawable cases containing 2,928 quads; 768 collision bounds | 96,919 |
| Runtime | Exact selected Java runtime | 1 |

The separate CPU-only native packing probe completed **12,964 checks**, including
the actual four vertex color bytes for every tuple. It verified every element's
usage, type, component count, index and offset in the 28-byte `ITEM` format:
`POSITION/FLOAT3`, `COLOR/UBYTE4`, `UV/FLOAT2`, `NORMAL/BYTE3`, `PADDING/BYTE1`.
It observed `LITTLE_ENDIAN` byte order with the expected RGBA byte sequence.
This probe loaded `MeshPlan` from the copied, bound MCP root export and
`BakedQuad` from the hashed external Minecraft JAR. It created no GL context and
launched no Minecraft instance. Its assertion stream SHA-256 is
`1acdf8ead6acc1863892a621c443b0b7e1682548377704e6744a0337d2d592c3`.

The receipt SHA-256 is
`8bc2c7b219bb896cace45102455fcec236749ea8f96e876f89deb68babfab1b7`.
The source snapshot SHA-256 is
`3fecd0915b6c9b40377caf7d384ac9d7f95e2da8f588e1389155f5b5bee75fec`.
Bound exported core and MCP root SHA-256 values are respectively
`1f0d1ed91a6fff90295b6c3896b8a5577e722bca5a7ac3f2ab3c6649b254121f`
and `945cb50d00713946727939b2ea379d3dc7e9d46e199df65d03c1e7927f27f03b`.
The profiles retain pre-execution registrations, including the format/count
review recorded before run003; receipts record execution separately.
Run `r3-numeric-001` is retained as a rejected
attempt because metadata inputs changed during its execution.

Independent review found that run002 did not assert the other four native
element descriptors explicitly. Run003 includes those checks and exact
family/check-count guards. Run002 remains evidence for its original narrower
assertions. Identical assertion stream digests across these revisions do not
make the sources identical: boolean assertions retain their IDs, and the bound
source snapshot identifies the actual predicate executed.

## Reusable fixture records

The fixture records are verification inputs, not public library services.
Native probes can compile these independent sources against the same exported
candidate and bind their source hashes in the resulting native evidence.

| Source under `verification/r3/src/dev/orthlib/verification/r3/` | Entry points and expected data |
| --- | --- |
| `GeometryCases.java` | `samples()` returns 12 immutable samples: six nonunit faces and six compound-affine faces. Each supplies a definition, an unordered position/UV association set, expected normal and expected light face. |
| `ColorCases.java` | `samples()` supplies the original red, green, blue and alpha channels, material and `expectedRgbaBytes()`. Native consumers must inspect their actual format and memory order. |
| `PipeCases.java` | `inputs()`, `fixture(input)`, `expectedCounts(input)` and `expectedRectangle(input, surface)` expose the 1,280 meshes and independent rectangle oracle. `borderCases()`, `frameInputs()`, `frameFaces(mask)` and `frameDefinition(mask)` expose border/frame selection. |
| `CoverCases.java` | `cases()` supplies immutable inputs, expected counts and optional output. `expectedPlateExtent`, `expectedFrontExtent` and `expectedBackExtent` expose independent extent tables. `build(input)` supports selected native cases. |

Pipe fixture sprite identifiers are `orthlib:verification/pipe_open` and
`orthlib:verification/pipe_side`; the native fixture owns their sprite supply.
The cover records retain consumer layer and backside policy explicitly. Numeric
success does not qualify that policy against a running owner implementation.

## Explicit capability and policy boundaries

The pinned thickness set includes `1.0`: some owner connection-arm lateral faces
then have zero area. The fixture omits those faces and retains valid terminal
faces. This is an explicitly revised consumer composition, not a claim of exact
legacy vertex-stream parity. The `.95f` thickness preserves its actual expanded
float value rather than substituting a decimal `.95` double.

`MeshDefinition` is nonempty and `MeshQuad` rejects degeneracy. Fully hidden
frames or absent covers therefore return an empty optional fixture definition;
the consumer skips emission. These conditions do not require new production
sentinel meshes.

`MeshMaterial` supplies one logical ARGB value, tint index and diffuse flag per
quad. It does not supply a per-vertex color/lightmap or a multiply/replace
operation chain. Native tint output, AO, emissive behavior and arbitrary facade
attributes must be established through sufficient native APIs or a separately
justified capability. This packet does not fabricate those APIs or extend its
passing numeric cases to those claims.

`MeshQuad` is a convex planar four-vertex descriptor with one derived flat
normal. It does not admit triangles, varying vertex normals or arbitrary
borrowed native quads. A facade or native-model preservation path must retain
its required attributes through a sufficient native API; it cannot claim
coverage by forcing those inputs into this descriptor. Transforms deliberately
clear cull metadata, leaving the consumer to select valid culling and layers.

## Reproduction and retained inputs

The runner requires a fresh run ID, the exported core artifact and its passing
source-bound build receipt. Optional native packing also requires the matching
exported MCP artifact and a supplied native classpath manifest. Production class
directories and resident artifacts are excluded. Source snapshots, profiles,
input hashes, compiler/runtime identity, actual loaded artifact sources, logs and
per-process results are retained below `verification/r3/evidence/<run-id>`.

```powershell
python verification/r3/run.py --run-id r3-numeric-local-01 `
  --core <exported-core.jar> --build-receipt <bound-build.json> `
  --native-artifact <exported-root-mcp.jar> --classpath <classpath.json>
```

Native-packing arguments may be omitted; that result must remain explicitly
unexecuted. A pure-core pass cannot stand in for it. Installed rendering,
consumer migration, full-pack behavior and human acceptance remain incomplete.
