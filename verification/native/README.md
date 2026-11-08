# Isolated native presentation verification

This opt-in fixture is a separate mod built by `nativeProbeJar`. It is excluded
from the OrthLib mod, core, MUI adapter and testkit artifacts. It creates a fresh
`run/native/<run-id>/client` and a sibling evidence directory. It never opens a
player world or connects to a server.

After a build on the exact Java 26 target in `verification/platform.json`, with
source edits stopped for the duration of the run:

```powershell
.\gradlew.bat build nativeProbeJar
python verification/native/launch.py --scenario mui --run-id presentation-mui-01 --launch
python verification/native/collect.py presentation-mui-01
python verification/native/launch.py --scenario base --run-id presentation-base-01 --launch
python verification/native/collect.py presentation-base-01
```

Run identifiers cannot be reused. The launcher retains candidate JAR snapshots,
source identities and logs. The init script rejects changed inputs before the
client starts and records every actual native classpath artifact. Collection
requires the complete scenario assertion and framebuffer inventory, valid PNG
checksums/rows, a successful explicit receipt, successful launcher exit and
unchanged source, candidate and dependency fingerprints. A successful process
exit alone never passes collection. The outer launch deadline is 600 seconds;
the in-client deadline is 180 seconds. Timed-out and failed attempts are retained.

Schema-2 receipts bind the target manifest hash, exact Java vendor/build,
Cleanroom and actual LWJGL version. Retained schema-1 Java 25 runs are historical;
they cannot qualify the new target. Installed SRG client/server qualification
has its own [harness](../installed/README.md) and receipts.

The MUI scenario mounts a procedural folder resource pack through Minecraft's
public repository API. A consumer-owned native panel binds the production image
backend and MUI adapter. Framebuffer pixels verify image/style updates on an open
panel, changed texture bytes through actual full resource reload, named regions,
native fallback and resized layout. Other assertions cover rejected manifests,
invalid/missing/wrong-size PNGs, explicit nulls, default reset, repeated native
close/open, cache invalidation and preservation of borrowed native textures.
The base scenario starts with neither MUI nor the adapter on its runtime
classpath and exercises a core contract at the main menu.

The fixture releases its binding through `ModularScreen.onClose`, the native
screen lifetime callback. MUI 3.1.6 retains its panel and wrapper stack when
Minecraft substitutes `GuiMainMenu` for a null close. It has no public stack
removal method. The fixture therefore calls MUI's existing `onGuiChange(null)`
cleanup branch after verifying that all retired wrappers belong to this fixture;
it never posts a global event or removes foreign wrappers. This is consumer host
lifecycle glue, not behavior installed by the OrthLib adapter.

These are Cleanroom **userdev** native checks of the packaged **MCP development**
JARs. The launcher separately retains the installable SRG-reobfuscated main and
adapter JARs, but does not claim to have run those files in an installed game.
No full-pack, physical-input, human visual acceptance, server synchronization or
dedicated-server qualification is inferred. The normal OrthLib runtime installs
no probe listeners or fixture content.

Workflow reference: GuideGTR's `tools/native` and isolated client verification
use the same source-bound, fresh-run evidence pattern. This fixture uses its own
namespace, panels, procedural PNGs, manifests and assertions. No GuideGTR or
Signal instance or content is modified.

Tool regression checks:

```powershell
python -m unittest discover -s verification/native -p 'test_*.py' -v
```
