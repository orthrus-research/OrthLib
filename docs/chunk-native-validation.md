# R0 installed live-chunk qualification

The registered live-chunk profile passed on 6 November 2026: 26 native checks,
successful installed SRG process exit, exact collector acceptance, and independent
source/evidence review. Together with the separately accepted finite rendering
profile, this closes R0's narrow native rendering feasibility gate. It permits R2
to proceed through the demonstrated seams; it does not accept a production mesh
API, consumer migration, or R3 rendering matrix.

The retained review index is
[`evidence/rendering-chunk/qualification-20261106/index.json`](../evidence/rendering-chunk/qualification-20261106/index.json).
Small receipts, logs and captures are copied beside it with source paths and
SHA-256 values. The larger source archive, class/native load logs, launch manifest
and disposable saved world remain in
`.worktrees/qualification-chunk-01/run/chunk/chunk-native-01` and are hash-indexed.

## Exact build and runtime

The successful `chunk-build-02` receipt ran `build reobfChunkProbeJar` with forced
task execution and fresh reports: 237 core, 59 root/common-client, 11 testkit and
9 MUI tests; 316 total, no failures, errors or skipped tests. The native client
installed only root and chunk-probe artifacts, with MUI and Cubature absent.
Compilation of the MUI adapter in the aggregate build is separate from native
adapter qualification.

The target was Temurin `26.0.2.1+1`, Cleanroom `0.7.14-alpha`, CleanroomGradle
`0.23.0`, and supplied LWJGL `3.4.3`; no preview classfiles. The installed
Foundation environment reported the literal LWJGL label `3.4.3-snapshot`, with
the actual selected JAR and loaded native library identities verified. The
hardware was NVIDIA GeForce RTX 3060, driver `610.88`, OpenGL `4.6.0`, compatibility
profile mask 2. This is evidence for that context, not a portability claim for
every driver.

| Installed artifact | SHA-256 |
| --- | --- |
| `orthlib-0.5.0-dev.jar` | `6e2c838a6f18f8d39425438a9ed61c4bb0e8798a82ed0cc75d435f0dc1b6c838` |
| `orthlib-0.5.0-dev-chunk-probe.jar` | `fe2c4e195f4f775b87381711f0eb52ca514914df7bb0c6f012a45e96eab5e5d0` |

The root artifact is byte-identical to the earlier capability qualification.
The build source digest is
`9c867eb7b0ce17d65a5fc3b0f1bae3bafad24efdde111db9f3a9858b6af6f4e9`;
the installed input fingerprint is
`281549667775ca6770d89dcab9de65e846561ab8cf4d449543aabbd297211bd4`.
All 238 archived source entries match their launch hashes and the successful
build's source map. The four Java fixture files, metadata and four harness files
also match the resident workspace. Later documentation updates are not presented
as source inputs of that completed build.

An earlier `chunk-build-01` failed because Renamer had added the optional Cubature
remap to `assemble`, which required an absent local owner artifact. Its failed
receipt and log are retained. Explicit production dependencies for `assemble`
repaired that build isolation; the successful build ran with the Cubature owner
artifact still absent. The failed attempt is not counted as successful evidence.

## Observed native lifecycle

The fixture created a fresh integrated flat world and a private native
`RenderChunk`/`ChunkRenderDispatcher`. Minecraft retained its own world renderer.
Native cache creation happened on client thread 3. Native worker threads 60 and
61 emitted real world geometry using a borrowed native builder. The baseline
read 47,392 block states and 13,831 light values, with zero owner/unknown-thread
reads during emission. The uploaded solid VBO contained 29,568 bytes: 1,056
28-byte BLOCK vertices with finite positions/UVs, opaque colors and valid packed
lighting. These are actual VBO readback checks, not an inferred buffer size.

| Request | Captured atlas generation | Native worker | Outcome |
| --- | --- | --- | --- |
| 1 | 1 | 60 | Baseline published on owner thread 3. |
| 2 | 1 | 61 | Held after native CPU work; superseded by the reflected server block edit; no publication. |
| 3 | 1 | 60 | Replacement published on owner thread 3. |
| 4 | 1 | 61 | Held after native CPU work; host cancelled before actual resource reload; no publication. |
| 5 | 2 | 60 | Post-reload replacement published on owner thread 3 with generation 2. |
| 6 | 2 | 61 | Held after native CPU work; host cancelled before world retirement; no publication. |

Every request completed CPU preparation and returned. The observer delegates
`setCompiledChunk` unconditionally; it did not reject a callback to manufacture
the result. Native task cancellation prevented all three stale preparations from
publishing. Four owned layer VBOs were deleted with zero live GL buffer objects,
both private workers joined, no GL error remained, and native world shutdown
saved `level.dat` before returning to the disconnected main menu. The process
exited 0; the collector found no fatal failure marker.

The collector checks the exact assertion inventory and numerical summaries.
Independent review also checked all six detailed attempt records against the
source, since their internal consistency is not separately recomputed by the
collector. Rehashing confirmed the receipt, launch manifest, logs, source archive,
candidate/installed artifacts, saved-world metadata and both captures.

The reviewed [world capture](../evidence/rendering-chunk/qualification-20261106/native/screenshots/chunk-world.png)
shows the gold replacement, glass and adjacent glowstone on the flat world; the
[second capture](../evidence/rendering-chunk/qualification-20261106/native/screenshots/chunk-main-menu.png)
shows the returned main menu. Those images come from Minecraft's independent
world renderer, not a draw of the fixture's private VBO. They supplement the VBO
readback and lifecycle checks. Agent review is not human visual acceptance.

## Preserved limits

The publication-thread proof covers the tested nonempty solid-layer upload path;
empty-layer completion scheduling is not qualified. The native `ChunkCache`
remains a live view, not an immutable snapshot or a strict nonloading query.
Request, world-incarnation and atlas invalidation are explicit host obligations;
vanilla publication does not automatically validate arbitrary consumer epochs.
The pause points occur after CPU preparation, not at every possible race boundary.

The finite native profile separately accepted block/AO/translation, GUI item,
damage model, translucent blend, and state-restoration checks. R2/R3 still own
the actual OrthLib mesh implementation, wider normal/UV/tint/emissive/material
coverage, machine/pipe/cover dispatch, custom model callbacks, other item contexts
and consumer-specific sorting. No rendering speedup, allocation reduction,
full-pack qualification, physical-input validation, or CCL removal is claimed.
