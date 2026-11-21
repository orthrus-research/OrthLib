# Capability provenance for 0.5

The new program, picking, mesh, world and render interface contracts are OrthLib APIs. Their behavior
references identify actual consumer needs; they do not create a dependency on
the reference project or preserve its types and facade. Existing Signal
adaptation provenance and `NOTICE` remain unchanged.

| Capability | Behavioral reference and implementation boundary |
| --- | --- |
| Program resources | Reloaded's GUI shader and full-image workflows identify replacement, uniform and borrowed-framebuffer obligations. OrthLib independently implements bounded resource generations and cleanup through supplied LWJGL APIs. Exact consumer source hashes are in the [acceptance profile](../acceptance/r1-programs.md). |
| Indexed picking | Reloaded's cover and pipe callers establish ordered payload, side and surface-hit requirements. OrthLib's pure implementation and independent face oracle use the frozen semantics in the [G1 profile](../acceptance/g1-picking.md); no consumer geometry or priority policy is imported. |
| World observation and queries | Pinned Riven and Cubature callers establish complete-footprint and ordered-prefix requirements. The pure contracts and optional adapter are independently authored; the adapter calls the separately supplied owner's public APIs. [World seams](../world-seams.md) and [native qualification](../world-native-validation.md) retain source and binary identities. |
| Rendering feasibility | The reference inventory maps Reloaded behavior to native seams. Fixtures use selected Cleanroom/Minecraft APIs and remain separate from production artifacts. A source occurrence is not implemented coverage; see [rendering seams](../rendering-seams.md). |
| Mesh execution | Machine body/overlay and independent plate workflows establish the first shared geometry and material requirements. OrthLib's bounded descriptions and request admission are independently authored; shipped native builders pack ITEM quads and the native block renderer retains lighting/AO ownership. [Mesh qualification](../mesh-validation.md) records exported, native and lifecycle evidence. The private packing experiment is separate development code and is not a production dependency. |
| Rendering coverage | The [source dispositions](../acceptance/r3-dispositions.md) retain the exact Reloaded behavior references. Development fixtures exercise OrthLib exports and supplied native public seams; consumer geometry, policy and adapters remain fixture-owned. Arbitrary native facade attributes use the native quad/consumer seam without expanding the planar mesh contract. [Native coverage evidence](../rendering-coverage-validation.md) distinguishes accepted profiles from incomplete work and failed attempts. |
| Render interface | GTCEu: Reloaded's bloom layer, bloom tickets and fallbacks at `8ca6b98c9a14531c4d49cb242ae28769766396c1` (files and hashes in the [R4 profile](../acceptance/r4-render-interface.md)) identify the consumer workflows, read as behavior only. The contract, absence answers, absence drawing, provider scopes and retirement are independently authored from the [design](../render-interface.md); the registry follows OrthLib's random-tick registry, and the absence drawing relies on the state the game's own world pass leaves at Forge's `RenderWorldLastEvent`, read from the pinned Cleanroom's classes. No consumer or renderer code is copied. |
| Structural tooling and experiments | The Class-File API audit and isolated Java 26 experiments are development tools. Official API specifications and pinned JMH inputs are recorded with their individual profiles and receipts. Preview/incubator artifacts and JMH dependencies are excluded from production source sets. |

Consumer migration, owner repairs, final CCL removal and release-license selection
remain separate work. The [capability report](../capabilities-validation.md)
records the exact qualified artifacts and retained source snapshots.

C08 nested-item evidence composes OrthLib plans through inherited native item override, registry and perspective APIs. The fixture uses its own opaque colored cards and namespace; the exact native handheld/generated resource inputs are retained in the receipt. Consumer Toolbelt selection policy and literal donor transform compatibility are excluded. See `docs/acceptance/r3-nested-items.md`.

C13 independently authors two fractional-alpha rectangles and uses inherited RenderItem/LightUtil dispatch. Exact pinned native bytecode informed branch and segment observation; no donor implementation was copied. Explicit consumer order, declared fixed-function lighting and all four blend factors define the bounded pixel oracle. See `docs/acceptance/r3-item-transparency.md`.

C01/C02/C03/C05/C06 supply documented aligned, extended, miner, color, turbine and tank inputs as new immutable OrthLib compositions. Historical behavioral anchors remain explicit in the scaled fixture, including multiplier-slot selection; there is no donor operation graph or facade copied into production. Native ITEM/BLOCK words and independent checker/color oracles bind the claimed scope. See `docs/acceptance/r3-composition.md`.

C14 independently authors a two-stage swizzle/invert graph and injects failures after target binding and the first native draw. OrthLib program resources and public LWJGL calls supply ownership; this adds no production graph API or donor-effect algorithm. The common isolated harness uses supplied native pause, server, channel and task-queue APIs for ordered shutdown. See `docs/acceptance/r3-effect-failures.md`.

C04/C11 independently supply controlled actual-world neighborhoods, colors and light caches to the shipped native flat/AO renderer. Exact pinned BlockInfo and lighter sources define the independent arithmetic oracle; their implementation remains native-owned. The fixture preserves arbitrary facade attributes and samples the borrowed native lightmap without introducing a replacement light engine. See `docs/acceptance/r3-world-lighting.md`.

C07 independently stages body/cover output and injects exceptions through the public tile dispatcher, with a native borrowed-buffer prefix and exact-next-frame automatic recovery. C09/C10/C12 use independently authored depth cards and controlled actual cover state/reload events. Selected native classfiles establish dispatch and lightmap packing; original and mapped artifact identities remain explicit in the failed-attempt diagnosis. These fixtures add no production transaction, cover policy or donor compatibility API.
