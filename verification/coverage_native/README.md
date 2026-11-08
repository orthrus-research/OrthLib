# Installed R3 coverage harness

This harness qualifies one registered native scene group per fresh process and
fresh isolated world. It extends the existing installed runtime in-process;
other harnesses and their profiles remain unchanged. The root agent owns builds
and Minecraft launches.

The native fixture is `orthlib_coverage_probe`, classifier `coverage-probe`, with
fixture classes only in `dev.orthlib.verification.coverage` and the independently
authored `dev.orthlib.verification.r3` numeric fixture namespace. Groups are
`geometry`, `items`, `surfaces`, `support` and `lifetime`. The supplemental group
names `composition`, `nested_items` and `render_edges` are reserved for separately registered
obligations. Each group needs its own enabled profile and semantic collector
before preparation is admitted.

Every profile freezes exact check, case, data and capture inventories before
execution. Native check booleans are necessary but insufficient: collection
reconciles numeric outputs and pixel samples independently against the registered
case table. Missing, duplicate, extra or representative-only cases cannot replace
the declared complete group inventory. A profile may deliberately cover a bounded
subset, but its receipt must retain that boundary and cannot claim closure of
the complete R3 matrix.

Preparation binds the source inventory, exact successful `coverage` build receipt,
root/probe artifacts, Java 26 installation, platform, installed runtime, argument
file and profile. Launch and collection recheck these inputs. The fixture's actual
process, SRG mapping, code/mod sources, native libraries and owner world must agree
with the prepared run. No original instance, existing world or optional MUI/
Cubature integration is used.

Each run lives under `run/coverage-native/<run-id>`. The fixture creates
`client/saves/orthlib-coverage-<run-id>`, returns to the main menu, and writes
`evidence/receipt.json`. The collector requires the exact registered capture/data
files, rejects extra image/data files, validates PNG structure and pixels, and
retains file hashes in its own `evidence/collection.json`.

The evidence distinguishes a passed registered scene from full R3 coverage,
owner adapter migration, CCL removal, full-pack qualification, physical input and
human visual acceptance. None of those broader claims follows automatically.

The five initial profiles are enabled after independent collector review.
Supplemental groups remain unavailable until their own protocols and collectors
are frozen. Enabling a profile admits preparation; it does not record a native pass. The frozen
inventories count each group's native cases separately from its numeric corpora:

| Group | Checks | Native cases | Captures including menu | JSON artifacts |
| --- | ---: | ---: | ---: | ---: |
| Lifetime | 26 | 3 | 2 | 1 |
| Support | 41 | 115 | 9 | 3 |
| Items | 34 | 11 | 36 | 1 |
| Geometry | 72 | 53 | 19 | 64 |
| Surfaces | 91 | 1,945 | 36 | 10 |

Use a frozen qualification checkout containing the successful `coverage` build
receipt and its exact artifacts:

```text
python verification/coverage_native/runtime.py prepare <run-id> --group <group> --runtime <runtime.json> --candidate <orthlib.jar> --probe <orthlib-coverage-probe.jar> --build-receipt <build.json>
python verification/coverage_native/runtime.py launch <run-id>
python verification/coverage_native/runtime.py collect <run-id>
```

Preparation fixes `-XX:ActiveProcessorCount=2`, the 960 by 540 display, the
selected group and the complete installed bootstrap arguments. Collection
reconstructs those arguments and verifies the actual installed bytes against
the build receipt. It captures immutable receipt/log bytes for inspection and
rechecks all retained evidence immediately before writing the result. These are
requirements of this coverage harness; historical harness receipts make only
their own recorded claims.

The lifetime scene accounts for two pooled native builders and one synchronous
builder, with two simultaneous worker leases. Its three cases supplement the
earlier R2 lifecycle evidence. The support scene covers 115 native effect,
particle and atlas cases; its separate 957-row picking corpus executes on each
of the client and integrated-server sides. Neither group closes owner migration
or the whole R3 matrix.

Item evidence distinguishes raw reconciliation of client arrays, texture filter
and GUI depth from other GL/lighting restoration self-checks. Its next unrelated
item comparison configures an owned FBO draw context, so matching pixels do not
prove restoration of arbitrary inherited state.

Geometry's synthetic checker uses exact `[0, 1, 0, 1]` sprite bounds. The pinned
Cleanroom `TextureAtlasSprite` patch removes the former 0.01-pixel inset; its
patch SHA-256 is
`d7304375398e02f94a0918671ed86da359f05aa6c3f1471771879f140bb13a60`.
The native chunk also contains the registered flat world's 256 grass top faces
at height four in `CUTOUT_MIPPED`. The collector checks that complete ground
grid alongside all four layer buffers. Ground appearance is native scene
context, outside the OrthLib material parity claim. These corrections came from
the first retained geometry run; that failed attempt remains failed and requires
fresh qualification with the corrected collector.

Tooling checks run with:

```text
python -m unittest discover -s verification/coverage_native -p "test_*.py" -v
```

These Python fixtures and adversarial mutations exercise collector behavior;
only a subsequently collected installed run qualifies its native artifacts.
