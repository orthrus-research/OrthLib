# Focused verification

These are the maintainers' qualification tools: they check a build against an installed game and record evidence. They
are not needed to build or test OrthLib (see the root README). Their tests run on their own: with the Set built once
(or `GRADLE_OPTS="-Pset.dir=<clone of the Set>"`), `python3 -m unittest discover -s <suite> -p 'test_*.py'`. The tools
that start a game read the runtimes they need from environment variables (`RIVEN_HOME`, `CUBATURE_HOME` for the
repositories whose files evidence cites, `GRADLE_USER_HOME` for the Gradle caches) and, as a convenience, from sibling
checkouts of those repositories and a local runtime folder, none of which this repository carries.

All active verification uses the exact Java 26 JDK, Cleanroom release, CleanroomGradle
and supplied LWJGL version of the set this checkout builds from: `platform_target.py`
reads the set's `set.json` (its lines and platform) where the build does, from the
`set.dir` Gradle property (in `GRADLE_OPTS`), else the clone of the revision `set.pin`
names in the Gradle home, once a build has made it. A receipt's platform
identity is the SHA-256 of that platform's runtime keys (the set's `runtimePlatformDigest`, which leaves out the build
logic and plugin repositories), the value the JARs carry as `OrthLib-Platform`. Stop source edits during a build or native run. Use a fresh run
identifier for every invocation.

Capture the aggregate build, including the actual optional MUI adapter tests:

```powershell
python verification/build_receipt.py --profile all --run-id build-all-<fresh-id>
python verification/inspect_infrastructure.py --profile all --run-id consumer-all-<fresh-id>
```

The build harness selects and verifies the pinned JDK, forces the required build
tasks, and writes an immutable `evidence/p0/<run-id>/build.json` with source,
platform, compiler, artifact and fresh test-report identities. Root/core/testkit
can also be checked independently with `--profile root` on both commands. A
scoped pass does not establish that the aggregate build passed.

The infrastructure inspector checks classfile 70.0, metadata, packaging and core
dependency isolation, then compiles an exported core consumer with `--release 26`
and runs it in two fresh JVMs with final-field mutation denied. It writes a fresh
`evidence/p0/<run-id>/infrastructure.json`. Existing JUnit XML is recorded only as
an unqualified observation; `standalonePassed` remains null. Build qualification
comes from the separate build receipt bound to that build's inputs and outputs.

`inspect_artifacts.py` is a deprecated delegate to the current inspector. Its
former `--signal` option is rejected. The MUI compile sketch and its init script
are retired: use the actual adapter's `muiTest` task or the aggregate build above.
The retired properties file is not consumed and defines no supported target.

Native userdev presentation checks have a separate [harness](native/README.md).
Installed client/server qualification has its own [harness](installed/README.md).
Neither build inspection nor a standalone consumer run qualifies Minecraft,
physical input, human visual acceptance or a full pack.

## Optional Signal JSON fixture

The reference fixture is independent of build qualification. From the pinned JDK,
compile it against the exported core and Gson:

```powershell
$env:JAVA_HOME = $env:ORTHLIB_JAVA_HOME   # the exact JDK the set's platform names
.\gradlew.bat :core:jar :core:writeVerificationClasspath
$orthVersion = (Get-Content gradle.properties -Raw | ConvertFrom-StringData).mod_version
$orthCoreJar = Join-Path 'core\build\libs' ('orthlib-core-' + $orthVersion + '.jar')
$orthClasspath = (Resolve-Path -LiteralPath $orthCoreJar).Path + ';' +
    (Get-Content 'core\build\verification-classpath.txt' -Raw).Trim()
$orthProbe = Join-Path 'build\verification' ('signal-catalog-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $orthProbe | Out-Null
& "$orthJavaHome\bin\javac.exe" --release 26 -cp $orthClasspath -d $orthProbe verification\SignalCatalogProbe.java
& "$orthJavaHome\bin\java.exe" --illegal-final-field-mutation=deny -cp ($orthProbe + ';' + $orthClasspath) `
    SignalCatalogProbe '<fixture-checkout>\src\main\resources'
```

Use an explicitly supplied source fixture; do not modify or launch the original
Signal installation. The probe reads five JSON manifests without loading Signal
classes, artwork, fonts, GL or Minecraft. It checks source records and palettes,
consumer-approved faces, defaults, null/reset semantics and lease removal. This
fixture does not establish a legacy API compatibility commitment or migrate
Signal.

Receipts from an earlier build are historical evidence for their recorded
inputs. Preserve them unchanged; they do not qualify the current target.

## Region storage under simulated power loss

`powerloss-sim/` records a storage workload's writes and flushes with `dm-log-writes` on loop devices over image
files, replays the log at every flush, FUA write and mark and at sampled points between them, and verifies each
replayed group in a fresh JVM. It needs non-interactive sudo for `losetup`, `dmsetup`, `mount` and `umount`, and is
never part of the build: see `docs/storage-powerloss-sim.md`. Its tests (`test_plog.py`, and `test_harness.py`,
which runs the harness's teardown and signal handling against stub `sudo` and `findmnt` commands) need no root and
run with the other tool tests.
