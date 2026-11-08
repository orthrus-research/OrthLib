# P0 API and dependency seam audit

Verified 6 November 2026 against official tagged source and a locally retained
production dependency manifest. This is source inspection and static bytecode
inspection; it does not qualify a Java 26 launch, rendering, performance, or a
consumer pack. The [earlier seam map](cleanroom-api-seams.md) remains historical.

## Exact target

| Component | Inspected identity |
| --- | --- |
| Cleanroom | `0.7.14-alpha`, commit `a2d896c13355371b8f7c9b6ed807166cc4b1b3a2` |
| CleanroomGradle | `0.23.0`, commit `02fa296bd5efe96139f0dc0ff30e092348b7dabb` |
| Shipped Kirino gitlink | `9d446db2deaa505d5dd66b488a1af8c385ff27de` |
| LWJGL / LWJGLY | `3.4.3` / `2.3.0`, declared by the selected loader |

Official latest-release endpoints still select
[Cleanroom 0.7.14-alpha](https://github.com/CleanroomMC/Cleanroom/releases/tag/0.7.14-alpha)
(published `2026-10-28T21:40:59Z`) and
[CleanroomGradle 0.23.0](https://github.com/CleanroomMC/CleanroomGradle/releases/tag/0.23.0)
(`2026-10-28T19:58:00Z`). The loader's
[git tree](https://api.github.com/repos/CleanroomMC/Cleanroom/git/trees/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2?recursive=1)
and [dependency declarations](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/build.gradle#L233-L257)
establish the shipped Kirino and LWJGL identities. OrthLib's Java 26 policy is
independent of the Java version used to create an older inventory.

## Sufficient existing resource and image seams

- The shipped
  [selective listener](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/forge/src/main/java/net/minecraftforge/client/resource/ISelectiveResourceReloadListener.java#L27-L45)
  accepts an `IResourceManager` and a resource-type predicate. The
  [manager patch](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/minecraft/patches/net/minecraft/client/resources/SimpleReloadableResourceManager.java.patch#L23-L43)
  retains listeners and invokes them immediately during registration; it adds no
  unregister handle. OrthLib's consumer-owned, lifetime-long listener and explicit
  invalidation remain sufficient. `VisualResourceService` uses `TEXTURES` or its
  own `MANIFESTS` resource type and checks the owning thread before mutation.
- Ordered presentation overlays remain on `IResourceManager.getAllResources`,
  with every returned resource closed. Kirino's
  [single-resource stream helper](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/utils/MinecraftResourceUtils.java#L18-L80)
  does close its underlying `IResource` when the returned stream closes, including
  failure handling. It does not expose pack-layer traversal or a registration
  lease. Its early-classpath path also has different resolution semantics.
- `MinecraftImages` currently validates bounded PNG input obtained from the
  resource manager, using an in-memory ImageIO stream. It owns a validation cache;
  it does not allocate GL textures. The loader's
  [mod-list image implementation](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/cleanroom/src/main/java/com/cleanroommc/client/modlist/ImageType.java#L66-L111)
  uses `TextureUtil`, `DynamicTexture` and `TextureManager`, returning an
  unregister callback. It is coupled to `IModData`, icon/banner policy and
  mod-list resource IDs; it is not a general bounded, layered presentation-image
  validator. Future texture ownership should assess those shipped native texture
  APIs without taking ownership of the mod-list service.
- The existing
  [persistent Cache API](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/cleanroom/src/main/java/com/cleanroommc/cleanroom/cache/Cache.java)
  remains available for a concrete future persistent-artifact requirement. It
  does not replace OrthLib's in-memory reload epochs or pack overlays.

Byte-for-byte comparisons with the historical `0.7.12-alpha` commit found no
change to `ISelectiveResourceReloadListener`, `VanillaResourceType`, the
`SimpleReloadableResourceManager`, `IResourceManagerReloadListener` and
`TextureManager` patches, or `Cache.java`. No new Mixin is justified by the
current resource service's requirements.

## Render and font ownership

The shipped Kirino pin advances by
[one commit changing one file](https://github.com/CleanroomMC/Kirino-Engine/compare/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6...9d446db2deaa505d5dd66b488a1af8c385ff27de):
`MinecraftResourceUtils.findResourceDevEnv` now accepts the `cleanroom` namespace
and only requires the necessary main resource directories to exist. This is a
loader-development lookup fix, not a new OrthLib rendering backend.

`SimpleGuiRuntime`, `SimpleTextRuntime` and `McTtfFontManager` are byte-identical
to the historical shipped pin. Their existing boundaries therefore remain:

- [`SimpleGuiRuntime`](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/ui/simplegui/SimpleGuiRuntime.java)
  provides a closeable drawing command stream. The caller controls GL state.
- [`SimpleTextRuntime`](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/ui/simpletext/SimpleTextRuntime.java)
  offers measurement, styled text and layout with owned resources; its
  [documented assumptions](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/docs/simpletext/simpletext_usage.md#L12-L21)
  still leave GL state to the caller and exclude shaping, ligatures and bidi.
- [`McTtfFontManager`](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/ui/font/McTtfFontManager.java#L79-L115)
  owns its returned native font buffers. Borrowers must not free them.
  [`KirinoClientCore`](https://github.com/CleanroomMC/Kirino-Engine/blob/9d446db2deaa505d5dd66b488a1af8c385ff27de/src/main/java/com/cleanroommc/kirino/KirinoClientCore.java#L58-L61)
  must not be loaded before a GL context exists. OrthLib must not initialize or
  close borrowed global engine services.

The current OrthLib production source has no direct Kirino API use or renderer
initialization. These seams are candidates for the later backend milestone,
with paired metrics/rendering and explicit ownership still required.

## Hidden development APIs

Cleanroom commit
[`d6bfdb9662277482841e53cf5443c5c47b0176ec`](https://github.com/CleanroomMC/Cleanroom/commit/d6bfdb9662277482841e53cf5443c5c47b0176ec)
marks the `fermiumbooter` and `zone.rong.mixinbooter` packages with
`@HideFromUserdev`. Its runtime compatibility transformer does not make those
legacy packages an OrthLib API.

CleanroomGradle's
[`StripHiddenFromUserdev`](https://github.com/CleanroomMC/CleanroomGradle/blob/02fa296bd5efe96139f0dc0ff30e092348b7dabb/src/main/java/com/cleanroommc/gradle/api/userdev/StripHiddenFromUserdev.java)
removes annotated fields/methods, classes and nested classes, or whole marked
packages and their descendants from the compile artifact. Attached sources are
stripped consistently. The annotation is matched by simple name, with
`HideFromUserdev` as the default. The
[visibility attributes and transforms](https://github.com/CleanroomMC/CleanroomGradle/blob/02fa296bd5efe96139f0dc0ff30e092348b7dabb/src/main/java/com/cleanroommc/gradle/env/UserDevTasks.java)
retain the complete runtime artifact. A class existing in a production JAR is
therefore insufficient evidence that mods should compile against it. OrthLib's
inspected production sources reference neither marked package nor MixinSquared.

## Java 26 static dependency bounds

The read-only input was
`<gtceur>\.local\scripting-feasibility-20261104\runtime\loader\production-runtime.json`,
SHA-256 `c5c8ec9ce1333c732fdee6b9fba2287d9784ca206c4bc441754f613f31d5bcc1`.
It identifies Cleanroom `0.7.14-alpha` and **Java 25**. Its 131 listed artifact
hashes were verified, and 45,592 class entries were statically scanned. No asset
directories or original consumer installation were accessed. This inventory is
not a Java 26 execution receipt or a complete Java 26 compatibility analysis.

[JEP 504](https://openjdk.org/jeps/504) removes `java.applet`, `JApplet` and
`AppletInitializer` in Java 26. The sole matching class in this inventory was
`org/omg/CORBA/ORB.class` in
`org.glassfish.corba:glassfish-corba-omgapi:5.0.2`, SHA-256
`ecaa099572781b288662cc9969fb4eb20dd99b9d75d492d40c5f62de6f54cb51`.
It has a `java/applet/Applet` class constant and Applet-bearing `init` and
`set_parameters` descriptors. The selected loader
[declares that artifact](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/build.gradle#L219).
This is a potential linkage exposure if those types or signatures are resolved;
it does not establish that OrthLib executes the affected paths.

[JEP 500](https://openjdk.org/jeps/500) introduces final-field mutation warnings in
Java 26 and the diagnostic `--illegal-final-field-mutation=deny` mode. A
`Field.set` bytecode reference alone cannot establish that its target is final,
that the call executes, or that the loader leaves the call untransformed.
The inventory has 28 classes across 16 artifacts with `Field.set*` references.
The selected Cleanroom universal JAR (SHA-256
`501971a551194469da102e43202d454cb80de954efd3f2915f37f43eb28c591d`)
includes general-purpose setters such as
[`CompatibilityHooks`](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/cleanroom/src/main/java/com/cleanroommc/cleanroom/compatibility/CompatibilityHooks.java#L126-L198)
and
[`ReflectionHelper`](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/forge/src/main/java/net/minecraftforge/fml/relauncher/ReflectionHelper.java#L216-L246).
`CompatibilityHooks` delegates to its `Breaker` first and uses reflective
fallbacks on `IllegalArgumentException`; its presence does not establish an
illegal final-field write.
Production OrthLib source inspection found no Applet use or reflective
final-field mutation implementation. Dependency candidates must be resolved by
the separately recorded Java 26 diagnostic runs; this source audit neither
requires a blanket enablement flag nor claims those runs passed.
