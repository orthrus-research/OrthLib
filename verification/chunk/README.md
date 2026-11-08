# Installed live-world chunk qualification

This isolated fixture uses the exact Java 26/Cleanroom platform and verified
official runtime cache. It installs only the SRG root and standalone chunk probe
under a fresh `run/chunk/<id>` directory. The existing installed bootstrap is
reused through in-process bindings; its source and root-only platform profile
are not changed by this harness.
Preparation requires the exact `ChunkProbeMod` entry point, classes contained
in `dev.orthlib.verification.chunk`, and a sole `orthlib_chunk_probe` mod entry
in `mcmod.info`. The shared launch function is bound to this harness's plan
validator, so it repeats the chunk-specific admission before starting Java.

```powershell
python verification/chunk/runtime.py prepare chunk-001 `
  --runtime .local/installed-runtime/orthlib-p0-java26-cleanroom-0.7.14-alpha/runtime.json `
  --candidate build/libs/orthlib-0.5.0-dev.jar `
  --probe build/libs/orthlib-0.5.0-dev-chunk-probe.jar
python verification/chunk/runtime.py launch chunk-001
python verification/chunk/runtime.py collect chunk-001
```

Use the actual matching artifact version and a fresh identifier. Freeze source
and build outputs from preparation through collection. This is a client with a
new integrated world, not a dedicated-server EULA workflow. The only world path
admitted is `<run>/client/saves/orthlib-chunk-<id>`. The fixture must save that
world and return to the main menu before requesting shutdown. No user instance
or existing world is opened. `-XX:ActiveProcessorCount=2` is part of the hashed
profile and Java argument file to bound native chunk worker fan-out.

`profile.json` is the exact assertion/capture protocol. The collector requires
all 26 checks, both complete 960x540 PNG captures, successful JVM exit, exact
runtime/source/artifact/process identity, actual installed mapping and loaded
root/probe classes, and the verified native DLL identities. Fatal/linkage errors
in the process log reject a nominally passing probe.

Additional numerical admission checks require a separate worker thread, a
superseded captured request and matching current/published request, three held
stale preparations with zero stale publications, a forward atlas-generation
change, positive live block/light reads and uploaded bytes, and complete VBO
retirement. The three stale preparations correspond to request supersession,
resource reload and world retirement. Their count is not a claim that stale
work was uploaded or published. The saved world identity and lifecycle
observations are preserved in `evidence/collection.json`.

This qualifies only the explicit installed fixture. It does not qualify all
chunk providers, mod callbacks, consumer renderers, packs or physical input.
Run tooling rejection checks without launching Minecraft:

```powershell
python -m unittest discover -s verification/chunk -p 'test_*.py' -v
```

The archive preparation test uses synthetic Java 26 class archives and executes
the real copy, hashing, source-snapshot and argument-file preparation code. It
stubs JDK inspection and runtime inputs; it is tooling evidence only.
