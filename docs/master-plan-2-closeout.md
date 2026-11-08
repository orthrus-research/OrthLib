# Master Plan 2 completion audit

The 7 November audit found and repaired one numerical admission defect and
corrected stale public guidance. Required OrthLib work is complete within the
plan's declared scope; conditional services and consumer migrations retain
their explicit boundaries.

## Ray admission repair

`Segment3.ray` previously divided every direction component by the largest
magnitude without checking whether a nonzero component became zero. With extreme
finite inputs, subsequent multiplication by reach could have recovered a
representable displacement, but that component had already been discarded.
The resulting segment could miss a box that the intended represented segment
crossed.

The original artifact reproduced this on Temurin 26.0.2.1+1: a ray beginning at
`(-Double.MIN_VALUE, 0, 0)` with direction `(Double.MIN_VALUE, 0x1p1022, 0)` and
reach `0x1p1023` missed; the explicitly represented segment crossed at fraction
0.5. The [original observation](../evidence/closeout-20261107/ray-before.log)
is retained.

The factory now rejects that normalization with `IllegalArgumentException`
before constructing a different direction. This deliberately extends its
documented numerical admission boundary. Accepted-path arithmetic is unchanged;
representable subnormal components and signed zero remain supported. Explicit
segments with representable endpoint differences still cross correctly.

Two regression tests cover all 24 axis/sign permutations and accepted controls.
The independent exported [RayAdmissionProbe](../verification/RayAdmissionProbe.java)
checks direct crossings, rejection and accepted subnormal directions. The
existing eight-check geometry consumer is unchanged.

## Qualified artifact

Installable root [`orthlib-0.5.0-dev.jar`](../build/libs/orthlib-0.5.0-dev.jar):

```text
6dbce5aa32159bf576330065e35a71d59580075c477ddb6e0c965d068d050d10
```

Standalone core SHA-256:

```text
92b54acea3c044cd675dd342c135badbb8861a7681354cdf4cf516c1a57598cc
```

The frozen repaired candidate is `.worktrees/qualification-closeout-01`.
Its aggregate [build](../.worktrees/qualification-closeout-01/evidence/p0/closeout-build-01/build.json)
passes 351 tests: core 257, root 74, testkit 11 and optional MUI 9.

| Fresh check | Recorded result |
| --- | --- |
| Exported core and installable root | Geometry consumer 8 checks and ray-admission consumer 73 checks pass independently against each artifact. Class-load logs identify the selected JAR and reject native/loader initialization. |
| Installed support | 41 checks pass, including 957 supplied direct-segment picking cases on each client/integrated-server thread. These are separate from the pure ray-factory regression. |
| Dedicated server | 15 checks pass with the repaired root and client/optional classes excluded. |
| Program resources | 50 checks and four captures pass with the repaired root. |
| MUI present | 48 checks and eight captures pass with the exact optional adapter and external MUI. |
| MUI absent | Five checks pass without MUI or its adapter. |

The [delta verification](../evidence/closeout-20261107/ray-delta.json) binds these
receipts, their source/probe identities and the archive comparison. The
[resident completion record](../evidence/closeout-20261107/completion.json)
binds the final checkout, current build, documentation and platform refresh.

## Evidence inheritance

Within each artifact mapping, the only changed production class is
`dev/orthlib/api/geometry/Segment3.class`; entry sets and all other class/resource
bytes are identical. Source artifacts change only `Segment3.java`. MUI and
testkit binaries are unchanged. All 191 standalone core classes equal their MCP
development embedding. SRG remapping changes class bytes, so cross-mapping byte
equality is not claimed; the installable root is executed separately.

The twelve original rendering profiles, fourteen supplements, world-provider
qualification and all 4,668 source dispositions remain evidence for their exact
recorded inputs. Unchanged components inherit those bounded results; the changed
class has the fresh qualification above. No old native run is relabelled as a
new execution. The original source and documents were preserved in a
[verified archive](../evidence/closeout-20261107/source-before-closeout.json)
before any edit. Original receipts remain unchanged.

X5's measured cache benefit and cache files belong to the earlier core artifact.
They are not qualified for this changed core. No cache or collector policy was
promoted, so the repair requires neither retraining nor another timing campaign.

## Documentation and remaining boundaries

Current API descriptions now consistently require Java 26. Historical Java 25
results and preregistrations retain their original numbers and conditions, with
clear links to later qualification. World and R2/R3 guidance identifies completed
gates. The Signal reference-fixture command resolves the version from
`gradle.properties` and builds the exported core JAR before use.

The [official release refresh](../evidence/platform-checkpoints/closeout-20261107.json)
confirms unchanged exact pins: Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha,
CleanroomGradle 0.23.0 and MUI 3.1.6; the loader supplies LWJGL 3.4.3.

Fresh review found no newly satisfied W3 arrival or U1 text promotion condition.
Those services remain unimplemented by deliberate plan decisions. Owner
dependency/ABI migration, final CCL removal, Signal rework, connected/full-pack
qualification, physical input, human visual acceptance and publishing remain
separate work. No additional required OrthLib gate remains open.
