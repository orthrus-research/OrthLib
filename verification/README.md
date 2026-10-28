# Focused verification

Run the build and export the standalone core runtime classpath:

```powershell
.\gradlew.bat build :core:writeVerificationClasspath
python verification\inspect_artifacts.py --signal <signal-checkout>
```

Run the independent Signal data consumer against built JARs (JDK 25):

```powershell
$orthClasspath = (Resolve-Path 'core\build\libs\orthlib-core-0.2.0-dev.jar').Path + ';' +
    (Get-Content 'core\build\verification-classpath.txt' -Raw).Trim()
New-Item -ItemType Directory -Force 'build\verification' | Out-Null
javac --release 25 -cp $orthClasspath -d build\verification verification\SignalCatalogProbe.java
java -cp ('build\verification;' + $orthClasspath) SignalCatalogProbe `
    '<signal-checkout>\targets\cleanroom-0.7.7\src\main\resources'
```

The source directory is an explicit external fixture, not a build dependency.
The probe reads five JSON manifests and does not load Signal classes, artwork,
fonts, GL or Minecraft. It checks source counts and records, both palettes,
consumer-approved faces, defaults, null/reset semantics and lease removal.
The current fixture is pinned in `evidence/signal-catalog-probe.json`.

`inspect_artifacts.py` checks exported class versions, packaging, core dependency
isolation, test XML counts and Signal checkout status. It reads the current local
artifact outputs and writes only `evidence/reusable-contracts-artifacts.json`.

## MUI baseline compile probe

On JDK 25, run:

```powershell
.\gradlew.bat -I verification\mui-baseline.init.gradle verifyMuiBaseline
```

This opt-in init script reads `mui-baseline.properties`, resolves the published
MUI dependency through CleanroomGradle and compiles `MuiBaselineProbe.java`
against the actual OrthLib classes and Cleanroom compile classpath. It records
compiler and artifact identities in `evidence/mui-compile-probe.json`. MUI's
published JetBrains annotation version is included explicitly; optional mod
transitives are disabled. No probe or MUI classes enter the production JAR.

The probe covers public theme lookup, panel theme assignment, drawable/image
binding, native label color and panel construction. It is never invoked and
does not test rendering, Mixin application, input, reload or client/server sync.
