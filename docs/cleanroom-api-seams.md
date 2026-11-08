# Official Cleanroom baseline and API seams

This is the historical 0.7.12-alpha API investigation. The
[master plan 2](master-plan-2.md) selects the Java 26/latest-release target and requires
this seam map to be refreshed in P0. Earlier source findings and native receipts
do not establish support on that new target.

Verified 23 October 2026 from the official release API, Maven repository, tagged source and current template. This investigation cloned source and read files; it did not build OrthLib, run tests or launch a client. Machine-readable identities are in [cleanroom-provenance.json](../evidence/cleanroom-provenance.json).

## Build baseline

| Component | Verified value | Official source |
| --- | --- | --- |
| Latest published Cleanroom | `0.7.12-alpha`, published `2026-10-22T09:41:17Z` | [release](https://github.com/CleanroomMC/Cleanroom/releases/tag/0.7.12-alpha), [Maven metadata](https://maven.cleanroommc.com/com/cleanroommc/cleanroom/maven-metadata.xml) |
| Cleanroom tag commit | `7b07a6d27c385a39b7d0c580bf35e4836a02813f` | [tagged source](https://github.com/CleanroomMC/Cleanroom/tree/7b07a6d27c385a39b7d0c580bf35e4836a02813f) |
| Latest published CleanroomGradle | `0.22.1`, published `2026-10-21T10:02:41Z`; commit `25c9c5669a933e823a1bd2ba0f95d2dbafaf6a44` | [release](https://github.com/CleanroomMC/CleanroomGradle/releases/tag/0.22.1) |
| Current official template | `dde6fdf8b120f8cc1af4884be4574c24d2cc0019` | [template snapshot](https://github.com/CleanroomMC/CleanroomModTemplate/tree/dde6fdf8b120f8cc1af4884be4574c24d2cc0019) |
| Java | **25**, matching the current template's `conventions.javaMajor` | [template properties](https://github.com/CleanroomMC/CleanroomModTemplate/blob/dde6fdf8b120f8cc1af4884be4574c24d2cc0019/gradle.properties) |
| Gradle wrapper | Template uses `9.8.1` | [wrapper properties](https://github.com/CleanroomMC/CleanroomModTemplate/blob/dde6fdf8b120f8cc1af4884be4574c24d2cc0019/gradle/wrapper/gradle-wrapper.properties) |
| Conventions | Template pins `1.4.0`; latest official release is `1.4.4`, commit `bdc1ff0eb9286453dfbb5091ae68a04452ac8a4d` | [template build](https://github.com/CleanroomMC/CleanroomModTemplate/blob/dde6fdf8b120f8cc1af4884be4574c24d2cc0019/build.gradle), [release](https://github.com/CleanroomMC/Conventions/releases/tag/1.4.4) |

The template currently still pins Cleanroom `0.7.4-alpha` and CleanroomGradle `0.22.0`. Preserve its current build structure while deliberately updating those versions; blindly copying the version properties does not satisfy the latest-release requirement. Search-engine snippets describing Unimined and older releases were stale; the live official API/raw files above supersede them. Java 8 compatibility is outside OrthLib's requested target.

The local JDK was read successfully: `<jdk>`, Temurin `25.0.3+9-LTS`. Existing Signal uses Java 25 but still targets Cleanroom `0.7.7-alpha`/CG `0.22.0`; its build is a donor, not the current loader baseline.

Recommended essential settings, adapted from the current template:

```groovy
// settings.gradle
pluginManagement {
    repositories {
        maven { url = 'https://maven.cleanroommc.com' }
        gradlePluginPortal()
    }
}
plugins {
    id 'com.cleanroommc.cleanroomgradle.settings' version '0.22.1'
}
rootProject.name = 'OrthLib'
```

```groovy
// Essential build.gradle pieces; root owns the actual project setup.
plugins {
    id 'java-library'
    id 'com.cleanroommc.cleanroomgradle'
}
java {
    toolchain.languageVersion = JavaLanguageVersion.of(25)
    withSourcesJar()
}
dependencies {
    implementation cleanroom.userdev('0.7.12-alpha')
}
```

The current official template additionally uses `com.cleanroommc.conventions` for versioning, token replacement, style and license tasks. Its `conventions.javaMajor=25` supplies the Java policy when that plugin is adopted. Either use that current workflow or explicit equivalent configuration; do not mix in Signal's older Blossom token setup accidentally. The template's HEI dependency block is sample application integration and is unnecessary for a presentation library. No core plugin, Mixin configuration or access transformer is required merely to consume resource APIs.

`cleanroom.userdev(version)` resolves **`com.cleanroommc:cleanroom-userdev:0.7.12-alpha`**, using Gradle's materialized userdev attributes. The raw artifact and universal runtime are selected by the plugin. Do not replace it with an ordinary `implementation 'com.cleanroommc:cleanroom:…'` or the removed `cleanroom { userdev { … } }` DSL. Exact implementation: [UserdevDependency](https://github.com/CleanroomMC/CleanroomGradle/blob/25c9c5669a933e823a1bd2ba0f95d2dbafaf6a44/src/main/java/com/cleanroommc/gradle/api/userdev/UserdevDependency.java#L43-L85), [CleanroomExtension](https://github.com/CleanroomMC/CleanroomGradle/blob/25c9c5669a933e823a1bd2ba0f95d2dbafaf6a44/src/main/java/com/cleanroommc/gradle/api/ext/CleanroomExtension.java#L91-L98), [published userdev POM](https://maven.cleanroommc.com/com/cleanroommc/cleanroom-userdev/0.7.12-alpha/cleanroom-userdev-0.7.12-alpha.pom).

For the eventual compiled mod metadata, declare Cleanroom as mandatory, e.g. `required-after:cleanroom@[0.7.12-alpha,);required-after:forge@[14.23.5.2864,)`, while pinning the development dependency exactly above. Java 25 classfiles plus `ModType: CRL` identify the intended runtime. A lower-bound dependency declaration does not mean future unreleased Cleanroom versions are already qualified. Keep side-neutral API classes separate from the client service; do not force Minecraft client classloading on a dedicated server.

Practical non-launch checks for the root's setup (not executed by this research task):

```powershell
$env:JAVA_HOME = '<jdk>'
.\gradlew.bat --version
.\gradlew.bat tasks --all
.\gradlew.bat dependencies --configuration compileClasspath
.\gradlew.bat clean build
```

No `runClient` is needed for source/build setup. Runtime qualification is a later, separately recorded step.

## Resource lifecycle: sufficient existing hooks

**Keep the first resource resolver instance-owned with an injected resource root/thread guard and explicit reload/invalidate call.** Consumer startup can connect that call to the loader's existing resource listener. A new Mixin or a parallel global dispatcher is unnecessary.

- The tagged loader ships [`ISelectiveResourceReloadListener`](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/forge/src/main/java/net/minecraftforge/client/resource/ISelectiveResourceReloadListener.java#L27-L45). Its callback receives the resource manager and a predicate for the resource types being reloaded. The old listener's [patch](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/minecraft/patches/net/minecraft/client/resources/IResourceManagerReloadListener.java.patch#L6-L13) explicitly recommends this selective interface where applicable.
- The tagged [`SimpleReloadableResourceManager` patch](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/minecraft/patches/net/minecraft/client/resources/SimpleReloadableResourceManager.java.patch#L23-L43) confirms **registration immediately calls the listener**, then retains it in the manager's list. The inspected API adds no cancellation/unregister handle. Construct state before registration and do not advertise service disposal as listener removal. A persistent consumer-owned listener can delegate to a current service; short-lived screens should not each append a permanent listener.
- Texture-specific work can respect [`VanillaResourceType.TEXTURES`](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/forge/src/main/java/net/minecraftforge/client/resource/VanillaResourceType.java#L25-L57). A combined JSON/style/font service must define which reload types invalidate which state; filtering solely on textures could miss language/font-related changes. The initial explicit full invalidation callback is honest and sufficient.
- Keep resource-pack layer traversal on `IResourceManager.getAllResources(ResourceLocation)`, with each `IResource` closed. A single resolved stream cannot substitute for ordered layers when null/native overrides and independent image/style fallback matter.
- Kirino's [`MinecraftResourceUtils.getInputStream/readText`](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/src/main/java/com/cleanroommc/kirino/utils/MinecraftResourceUtils.java#L254-L319) is useful for ordinary single-resource reads. It has special early-classpath and loader-development paths. It does not give the service pack-stack ordering or an ownership lease (a closeable registration handle); do not replace layered resolution with it.

This is a deliberate use of the Forge-compatible API shipped by current Cleanroom, after checking for a more specific Cleanroom lifecycle contract. No separately cancellable Cleanroom resource subscription was found in the inspected release.

## Persistent caching: use Cleanroom if the requirement arises

Cleanroom ships [`com.cleanroommc.cleanroom.cache.Cache`](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/cleanroom/src/main/java/com/cleanroommc/cleanroom/cache/Cache.java#L26-L50). It offers instance/global roots, namespaces, content-hash validation, versioned file paths, async ingestion and explicit offline behavior. [Factories](https://github.com/CleanroomMC/Cleanroom/blob/7b07a6d27c385a39b7d0c580bf35e4836a02813f/module/cleanroom/src/main/java/com/cleanroommc/cleanroom/cache/Cache.java#L66-L151) accept URL, classpath resource, local file or text sources.

If OrthLib later needs persistent derived artifacts or approved downloaded assets, first wrap this API rather than adding a competing downloader/cache. Its returned file paths are read-only, version-specific results; request builders are single-caller while the backing cache handles thread/process concurrency. It does not replace the current service's in-memory resource epoch (its reload counter), parsed manifest cache, or pack overrides. No remote fetching is needed in the present bounded implementation.

## UI/text seams for a later backend

The release's Kirino submodule is **`4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6`**, present locally under `reference/Cleanroom/module/kirino`. Use this shipped pin rather than Kirino's newer default branch or Signal's older gitlink.

- [`SimpleGuiRuntime`](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/src/main/java/com/cleanroommc/kirino/ui/simplegui/SimpleGuiRuntime.java#L11-L68) provides a closeable command stream with `begin`, `append`, `endDraw`, including rectangle/line builders. It is a drawing service, not a retained widget/input/navigation host. Its [usage contract](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/docs/simplegui/simplegui_usage.md#L17-L20) leaves GL state setup/restoration to the caller.
- [`SimpleTextRuntime`](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/src/main/java/com/cleanroommc/kirino/ui/simpletext/SimpleTextRuntime.java#L23-L82) exposes a font facade, configurable producers/consumers and closeable resource ownership. It supports measured text, styled runs and paragraph layout, so a future OrthLib text backend should assess it before designing another font engine. Its [documented limits](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/docs/simpletext/simpletext_usage.md#L12-L21) exclude advanced shaping/ligatures/bidi and require caller-controlled GL state. Preserve Signal's paired native fallback rather than claiming those capabilities.
- [`McTtfFontManager`](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/src/main/java/com/cleanroommc/kirino/ui/font/McTtfFontManager.java#L79-L115) supports resource-manager/resource-pack asset sources and owns the font buffers it returns; its unload/invalidate/destroy methods must remain the owner of dependent native faces. Do not manually free borrowed buffers. `KirinoFont.fetch()` can block on first download, so it is not a free per-frame lookup.
- Kirino's [entrypoint/lifecycle documentation](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/docs/entry_point.md#L8-L46) identifies its own event bus for engine registrations and exposes `ICS` immediate client services. Engine events belong on `KirinoCommonCore.KIRINO_EVENT_BUS`, not automatically the Forge bus. Ordinary mod lifecycle, resource reload and screen callbacks can continue to use their native shipped contracts.
- [`KirinoClientCore`](https://github.com/CleanroomMC/Kirino-Engine/blob/4f65c8c010c18c61e7f7ed3ae0fabdb909b77de6/src/main/java/com/cleanroommc/kirino/KirinoClientCore.java#L58-L61) must not be loaded before a GL context exists. Its world-render hooks are loader internals marked against manual calls. OrthLib should not bootstrap/reinitialize the engine or close global `ICS` objects it borrows.

For the current schema/registry plus resource-resolver slice, none of those font/GL services need initialization. Keep metadata usable without a renderer, register no global native-screen hooks, and defer rendering ownership tests until an actual client backend is introduced.

## Local source integrity

`reference/Cleanroom` is a shallow exact-tag checkout with only the Kirino submodule initialized for API inspection. Other loader submodules are intentionally uninitialized; this is a reference checkout, not a loader build workspace. Both inspected worktrees were clean after retrieval. No Signal, donor or loader production source was edited. Retained Signal quality040 evidence remains historical and does not qualify OrthLib or Cleanroom 0.7.12 runtime behavior.
