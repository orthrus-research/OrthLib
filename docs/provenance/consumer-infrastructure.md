# Consumer infrastructure provenance

OrthLib 0.3.0-dev adds independently authored presentation integration,
resource/task lifetimes and document/persistence contracts. No Signal migration
or consumer source change is included.

The optional adapter invokes public APIs from exact CleanroomMC ModularUI 3.1.6,
upstream commit `f2aa7210f42ffae4458c6777f723a55546a772bc`: `IDrawable`,
`UITexture`, `IThemeApi` and `ModularPanel.themeOverride`. MUI remains an external
dependency; its implementation/resources are not copied or embedded. The build
verifies the published runtime and development archive SHA-256 identities from
the [baseline decision](../mui-baseline.md). The adapter is separately compiled,
tested and remapped, with no MUI linkage in the root mod or core artifact.

`MinecraftImages` uses shipped resource interfaces and the JDK PNG decoder.
It owns bounded validation metadata, not Minecraft's texture allocations.
Existing Signal adaptation notices remain applicable only to their documented
[original extraction](../signal-core-extraction.md).

`ResourceScope` and `LatestTaskGate` develop OrthLib's existing lease and guarded
ownership semantics. GuideGTR's scene/provider lifetimes informed the use cases;
no guide model, executor, scene engine or consumer implementation is imported.
`DocumentLoader` and `AtomicFiles` are JDK-only generic contracts. GuideGTR's
strict loading and Riven's persisted definitions were design examples; their
schemas, files and runtime baselines remain consumer-owned and unchanged.

The isolated native probe and launcher follow the source-bound, fresh-directory
verification pattern used in GuideGTR's `tools/native` workflow. The harness and
fixtures are authored for OrthLib, with procedural PNGs and a private fixture
resource pack. No Signal instance, artwork or font is used. Probe classes and
test fixtures are excluded from all production artifacts.

Fresh JVM/artifact evidence is recorded in
[`consumer-infrastructure.json`](../../evidence/consumer-infrastructure.json).
Native evidence identifies the actual MCP development JARs and resolved runtime
classpath; it does not qualify the installable SRG artifacts, a full pack,
physical input, or human acceptance. Those distinctions remain explicit in the
native receipts and [validation report](../consumer-infrastructure-validation.md).
