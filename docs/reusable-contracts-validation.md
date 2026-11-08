# Reusable contract verification

Historical baseline, identified explicitly during the 7 November 2026 closeout.
The Java 25 requirements, commands and results below describe that earlier
checkpoint. They are not instructions for the current checkout. Current
implementation and verification use the exact Java 26 target in
[Master Plan 2](master-plan-2.md) and the [verification guide](../verification/README.md).

The integrated Java 25 build passed 146 core tests, 27 common/client tests and 11 development-test-kit tests, with no failures, errors or skips. The core has no Minecraft, loader, GL, Signal, GTCEu or MUI linkage. Both mod exports contain the expected core classes; the MCP export embeds exactly the standalone core class bytes. The runtime artifact has Cleanroom metadata and Java 25 classfiles. Neither runtime artifact includes test-kit or probe classes.

The external consumer compiled against exported jars and their declared dependencies. It exercised all new contract families, including the native NBT adapter, and passed 19 prepare-phase and 20 resume-phase checks in separate JVM processes. The checkpoint binds source, artifact/dependency and resource fingerprints, checked around compilation and both executions. The complete source file set is re-enumerated, so an added file or modified input invalidates the record.

The native NBT consumer uses the exported MCP jar. A separate core consumer compiles against standalone core, then executes against the installable reobfuscated mod jar with no Minecraft or standalone core on its runtime classpath. It asserts each API family's code-source origin and checks its behavior. These standalone JVM probes do not simulate a loader. Native client/server startup, world persistence, GL behavior, full-pack compatibility and human acceptance remain separate qualification lanes. Signal and GTCEu are unchanged by this library implementation.

Reproduction on JDK 25:

```powershell
.\gradlew.bat --no-build-cache cleanTest :core:cleanTest :testkit:cleanTest build -I verification/contracts.init.gradle writeContractProbeClasspath
python verification/inspect_artifacts.py --signal <signal-checkout>
python verification/run_contract_probe.py
```

Records: [build log](../evidence/reusable-contracts-build.log), [artifact/source/test checks](../evidence/reusable-contracts-artifacts.json), and [external consumer](../evidence/reusable-contracts-consumer.json). Earlier presentation and MUI records describe their own pinned checkpoints.
