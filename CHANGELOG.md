# Changelog

## 0.5.0 (2026-12-07)

The first release of OrthLib, a CleanroomMC-only library mod for Minecraft 1.12.2, published as
`cc.orthrus:orthlib`. It runs on Java 26 (Temurin 26.0.2.1+1) and Cleanroom 0.7.14-alpha. Install the one
JAR `orthlib-0.5.0.jar`: the core data library is inside it.

What it provides, each within the scope its qualification records ([implementation status](docs/implementation-status.md)):

| Area | Contracts |
| --- | --- |
| Presentation | Immutable visual contracts, atomic leased registration, bounded decoding, guarded state changes and absolute-time animation sampling |
| Program resources | Shader programs and their bindings with replacement and retirement, on explicit host notification of context loss |
| Geometry | Local indexed picking (a pure API) and mesh execution with the shipped builder |
| Rendering | Rendering coverage for block, item, damage and cover views, and the render interface: emissive layers and contributions that a renderer providing it meshes and draws, and that are drawn plainly where none does ([render interface](docs/render-interface.md)) |
| World | An owner and domain seam for an optional provider, bounded observation of loaded content, ordered support queries and random-tick participation on the vanilla and Cubature owners |
| Integrations | An optional adapter for ModularUI 3.1.6, a separate JAR with no hooks of its own (`orthlib-0.5.0-mui.jar`) |
| Development | `orthlib-testkit` and `orthlib-mixinkit`, development libraries outside the runtime JARs, and a class-file audit tool |

Known limits:
- The render interface's installed evidence comes from a provider's own verification and from consumers that
  run with no provider installed.
- Multiplayer, long runs and other mods' Mixins in chunk ticking are outside the random-tick qualification.
- Stock Forge, other loaders, LWJGL 2 and earlier Java versions are unsupported.
