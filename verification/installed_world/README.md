# Installed Cubature provider qualification

This separate W0 harness uses the exact installed Cleanroom runtime cache and
Java lock. It installs only the root OrthLib JAR, platform probe, world probe,
optional Cubature adapter, and the external Cubature runtime the set holds for
OrthLib (`cubature:mod@orthlib`). All OrthLib classes must be ordinary Java 26
bytecode. The owner JAR is admitted by the exact SHA-256 that hold names, and its
commit is recorded from it; its historical build toolchain is not an OrthLib
support lane.

Build the SRG artifacts with the pinned JDK, then preserve their source generation
until collection. These example names must match the actual build output:

```powershell
$runtime = '.local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json'
# The held Cubature, in the Store's files/ by the SHA-256 set.json's cubature:mod@orthlib names:
$owner = '<store>/files/<sha256>/Cubature-cleanroom.jar'
python verification/installed_world/runtime.py prepare w0-server-001 --scenario server `
  --runtime $runtime --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-platform-probe.jar `
  --world-probe build/libs/orthlib-0.5.0-dev-world-probe.jar `
  --adapter build/libs/orthlib-0.5.0-dev-cubature.jar --cubature $owner `
  --eula-authorization 'User accepted for OrthLib isolated test servers in this session'
python verification/installed_world/runtime.py launch w0-server-001
python verification/installed_world/runtime.py collect w0-server-001

python verification/installed_world/runtime.py prepare w0-client-001 --scenario client `
  --runtime $runtime --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-platform-probe.jar `
  --world-probe build/libs/orthlib-0.5.0-dev-world-probe.jar `
  --adapter build/libs/orthlib-0.5.0-dev-cubature.jar --cubature $owner
python verification/installed_world/runtime.py launch w0-client-001
python verification/installed_world/runtime.py collect w0-client-001
```

Runs live under `run/installed-world/<fresh-id>`. Preparation records source,
platform, JDK, runtime, configuration and artifact hashes; the launcher verifies
them again. No donor mods, configurations, worlds or accounts are imported.

The server creates an explicit `orthlib_world` world through Cubature's public
world-type factory. Its probe installs a counting generator and in-memory storage
factory before world creation, with world bounds `[-1073741824,1073741824)`,
generation-height range `[0,256)`, zero spawn cube radii, and vanilla chunk-world
generators disabled. This is a disposable
fixture, never a retained save. Server networking is loopback only on an ephemeral
port. After the observation checks the server also runs the random-tick fixture of
[T1](../../docs/acceptance/t1-random-tick-owners.md): forced, probe-filled sections in
the cubic overworld and the vanilla End, with `allow-nether` enabled for that run so
the End ticks. The world probe writes its receipt after two server ticks, and the
existing platform probe performs the orderly shutdown on the third.

The client remains at the main menu. Its extension creates and disposes a detached
native `WorldClient` and exact Cubature provider on the real client thread. This
qualifies provider behavior, not network joins, live client rendering or a complete
pack. Native client initialization uses the owner's internal initialization seam
only inside the test fixture; the production adapter uses public APIs.

The collector requires both server receipts, or the exact client extension
inventory, and verifies actual process/mapping/class origins. Every observation
window must retain the same storage/generation counters and cube-load event count.
The server also exposes loaded cube count; the client records `-1` because no
public count exists. Client replacement and placeholder windows are checked
separately. These counters measure native side effects; exact source/bytecode and
adapter tests establish which provider entrypoints are used.

The owner's known missing `MixinItemMap` warning remains visible in the preserved
log. It is recorded, never suppressed or treated as held-map qualification.
Unhandled JVM errors and fatal logs still reject the run.

```powershell
python -m unittest discover -s verification/installed_world -p 'test_*.py' -v
```
