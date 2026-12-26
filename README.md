<p align="center"><img src=".github/assets/banner.svg" alt="OrthLib by Orthrus Research" width="100%"></p>

<p align="center">
<a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-000000?style=flat-square&labelColor=000000"></a>
<a href="https://discord.gg/qCVqhXtSzR"><img alt="Discord" src="https://img.shields.io/badge/discord-join-000000?style=flat-square&labelColor=000000"></a>
</p>

OrthLib is a library mod for Minecraft 1.12.2 on [Cleanroom](https://github.com/CleanroomMC/Cleanroom). It gives
Orthrus Research's mods and their addons shared contracts for rendering, world observation, documents, scheduling and
environmental challenges. It pins **Java 26, the latest Cleanroom and its LWJGL 3**, and supports no earlier Java and
no other loader.

## Status

Forthcoming. The APIs are still under review before a stable release, and consumers move to them separately.
`main` is at version 0.7.1-dev; published builds of `cc.orthrus:orthlib` are at
[maven.orthrus.cc](https://maven.orthrus.cc). [CHANGELOG.md](CHANGELOG.md) lists what each version changed.

## What OrthLib provides

| Part | Contents | Documentation |
| --- | --- | --- |
| Presentation | Immutable modules, slots and style tokens, atomic registration, pack overlays; absolute-time animation sampling | [client seam](docs/client-seam.md), [animation sampling](docs/animation-sampling.md) |
| Core contracts | Validation, exact-tag NBT, documents and persistence, ownership and scheduling, changes and quantities | [validation and NBT](docs/validation-and-nbt.md), [state](docs/core-state-contracts.md), [execution](docs/core-execution-contracts.md), [changes](docs/changes-and-quantities.md), [documents](docs/documents-and-persistence.md), [lifetimes](docs/resource-task-lifetimes.md) |
| World | Explicit bounds, loaded-only block observations, ordered support queries | [world contracts](docs/world-contracts.md), [world observation](docs/world-observation.md) |
| Rendering | Render interface for layers, bloom kinds, emissive contributions and connection rules; shader programs, meshes, local picking | [render interface](docs/render-interface.md), [programs](docs/program-resources.md), [meshes](docs/mesh-execution.md), [picking](docs/local-picking.md) |
| Environmental challenges | Dangers of a place that other mods can cover; version 0.1, may still change | [environmental challenges](docs/environmental-challenges.md) |
| Chunk updates | Many tile entity updates in one packet per player per tick; version 0.1, may still change | [chunk updates](docs/chunk-updates.md) |
| Random ticks | One random tick surface for vanilla and Cubature worlds | [random ticks](docs/random-ticks.md) |
| Region storage | A pure Java library, embedded by Cubature and never by the OrthLib mod | [region storage format](docs/region-storage-format.md) |
| Development libraries | A test kit and an offline Mixin check | [test kit](docs/testkit.md), [mixinkit](docs/mixinkit.md) |
| Optional adapters | ModularUI 3.1.6 and Cubature | [MUI](docs/mui-integration.md), [Cubature](docs/cubature-integration.md) |

Screens, widgets, content, machine behavior and renderers belong to the mods that use OrthLib. OrthLib owns
`dev.orthlib.*` and the `orthlib` namespace.

## Depending on OrthLib

A build compiles against the production JAR and runs its development client and tests on the JAR that names Minecraft
by development names (classifier `mcp`):

```groovy
repositories {
    maven {
        url = 'https://maven.orthrus.cc'
        content { includeGroupAndSubgroups 'cc.orthrus' }
    }
}

dependencies {
    compileOnly 'cc.orthrus:orthlib:<version>'
    runtimeOnly 'cc.orthrus:orthlib:<version>:mcp'
    testCompileOnly 'cc.orthrus:orthlib:<version>:mcp'
}
```

The POM declares no dependencies. Players install the production JAR as a mod. `./gradlew publishToMavenLocal` puts
the same publication in the local Maven repository.

## Building from source

You need JDK 26 and network access. The platform (Temurin 26.0.2.1+1, Cleanroom 0.7.14-alpha
and CleanroomGradle 0.23.0) comes from [orthrus-set](https://github.com/orthrus-research/orthrus-set), the shared build
settings of Orthrus Research's mods. `set.pin` names the revision, and the build downloads it by itself:

```sh
./gradlew build
```

Use `gradlew.bat` on Windows. To build against a clone of the Set instead, pass `-Pset.dir=<clone>`.
Gradle must run on Java 26: another major is an error, and a different build of 26 only warns, unless you pass
`-Pset.exact=true`.

| Command | What it builds and tests |
| --- | --- |
| `./gradlew build` | The mod, core, testkit, mixinkit, the storage library and the MUI adapter. |
| `./gradlew rootBuild` | The same without the MUI adapter. |
| `./gradlew cubatureBuild` | The optional Cubature adapter, against the Cubature JAR the Set names. |

Each module writes to its own `build/libs`. Install `orthlib`, which embeds the core; `orthlib-mui` and
`orthlib-cubature` are separate optional mods. `orthlib-core`, `orthlib-testkit`, `orthlib-mixinkit` and
`orthlib-storage` are libraries, not mods.

The Python tools under `verification/` have their own tests (CI uses Python 3.14). They read the same Set as the
build:

```bash
export GRADLE_OPTS="-Dorg.gradle.project.set.dir=<path to a clone of the Set>"
for suite in $(find verification -name 'test_*.py' -printf '%h\n' | sort -u); do
  python3 -B -m unittest discover -s "$suite" -p 'test_*.py'
done
```

[CI](.github/workflows/build.yml) runs the three builds and the tool tests on pull requests and pushes to `main`.
Maintainers land `main` with Workbench ([project.toml](project.toml)); you do not need it to contribute.
[verification/README.md](verification/README.md) describes the qualification tools, some of which need runtimes this
repository does not carry.

## Community

Questions and discussion: [Discord](https://discord.gg/qCVqhXtSzR). Bugs and requests: this repository's issues. Security
and private matters: admin@orthrus.cc. More about OrthLib:
[orthrus.cc/projects/orthlib](https://orthrus.cc/projects/orthlib).

## License

OrthLib is offered under the [Apache License 2.0](LICENSE); see [NOTICE](NOTICE) for the parts under their own
licenses. [docs/provenance](docs/provenance) records where code came from.

---

<sub>OrthLib is an [Orthrus Research](https://orthrus.cc) project ·
[All projects](https://orthrus.cc/projects) · [Texts](https://orthrus.cc/texts) ·
[Discord](https://discord.gg/qCVqhXtSzR)</sub>
