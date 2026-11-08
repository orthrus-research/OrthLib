# A1 installed ModularUI qualification

Registered before implementing the installed harness, 6 November 2026.

**Status:** installed presence and absence gates passed on 6 November 2026 for
the exact 0.5.0-dev candidate recorded below. These results preserve the
registered oracle and qualification boundaries.

The consumer workflow is the existing opt-in `MuiClientProbe`: a fixture-owned
native panel binds OrthLib's exported MUI presentation adapter, changes approved
images/styles while open, reloads actual texture bytes, tests fallback paths,
resizes, closes and reopens. The fixture owns its generated resource pack and
panel; OrthLib does not acquire MUI widget, texture or screen-stack ownership.

## Exact inputs and scope

Use `verification/platform.json` and the pinned JDK for all OrthLib artifacts.
The external dependency is the official CleanroomMC ModularUI 3.1.6 archive,
upstream commit `f2aa7210f42ffae4458c6777f723a55546a772bc`, runtime SHA-256
`4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54`.
Same-labelled fork archives are rejected. The root, adapter and reobfuscated
probe must share the current source/platform/build identity. The adapter remains
external to root/core and the MUI archive remains external to OrthLib.

Preparation records every source hash, copied candidate hash, runtime library,
native and asset hash, configuration and actual Java executable. Installed runs
use the official Foundation bootstrap's default classloader and actual SRG
JARs. The existing userdev MCP route remains independently labelled.

## Required scenarios and semantic oracles

- `base`: install only root and the remapped presentation probe. Prove actual
  MUI/adapter absence and exported-core use at the native main menu; require the
  complete five-assertion base inventory and one framebuffer.
- `mui`: install root, adapter, remapped probe and the exact MUI dependency.
  Require the complete existing presentation assertion inventory and eight
  framebuffers: initial, manifest reload, texture reload, missing fallback,
  malformed fallback, explicit null, resized and closed.
- Record actual process/directory, deobfuscated-environment flag, mod sources
  and class code sources. Match root, probe, adapter and MUI to the copied files;
  match loader/Minecraft/LWJGL sources to the admitted runtime inputs. A declared
  mapping, filename or zero process exit alone cannot establish installed use.
- Require successful cleanup, unchanged candidate/source/runtime identities,
  successful process exit and no unhandled JVM/fatal failures. Missing checks,
  changed inputs, absent/duplicate captures or incomplete/corrupt PNGs fail.

Pixel and region tolerances are the existing fixture's frozen assertions in
`MuiClientProbe`: RGB equality is exact (zero channel tolerance), with alpha
excluded from these color comparisons. Samples use the native panel position
and current GUI scale at fixed background/style/badge offsets. This milestone
changes no rendering oracle or tolerance.
PNG capture dimensions remain 1280 by 720. Each native run has an outer maximum
of 600 seconds by default (allowed 60..1200), and the fixture has its own
180-second in-client deadline. Source and artifact mutation during a run
invalidates collection. The actual load log must identify the exact native
LWJGL DLLs; it is not claimed to list every operating-system module.

## Evidence levels and exclusions

Build/JVM tests, installed presence, installed absence, screenshot inspection and
human visual acceptance remain separate. Both installed scenarios are required
for A1. This fixture does not qualify multiplayer synchronization, server-side
MUI behavior, physical input, consumer migrations or full packs. It does not
modify or launch the original Signal installation. A performance comparison is
not applicable: the adapter implementation is unchanged and no speedup is claimed.

Source/input identities are captured by each fresh run; the final validation
report must cite those exact receipts, not infer current qualification from old
Java 25 or userdev evidence.

Registered oracle identities:

- `src/nativeProbe/java/dev/orthlib/verification/MuiClientProbe.java`: SHA-256
  `fa22e0dd89b1d1a85ad32e3f1917c2e9894c4785eaa6eb8abe39281199e38ccc`.
- `verification/native/collect.py` (assertion/capture inventory and PNG oracle):
  SHA-256 `649e9f759b67b3182b9f18872acabd452cf1b6bfb71f753f09689b4366107771`.

## Collected installed evidence

Both runs used Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha and supplied LWJGL 3.4.3
in the frozen `qualification-0.5-01` checkout. The collected environment was SRG,
with each actual mod/class source matched to its copied installed artifact.

| Scenario | Collected result | Evidence |
| --- | --- | --- |
| `a1-mui-001` | 48 assertions, eight framebuffer captures; exact MUI and adapter present | [Collection](../../.worktrees/qualification-0.5-01/run/installed-mui/a1-mui-001/evidence/collection.json) |
| `a1-base-001` | Five assertions, one main-menu capture; MUI, adapter and MUI fixture classes absent from the load log | [Collection](../../.worktrees/qualification-0.5-01/run/installed-mui/a1-base-001/evidence/collection.json) |

Qualified SHA-256 identities:

- Root: `6e2c838a6f18f8d39425438a9ed61c4bb0e8798a82ed0cc75d435f0dc1b6c838`.
- Adapter: `1e1213821cc8d20435634a4b3466dae5754bf3b6db06fbe8a0a3adb8703f082e`.
- Installed presentation probe: `aa92aca86c18fcf316cbd59995ccf2ba8036a0f44e79ed19e9360ebc313f1e6e`.
- External MUI: the registered `4c16829c70b322aab735e73f53608fcabbf1d14956d5365c0c2b911c4d4dca54`.

Both processes exited successfully, and collection passed the runtime-error,
source/input, event, PNG and native-library checks. The captures support the
specified pixel/lifecycle assertions; physical input, human acceptance,
multiplayer/machine synchronization and full-pack claims remain unqualified.
[Capability validation](../capabilities-validation.md) records the wider
candidate handoff. Any later artifact requires evidence for its own bytes.
