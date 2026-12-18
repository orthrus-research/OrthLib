# Java 26 symbolic artifact audit

`verification/classfiles/audit.py` compiles and runs a development-only scanner
using the standard Java Class-File API. It reads the exact JDK and ordinary
classfile target from `verification/platform.json`. It does not add a library,
transformer, preview flag or game dependency to any production artifact.

## Inspection contract

The scanner parses archive classfiles into symbolic models, inspects each model
and publishes detached strings, numbers and lists. A model and its lazy children
stay inside one scanning operation. The tool does not define scanned classes,
put scanned JARs on its runtime classpath or resolve their hierarchy. In
particular, it does not invoke the default `ClassFile.verify` hierarchy resolver.
Its claim is structured inspection, not full JVM verification or runtime safety.

The [Java 26 API documentation](https://docs.oracle.com/en/java/javase/26/docs/api/java.base/java/lang/classfile/package-summary.html)
describes lazy model inflation and accessor failures on malformed input. The
scanner catches these failures throughout traversal, including generic and
annotation metadata and method-body decoding. No shared mutable class models
cross a worker boundary.

References are reported in separate categories:

| Category | Inspected structures |
| --- | --- |
| Linkage | Class constants, field/method descriptors, name-and-type and method-type constants, record component descriptors, superclasses/interfaces and exception-handler types. Constant-pool type references include bootstrap and stack-map dependencies. |
| Signatures | Class, method, field and record generic signatures, nested classes, arrays, arguments, bounds and throws clauses. |
| Annotations | Visible/invisible annotations, type and parameter annotations, defaults, recursive nested/array values and class/enum values. |
| Debug metadata | Local-variable descriptors and generic signatures. These are explicitly distinguished from executable linkage. |
| Reflection string candidates | Ordinary and annotation string literals resembling known platform or fixture class names. These are informational and do not become structural dependencies. |

Unknown/custom attributes and non-linkage metadata without a dedicated decoder
are listed as uninterpreted (for example source-debug text and JDK compilation
identifiers). Remaining standard structural payloads, including exceptions,
inner/nest classes, bootstrap methods, stack-map frames and modules, are traversed
explicitly instead of assuming an attribute's string representation decodes it.
Standard method bodies
are decoded, but the tool does not prove stack/type correctness, dynamic lookup
targets, resource-driven dependencies, reachability or runtime absence. A string
scan remains potentially useful for a separate reflection investigation; a
literal alone is not a structural linkage failure.

Every class entry, including any multi-release variants, must be ordinary
`70.0`. Entry paths must agree with declared names. Duplicate archive entries,
malformed/truncated input detected during this traversal, a wrong major version and preview minor versions
reject the artifact. Limits are 16 input artifacts, 256 MiB per archive,
40,000 archive entries, 20,000 classes per archive,
8 MiB per class, 128 MiB expanded class bytes per archive and metadata traversal
depth 128. Exceeding a limit is rejection, not partial acceptance.

The `core` and `testkit` policies reject Minecraft, Forge, Cleanroom, LWJGL,
CCL and named consumer type references in all structural categories. The `root`
and `core` policies also reject optional adapter types. `root`, `core` and
`adapter` reject packaged verification/testkit classes and dependencies on them.
`inspect` retains structured findings without dependency-isolation restrictions;
it still requires correct classfile versions and successful parsing.

## Acceptance fixtures

The fixture suite compiles temporary Java 26 inputs into a separate directory
from the scanner. It checks direct descriptors, generic-only dependencies,
annotation class/default/enum/nested-array values, type/parameter/record
annotations, debug-only local signatures, bootstrap references, nested generic
types, production fixture leakage, wrong versions, truncated bytes, a malformed
instruction and generic signature, duplicate entries, byte limits and opaque
attributes. Descriptor-shaped strings remain free of structural violations.
A class-load log confirms that fixture classes are not loaded by the scanner;
an initializer that would throw supplies an additional initialization guard.

```powershell
python -m unittest discover -s verification/classfiles -p 'test_*.py' -v
```

These are scanner tests. They do not qualify OrthLib's current output JARs.

## Artifact use

Run after building and freezing the source/artifact inputs:

```powershell
python verification/classfiles/audit.py --run-id classfiles-001 --profile all
```

`--profile root` audits root/core/testkit and, under the `testkit` policy, mixinkit.
`all` additionally audits the optional MUI adapter. An explicit list is available for diagnostic use:

```powershell
python verification/classfiles/audit.py --run-id classfiles-explicit-001 `
  --artifact 'core=core/build/libs/orthlib-core-0.5.0-dev.jar' `
  --artifact 'root=build/libs/orthlib-0.5.0-dev.jar'
```

Each fresh `evidence/classfiles/<run-id>` contains the compiler log, scanner
result/log and receipt. The receipt binds source inventory, exact target and
runtime/compiler identities, command lines, input/output hashes and successful
exit. Source/target or artifact changes during inspection reject the receipt.
Run identifiers cannot overwrite earlier evidence. No standalone test, native
launch, whole-pack or human acceptance claim follows from an audit pass.

Implementation is independently authored against the pinned JDK's public API,
`javap`/`src.zip` and its official documentation. No third-party parser code is
copied or shipped.
