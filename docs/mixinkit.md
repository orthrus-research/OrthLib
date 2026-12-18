# Offline Mixin check

The separate `orthlib-mixinkit` Java 26 artifact applies Mixin configurations to their target classes with
no game running, and reports where each injector hooked. It is a development library like the
[test kit](testkit.md): it is not embedded in the mod or core jars, and its tests run through the root
`check` task. It runs on CleanMix 0.9.0 and MixinExtras 0.5.6, the builds Cleanroom 0.7.14-alpha supplies;
a Cleanroom repin moves `mixinkit/build.gradle` with it.

It answers two questions a compile cannot: does every injector still find its target, and does it hook the
same places as before. It never loads a target class and never runs a handler, so it says nothing about
what a handler does. A game load is still the only evidence of behavior.

## What a run does

`MixinApplicator.apply(Request)` takes a class path, the configuration resource names in registration
order, the names the class path uses and a side. The class path holds the Mixins, their configurations and
refmaps, the target classes and every class the targets extend or implement. Targets are read as bytes.
Classes Mixin must load, such as configuration plugins, come from a loader over the same path.

Each run gets its own copy of Mixin and MixinExtras from an isolated class loader, so their static state
starts empty and ends with the run, and one process can apply any number of times with the same result.
Mixin's service lookups resolve only to the offline service inside that loader; it is not registered under
`META-INF/services`, so a launcher on the same class path never finds it. Runs are serialized, because
Mixin reads the refmap choice from a system property.

| Names | Class path | Refmaps |
| --- | --- | --- |
| `DEVELOPMENT` | development-named game classes and the development jar | not consulted: references match as written |
| `PRODUCTION` | production-named game classes and the shipped jar | every reference is found through its configuration's refmap |

The loader publishes only development-named game jars. `MemberRenamer.rename(mapping, directory, jars)`
writes production-named copies with the TSRG mapping the build uses for its own artifact; it follows
supertypes among the given jars, so they must form one hierarchy. A Mixin whose target is a
production-named mod jar applies only in a `PRODUCTION` run.

## The report

A `MixinReport` holds, per target class, the methods Mixins merged into it and every call the class makes
to one of them, in order, with the source line of the call. It also lists targets that failed with their
cause chain, targets with no class on the path, and what Mixin warned about. A non-required configuration
reports a dropped Mixin only as such a note.

- `applied()` is true when every target was found and transformed.
- `idle()` names injector handlers that were merged but that nothing calls. Mixin accepts such an injector
  unless it or its configuration requires a match.
- `differences(after, scope, removed)` compares two reports. A hook is the same when the same handler of
  the same Mixin is called from the same place on the same source line. Handlers of Mixins the later
  report no longer has, and handlers the caller names as removed on purpose, are not counted as lost.

`Scope.METHOD` compares per calling method and covers every merged member; use it for two runs over the
same names, such as before and after a rewrite. `Scope.TARGET` compares per target class and covers
injector handlers only; use it for a development-named run against a production-named one. Mixin names an
injector's handler itself, the same in both, while an overwrite or an added member carries the name of the
method it replaces and so differs between them.

That second comparison finds what neither `applied()` nor `idle()` can. An annotation processor may write
a field reference into the refmap as `field_x{,1}`, at most one match. A `FIELD` injection point then
hooks only the first access in each method of the shipped jar while the development jar hooks all of them.
One match satisfies the injector, so nothing fails. `MixinApplicatorTest` reproduces this with a fixture
refmap. An Expression target is not subject to the cap.

Reports are tab-separated text (`TARGET`, `MERGED`, `HOOK`, `FAIL`, `MISSING`, `NOTE`), written and read
with `write` and `read`, so a build can keep one as a baseline.

## Command line

`dev.orthlib.testkit.mixin.MixinCheck` exposes the same operations for a build's Java task. Exit status is
0 when clean, 1 when Mixins failed to apply or the reports differ, 2 on wrong usage.

```text
apply   --out report.txt --config a.json[,b.json] [--production] [--server] [--strict] classpath-entry...
compare [--by-target] [--removed handler@mixin[,...]] before.txt after.txt
rename  --mapping names.tsrg --out directory jar...
```

`--strict` also fails `apply` when an injector hooks nothing. `--by-target` selects `Scope.TARGET`.
`apply` skips class path entries that do not exist and says so, because a build's class path may name
output directories it never created.

A consumer's check is three steps: `apply` the development jar, `apply --production` the shipped jar over
renamed game jars, and `compare --by-target` the two. A fourth, `compare` against a kept baseline, guards a
rewrite.

## Limits

- On JDK 26 a `PRODUCTION` run needs `--enable-final-field-mutation=ALL-UNNAMED` where final-field
  mutation is otherwise denied: Mixin reads a refmap by letting Gson write the reader's final fields. The
  module's own tests set it; the root, core and test kit keep the denial.
- A configuration read from a directory instead of a jar draws Mixin's "Unable to locate resource for mixin
  config source" warning, reported as a note. The configuration still applies.
- Source lines place a hook only in the target's own code. A call from inside a merged body, and an
  injection at `HEAD`, carry line -1.
- The class-file audit holds the jar to the test kit's policy: it links no Minecraft, Forge, Cleanroom or
  LWJGL type. Mixin, MixinExtras, ASM, Gson and Guava are not bundled; a consumer's check task puts the
  module's runtime class path on its own.
