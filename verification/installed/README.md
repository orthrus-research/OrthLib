# Installed platform qualification

This harness runs the root OrthLib SRG artifact with an opt-in SRG platform probe
through the released Cleanroom Foundation bootstrap. It does not call `runClient`
or use the Gradle userdev runtime. The current exact platform is the platform
of the set this checkout builds from (`verification/platform_target.py`).
The bootstrap uses Foundation's normal default class loader; it does not opt into
the alternative `foundation.loadsall` loader.

The cache imports only verified libraries and native DLLs from a previously
preserved installed-runtime manifest. Every library is matched to the official
installer metadata by Maven path, SHA-1 and size; every extracted native is also
matched to its original JAR entry. Vanilla server and client assets are downloaded
from the official Minecraft URLs and matched to their published hashes. No source
instance mods, configuration, accounts, worlds or asset-directory pointers are
copied. The current cache route supports Windows x64.

From the repository root, after the aggregate and scoped Java 26 build succeeds:

```powershell
python verification/installed/runtime.py cache --reference-manifest '<preserved-production-runtime.json>'
python verification/installed/runtime.py prepare p0-client-001 --scenario client `
  --runtime '.local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json' `
  --candidate 'build/libs/orthlib-0.4.0-dev.jar' `
  --probe 'build/libs/orthlib-0.4.0-dev-platform-probe.jar'
python verification/installed/runtime.py launch p0-client-001
python verification/installed/runtime.py collect p0-client-001
```

Use a fresh run ID every time. Preparation snapshots source and all selected input
identities in `run/installed/<run-id>`. Freeze source and build outputs until
collection finishes; changes invalidate the prepared result. A failed cache
download may be retried; verified completed files are reused and partial transfers
remain separately named. A completed cache receipt is never overwritten.

For the dedicated-server candidate, use `--scenario server`. Preparation writes
`eula=false` unless `--eula-authorization` supplies actual explicit user consent
for this OrthLib isolated server. Launch refuses an unaccepted candidate. After
reviewing an unaccepted candidate and receiving consent, prepare a fresh run with
the same artifact/runtime inputs and that exact authorization text. Never reuse
consent from another project. The server binds loopback on an ephemeral port and
creates a fresh small flat world. Its noninteractive console uses the public
`terminal.jline=false` and `terminal.ansi=false` properties; process errors remain
visible and are checked during collection. The client uses an offline fixture identity,
stays at the main menu, and captures a framebuffer screenshot.

Each isolated fixture sets the public loader configuration
`general.DISABLE_PATCH_MOD_CHECK=true` in `config/forge_early.cfg`. This suppresses
the interactive Fugue/Scalar presence advisory so the root/probe-only test does
not acquire unrelated patch-mod dependencies. The setting is part of the hashed
preparation inputs. It was verified against the exact Cleanroom 0.7.14-alpha
universal JAR and the selected commit's
[ForgeEarlyConfig](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/forge/src/main/java/net/minecraftforge/common/ForgeEarlyConfig.java)
and [PatchModPresentChecker](https://github.com/CleanroomMC/Cleanroom/blob/a2d896c13355371b8f7c9b6ed807166cc4b1b3a2/module/cleanroom/src/main/java/com/cleanroommc/common/PatchModPresentChecker.java).
This fixture choice does not qualify a third-party mod stack.

The launcher directly owns the JVM, removes injected Java option environment
variables, records its PID and exit, and enforces a bounded deadline. The collector
requires both successful process exit and the complete probe receipt from that
same PID/directory, exact source/artifact/runtime identities, actual installed
ModContainer/code sources, an observed SRG environment, the complete scenario
assertion set, and class-load evidence. Server collection rejects loaded OrthLib,
Minecraft or OpenGL client classes and optional adapter classes. Client collection
requires the exact LWJGL version, current GL context and the main-menu screenshot.
The JVM native-library log is retained, actual loaded DLLs are hashed, and client
collection requires the loaded core LWJGL DLL to match the exact prepared native
input. Other JVM-reported LWJGL DLLs are checked too; this log is not a complete
operating-system module inventory. Final-field mutation diagnostics run in `debug` mode so actual
mutating callers remain visible in the process log without blanket permission.
Unhandled JVM linkage/errors and fatal markers in the process log reject the run
even when the probe's own assertions passed.
The result is isolated installed-artifact qualification; it does not claim full
pack coverage, physical input or human visual acceptance.

Run the failure-boundary tests without launching a game:

```powershell
python -m unittest discover -s verification/installed -p 'test_*.py' -v
```
