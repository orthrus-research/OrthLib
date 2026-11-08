# Provisional R2 mesh comparison

This directory contains a private same-target CPU reference and two candidate
layouts. It exports no OrthLib API, runs no Minecraft, touches no GL resource and
does not change the native lighting owner. Production selection remains gated by
the registered [R2 acceptance profile](../../docs/acceptance/r2-mesh.md) and actual
R0 live chunk evidence.

The production path now uses native ITEM baked quads and native lighting, so this
dynamic BLOCK-like packing prototype is exploratory. Its numeric preparation and
DIRECT calibration passed; a full comparison is intentionally not scheduled.
Production preparation and boundary costs use the separate
[`native-plan-profile.json`](native-plan-profile.json) registration and `native/`
tools. Results from this prototype cannot select that production representation.

`MeshKernel` compares immutable face/material records with interleaved and split
primitive plans. Each emits the same seven logical integer words per vertex:
float XYZ, little-endian RGBA color word, float atlas UV and supplied packed
lightmap. Native endianness/format and actual sink cost require separate installed
tests. Static plans may precompute atlas UVs; dynamic light and AO remain inputs.
The explicit DOWN UV mirror is a consumer policy used by the reference fixture,
not an implicit policy forced on all library users.

The ordinary direct plan retains the immutable `Source`; its reported extra
primitive plan payload is zero, **not** zero retained heap. Both packed layouts
allocate 36 payload bytes per vertex in addition to their object/array headers.
The benchmark retains the source inputs for all variants to keep preparation and
reload workloads equal. JMH allocation reports describe operation allocation,
not retained heap. Total retained heap and native buffer costs remain gates before
production selection.

Plan preparation begins from the same already-admitted immutable source in every
variant. Source-description admission and worker sink/dynamic-input allocation
are common trial setup, not hidden parts of the reported prepare cost. The native
handoff must measure these boundary costs separately.

All tools read the project's exact Java 26 lock. JMH dependencies are found in the
local Gradle cache and admitted by `dependencies.json` hashes. There is no download
or global toolchain change and no preview/incubator flag.

```powershell
python verification/mesh/run.py prepare --run-id r2-kernels-001
# Reproduction only; these comparisons are not part of the selected production path.
# Only after the coordinating agent grants a quiet measurement window:
python verification/mesh/run.py measure --run-id r2-kernels-001 --suite calibration --quiet-window-confirmed
python verification/mesh/run.py measure --run-id r2-kernels-001 --suite primary --quiet-window-confirmed
python verification/mesh/run.py measure --run-id r2-kernels-001 --suite concurrent --quiet-window-confirmed
```

Preparation compiles with `--release 26`, checks ordinary classfile 70.0, executes
independent numeric/ownership oracles and binds source/dependency/class hashes.
Measurement uses those exact classes, writes complete raw JMH results, verifies
the expected case inventory and rejects changed inputs. Outputs live under
`.local/mesh/<run-id>`; fresh IDs preserve earlier attempts. The primary suite is
96 cases; the concurrent adverse subset is 12. A three-row longer-warmup DIRECT
calibration must pass the predeclared confidence/drift criteria before either
comparative suite starts. Budget approximately 25 minutes for
all forks on an otherwise idle host. The runner never declares a production API,
native speedup or full-pack result from these measurements.
