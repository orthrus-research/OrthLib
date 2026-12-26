# Signal catalog and schema extraction

This first OrthLib core slice derives from the active Signal 0.6.40 source in
Signal's `targets/cleanroom-0.7.7`, local repository commit
`7f3783c19aeb548cc1a1b24c11102340db93cee8`. That source was clean when inspected on
23 October 2026. Signal's source remains unchanged. It has no configured public
remote, so this provenance does not imply an upstream URL or a published release.

## Scope and source mapping

The original Java base is `src/main/java/com/supersymmetry/susymenus/`.
OrthLib relocates the following files to `core/src/main/java/dev/orthlib/`:

- `api/presentation/VisualRegistry.java`: atomic leased registration, immutable
  snapshots, per-module ownership and native-route collision validation.
- `api/presentation/VisualModule.java` and `VisualSlot.java`: immutable measured
  presentation contracts and exact image-region checks.
- `api/presentation/StyleToken.java`: typed color and logical face values.
- `api/presentation/VisualJson.java`, `ManifestNode.java`,
  `ManifestException.java`, and `package-info.java`: format-one parsing,
  duplicate-key and exact-type validation, path-bearing errors, layered image
  and style binding semantics, nullness annotations.
- `internal/RegistrationHandle.java` and `ReleaseBatch.java`: reentrant/idempotent
  registration release and all-attempt cleanup with preserved failure causes.

Core uses JDK APIs, Gson and JSpecify annotations. It has no Minecraft, Forge,
Cleanroom, OpenGL, menu, font-rendering or event-bus linkage. OrthLib's containing
mod is Cleanroom-required; keeping this data/lifecycle layer independent enables
ordinary JVM tests and does not promise a stock-Forge distribution.

Gson is aligned to the pinned Cleanroom runtime's 2.14.0. The parser explicitly
uses `Strictness.LEGACY_STRICT`, equivalent to the original `setLenient(false)`;
this avoids the deprecated API without silently changing format-one parsing rules.

## Deliberate API change: face authority belongs to the consumer

Signal's original `StyleToken.FACES` accepts exactly `signal:regular`,
`signal:bold`, and `native`. OrthLib does not own those fonts or their IDs.
`StyleToken` now has three record components:

```java
StyleToken(String id, Kind kind, Set<String> allowedFaces)
```

The two-argument constructor remains suitable for COLOR tokens. FACE tokens
require a nonempty, immutable approval set supplied by trusted consumer code.
Names must be namespaced logical IDs or the explicit `native` symbol. Native
fallback is not automatically authorized: include `native` when that behavior
belongs to the consumer. These values never trigger file loading.

`VisualJson.modules(Reader)` remains for image/color-only catalogs. The new
`VisualJson.modules(Reader, Set<String> approvedFaces)` supplies consumer-approved
faces to FACE tokens while reading the existing format-one schema. Manifest
content cannot expand that set; extra fields do not grant authority. Consumers
that need distinct policies per token can construct their `StyleToken` objects
directly. Ordinary style binding documents validate against those actual tokens.

The reference data probe supplies Signal's existing three faces and keeps its
`signal:text/body` and `signal:text/heading` IDs in that fixture. Those IDs do not
become OrthLib defaults or constrain future consumers. `TextRole`, `SignalVisuals`,
`SignalText`, builtin catalog loading, theme selection and native adapters are
not part of this extraction. Signal's eventual rework decides its own IDs and API.

## Preserved behavior

Registration validates the staged complete catalog before replacing its published
snapshot or incrementing generation. Failed registration leaves prior state
untouched. Snapshots and nested collections are detached from caller mutations.
Each lease (the closeable handle a registration returns) removes only its own entry; a closed stale lease cannot remove a
replacement. A release that throws is still consumed once, including reentrant
close calls. `ReleaseBatch` catches Exceptions, not fatal Errors, and preserves
the original cause and later suppressed failures.

Image `null` means remove the image binding and use native presentation. Style
`null` resets the token to its shipped default, or removes it when none exists.
These are intentionally different semantics. Ordered overlays retain omitted
values from lower layers. Parsing rejects duplicate keys, wrong schema versions,
trailing documents, invalid paths/types, nonintegral dimensions, depth greater
than 64 and more than 65,536 values. Those depth/value bounds are not a byte or
individual-string-size limit. Supplied Readers remain caller-owned.

The registry itself is data-only and thread-safe for register/generation through
synchronization, with immutable snapshots published through a volatile field.
It does not establish UI ownership. A client resource service must own its mutable
registry and route all client registrations through its invalidation lifecycle;
exposing another writable registry reference can bypass its resource epoch.

## Tests and migration boundary

Tests adapt the original generic portions of `VisualCatalogTest`,
`StyleCatalogTest`, `ManifestDiagnosticsTest`, `RegistrationHandleTest`, and
`ReleaseBatchTest`. Signal's shipped-art parity, MUI/HEI and OC-specific tests
remain with Signal. Added tests cover independent menu/guide consumers, stable
old snapshots, caller-owned collection mutation, cross-consumer binding rejection,
consumer-only face authorization and failed-registration rollback.

OrthLib owns this API under `dev.orthlib.*` and the `orthlib` mod/resource
namespace. The source mapping records provenance, not an obligation to preserve
Signal's old facade, types or IDs. Signal will depend on OrthLib after its
separate rework; OrthLib never depends on Signal. That rework owns any decision
about consumer compatibility adapters. Signal migration and its runtime
qualification are outside OrthLib's current scope.
