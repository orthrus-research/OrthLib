# Installed MUI verification

This separate A1 harness reuses the exact P0 installed-runtime cache and the
existing presentation fixture. It launches installed SRG root/adapter/probe
artifacts through Foundation, never Gradle userdev. Root-only P0 tooling is
unchanged. The acceptance profile is [A1](../../docs/acceptance/a1-mui.md).

Build with the pinned JDK, including `reobfNativeProbeJar`, then freeze source
and artifacts until both runs have been collected. The version below is an
example; use the version in `gradle.properties`.

```powershell
python verification/installed_mui/runtime.py prepare a1-base-001 --scenario base `
  --runtime .local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json `
  --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-native-probe-srg.jar
python verification/installed_mui/runtime.py launch a1-base-001
python verification/installed_mui/runtime.py collect a1-base-001

python verification/installed_mui/runtime.py prepare a1-mui-001 --scenario mui `
  --runtime .local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json `
  --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-native-probe-srg.jar `
  --adapter build/libs/orthlib-0.5.0-dev-mui.jar `
  --modularui '<exact official modularui-3.1.6.jar>'
python verification/installed_mui/runtime.py launch a1-mui-001
python verification/installed_mui/runtime.py collect a1-mui-001
```

All runs live under `run/installed-mui/<fresh-id>`. The exact MUI runtime hash
is checked before copying; a fork with the same filename/version fails. The
absence case admits neither MUI nor the adapter. The adapter has no ModContainer;
its actual loaded class source establishes its artifact identity.

Receipts bind process, current source, input fingerprint, Java/loader/LWJGL,
SRG mapping, actual mod/class origins and the complete assertion/capture inventory.
The collector additionally checks class-load origins, native DLL identities,
runtime errors, complete PNG data and matching check/capture events. It rejects
success claims based only on process exit. The public loader advisory setting
and isolated options are hashed inputs. No original user instance is accessed.

These are synthetic lifecycle/framebuffer checks, not physical-input, full-pack
or human visual acceptance. MUI multiplayer synchronization and server behavior
are outside the adapter's current client-only contract.

```powershell
python -m unittest discover -s verification/installed_mui -p 'test_*.py' -v
```
