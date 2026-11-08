# X5: pinned AOT conditions

This records preregistered source conditions and a preparation correction, not a
measurement result. The target is
`verification/platform.json`: Temurin `26.0.2.1+1`, Windows x86_64. The installed
JDK's `release` file identifies Adoptium source commit `6b28bd7149bb`; its
`bin/server` contains `classes.jsa`, `classes_coh.jsa`, `classes_nocoops.jsa` and
`classes_nocoops_coh.jsa`. No JVM was launched to prepare this note.

The campaign measures one frozen exported-core consumer process, combining the
unchanged `GeometryConsumerProbe` and `MeshConsumerProbe` through
`RuntimeStartupProbe`. It does not measure Minecraft startup, change consumers'
collector policy, or establish cross-GC cache compatibility. The baseline keeps
the JDK's ordinary default CDS. A trained-cache benefit is not, by itself,
evidence of a JEP 516 benefit; comparing the two trained formats isolates that
format choice within this G1 workload.

## Exact options and phases

In these argument vectors, `java` means the absolute `bin/java.exe` selected by
the target lock. The runner substitutes absolute, ordered JAR paths for the
illustrative `consumer.jar;orthlib-core.jar`, and absolute output paths for the
configuration and caches. Both JARs and their order remain identical across
training, assembly and use. There are no production output directories on the
classpath. The common `g1.args` file is exactly:

```text
-Xms256m
-Xmx256m
-XX:ActiveProcessorCount=2
-XX:+UseG1GC
-XX:+UseCompressedOops
-XX:-UseCompactObjectHeaders
-Dfile.encoding=UTF-8
-Duser.language=en
-Duser.country=US
-Duser.timezone=UTC
```

The wrapper independently reads named options through
`HotSpotDiagnosticMXBean.getVMOption` and requires these exact string values:

| VM option | Required value |
| --- | --- |
| `UseG1GC` | `true` |
| `UseCompressedOops` | `true` |
| `UseCompressedClassPointers` | `true` |
| `UseCompactObjectHeaders` | `false` |
| `InitialHeapSize` | `268435456` |
| `MaxHeapSize` | `268435456` |
| `ActiveProcessorCount` | `2` |

These observations are part of the wrapper's `vmOptions` output. Reading the
actual compressed-class-pointer value avoids explicitly passing its deprecated
startup flag. The query is a read, not a change to the VM configuration.

```text
java @g1.args -cp "consumer.jar;orthlib-core.jar" RuntimeStartupProbe

java @g1.args -XX:AOTMode=record -XX:AOTConfiguration=consumer.aotconfig -cp "consumer.jar;orthlib-core.jar" RuntimeStartupProbe

java @g1.args -XX:+UnlockDiagnosticVMOptions -XX:-AOTStreamableObjects -XX:AOTMode=create -XX:AOTConfiguration=consumer.aotconfig -XX:AOTCache=mapped.aot -cp "consumer.jar;orthlib-core.jar"

java @g1.args -XX:+UnlockDiagnosticVMOptions -XX:+AOTStreamableObjects -XX:AOTMode=create -XX:AOTConfiguration=consumer.aotconfig -XX:AOTCache=streamed.aot -cp "consumer.jar;orthlib-core.jar"

java @g1.args -XX:AOTMode=on -XX:AOTCache=mapped.aot -cp "consumer.jar;orthlib-core.jar" RuntimeStartupProbe

java @g1.args -XX:AOTMode=on -XX:AOTCache=streamed.aot -cp "consumer.jar;orthlib-core.jar" RuntimeStartupProbe
```

Assembly omits the main class because it does not execute the application.
Both assemblies consume the same unchanged configuration. Explicit two-phase
creation keeps training/assembly outside timed process launches and avoids the
automatic second JVM of `AOTCacheOutput`. Java 26's strict mode is `on`;
`required` is not the Java 26 spelling. `auto` can silently continue without the
requested cache and is unsuitable for admission evidence. These modes and
classpath constraints are specified in the [Java 26 launcher documentation](https://docs.oracle.com/en/java/javase/26/docs/specs/man/java.html).

The quiet ordinary baseline establishes the exact three-line workload output
checksum. Training is not quiet: successful explicit `record` writes the
unconditional stdout line ` AOTConfiguration recorded: <configuration path>`
(including one initial space), independently of unified logging. Require this
selected-path completion message and the actual configuration file/hash, while
validating exactly the three extracted workload JSON records. Preserve the
complete raw stdout/stderr. `-Xlog:aot*=off` does not suppress this
[`tty->print_cr` message](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMetaspace.cpp#L1193).

`AOTStreamableObjects` is **DIAGNOSTIC** in the exact pinned
[flag declaration, lines 79-80](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/cds_globals.hpp#L79).
Its explicit use requires `UnlockDiagnosticVMOptions` first. It chooses the
format while writing, not while reading; omit it from production-phase launches.
The [writing-mode implementation, lines 351-384](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/heapShared.cpp#L351)
otherwise warns that the option is only used for writing the cache.

## Admission evidence

Run separate untimed admission launches with the same inputs and add this single
logging argument before `-cp`:

```text
-Xlog:aot=info,cds=info,aot+heap=info,class+load=info,class+path=info,gc=info
```

Capture stdout and stderr. Ignore only normal unified-log decorators when
matching the following message bodies; bind paths to the selected file rather
than accepting an arbitrary filename. Every positive admission also needs exit
zero, the complete consumer assertions/output, and unchanged input hashes.

| Condition | Required evidence |
| --- | --- |
| Ordinary baseline | `Opened shared archive file ` naming exactly the pinned JDK's `bin/server/classes.jsa`, and `java.lang.Object source: shared objects file`. This proves default CDS is present. Report its AOT-linking state without assuming that every distribution's default archive lacks that optimization. |
| Each assembly | The entire body `AOTCache creation is complete: <exact cache path> <decimal byte length> bytes`, with the reported positive length equal to the actual file length, plus a retained SHA-256. This is an unconditional `tty` message; exit zero or a path prefix alone is insufficient. |
| Both trained-cache admissions | `Opened AOT cache ` naming the intended cache; `initial full module graph: enabled`; `Using AOT-linked classes: true (static archive: has aot-linked classes)`; and class-load records for all five profile witnesses: `RuntimeStartupProbe`, `GeometryConsumerProbe`, `MeshConsumerProbe`, `dev.orthlib.api.geometry.Point3` and `dev.orthlib.api.mesh.MeshDefinition`, whose source begins `shared objects file`. |
| Mapped-format admission | `Heap data mapped at ` and no streamed-materialization witness below. This identifies the format's loader path, not a guarantee that Windows performed OS memory mapping. |
| Streamed-format admission | `Max bootstrapping memory: ` at the `aot,heap` tag and no `Heap data mapped at `. Retain any `start to finish materialization time:` and other materialization statistics, but do not require an asynchronous cleanup statistic that a very short process may not finish producing. |

The exact source locations are [archive opening](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/filemap.cpp#L726),
[assembly completion](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMetaspace.cpp#L966),
[module-graph logging](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMetaspace.cpp#L1821),
[AOT-linking logging](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMetaspace.cpp#L2165),
[mapped-path success](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMappedHeapLoader.cpp#L690),
and [streamed-path bootstrap](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotStreamedHeapLoader.cpp#L731).
The mapped path can [read the bytes into the heap on Windows](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMappedHeapLoader.cpp#L635)
before printing its success message. Do not require the `object_streaming_mode`
header field: it is not printed by an ordinary successful launch.

Timed launches retain strict `on` for trained caches and omit admission logging
equally across arms. Their exact flags, cache hashes and successful workload
output remain checked. An admission failure invalidates the affected arm; it is
not a slow timing sample or evidence against the API.

## Negative admission and identity

Require these bounded negative checks, outside measurement:

1. An absent cache path with `AOTMode=on` must return nonzero before the workload
   success marker. For an ordinary missing file, the source emits
   `Specified AOT cache not found (`. A successful fallback fails this check.
2. Copy each positive cache and replace only its first four magic bytes with
   `X5!!`. Strict use must return nonzero before any workload record, with
   `The AOT cache has a bad magic number: ` followed by the hexadecimal magic.
   The source also terminates with `Unable to use AOT cache.`. Retain the
   corrupted cache/hash and diagnostics; the positive cache stays unchanged.
   These bodies come from [generic header validation](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/filemap.cpp#L444)
   and [strict failure](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotMetaspace.cpp#L1428).
3. In a separate negative fixture, copy the consumer/core JARs, record and
   assemble a cache against those copies, then add a harmless resource entry to
   that fixture's consumer JAR so its length changes while it remains a valid
   JAR. Strict use at the same paths must return nonzero before the workload
   success marker, with `This file is not the one used while building the AOT cache:`
   and `size has changed`. Preserve the before/after hashes, cache and logs. Never
   modify the positive staged inputs or the exported build artifacts.

The [pinned JAR check, lines 426-434](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotClassLocation.cpp#L426)
compares size and optionally timestamp; it is not a cryptographic content check.
The runner independently binds SHA-256, size, timestamp and ordered classpath,
plus exact JDK files/release/default archives, OS/architecture, CPU identity,
reference/header layout, heap, processor count, collector and JFR conditions.
Record or scrub `JAVA_TOOL_OPTIONS`, `JDK_JAVA_OPTIONS`, `_JAVA_OPTIONS` and
`JDK_AOT_VM_OPTIONS`. No JDK, artifact or flag change silently reuses a cache.

## Preparation 01 correction

The coordinator's retained
[`x5-20261106-01` baseline stderr](evidence/x5-20261106-01/baseline-oracle.stderr)
reported three G1 collector beans, while the initial wrapper incorrectly
expected two. It also reported the warning produced by the explicitly supplied
`UseCompressedClassPointers` flag. The preparation stopped before training or
timing; its [failed preparation record](evidence/x5-20261106-01/failed-prepare.json)
and original inputs remain immutable. No timing result is derived from it.

Profile `x5-exported-consumer-startup-02` corrects those preconditions with the
same schedule and decision thresholds. The exact sorted bean inventory is:

```text
G1 Concurrent GC
G1 Old Generation
G1 Young Generation
```

The pinned [G1 monitoring constructor](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp#L90)
names all three managers; its [manager inventory](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/gc/g1/g1MonitoringSupport.cpp#L216)
returns all three. [MemoryService](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/services/memoryService.cpp#L80)
registers them, the [native manager factory](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/services/memoryManager.cpp#L95)
creates collector beans, and the [Java management helper](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/java.management/share/classes/sun/management/ManagementFactoryHelper.java#L143)
retains every collector bean. `G1 Concurrent GC` is a G1 management bean, not
evidence that another collector was selected.

`UseCompressedClassPointers` is [default true in this binary's source](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/globals.hpp#L1397).
The pinned [special-flag table](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/arguments.cpp#L539)
marks it deprecated since 25 and obsolete from 27. In the selected 26 build,
[explicit argument parsing](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/arguments.cpp#L925)
warns but still accepts the option. Corrected preparation removes that argument
from every phase and verifies its actual value through the public
[named VM-option query](https://docs.oracle.com/en/java/javase/26/docs/api/jdk.management/com/sun/management/HotSpotDiagnosticMXBean.html#getVMOption(java.lang.String)).
Unlike `getDiagnosticOptions()`, this query is not restricted to options that
can be changed while the VM runs. Unexpected stderr remains a rejection; no
blanket warning allowance is introduced.

## Native and cross-GC boundaries

The native harness's explicit `--illegal-final-field-mutation=debug` is an
[incompatible module property in this pin](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/runtime/arguments.cpp#L344).
It disables [optimized module handling and the full module graph](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/cdsConfig.cpp#L842);
a cache containing AOT-linked classes is then [ineligible](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/filemap.cpp#L1714).
This does not disable all ordinary CDS or [all archived object subgraphs](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/heapShared.cpp#L935).
The pin explicitly supports `--add-opens` in this machinery; the older generic
JEP 483 prohibition is not the selected implementation. Classes outside built-in
loaders are [excluded from AOT-linking candidates](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/aotClassLinker.cpp#L126).
These are source conclusions, not observed native cache failures.

[JEP 516](https://openjdk.org/jeps/516) introduces collector-neutral cached-object
streaming; it does not preserve arbitrary consumer state or native resources.
This campaign tests both formats on G1 only. A distinct future cross-GC
correctness check could train/assemble a streamed cache under G1 with
`-XX:-UseCompressedOops`, then strictly admit the same cache under G1 and ZGC
with matching class-pointer and header layouts. The current compressed-oop cache
must not simply be carried into ZGC: the [pinned header validation](https://github.com/adoptium/jdk26u/blob/6b28bd7149bb/src/hotspot/share/cds/filemap.cpp#L1913)
rejects changed compressed-oop, compressed-class-pointer or compact-header
settings even when objects are streamed. That supplement is not part of X5's
first campaign and no cross-GC result is claimed.
