# Rendering obligation inventory

Run from OrthLib with its exact Java 26 installation available:

```powershell
python verification/rendering/inventory.py --run-id <fresh-id>
python verification/rendering/primary_workflows.py evidence/rendering-obligations/<fresh-id>/obligations.json
python -m unittest discover -s verification/rendering -p 'test_*.py' -v
```

The inventory reads the consumer source tree and preserves hashes for every Java
source file. Its Java helper uses javac's parse-only AST to bind CCL name/receiver
candidates to source lines and enclosing methods/fields. Wildcard imports are
expanded against the exact donor artifact. Container type arguments remain
signature references; their container methods are not misidentified as donor
methods. No consumer source is compiled, initialized, modified or launched.

Source expressions are lexical evidence: dependency attribution, inherited
receiver semantics and foreign dynamic/reflection paths require review. Every
generated row therefore retains `proofStatus: incomplete`. Responsibility
categories are proposed owner assignments, not completed migrations.

The helper also uses Java 26's stable Class-File API to inventory descriptors,
constant-pool references and member instructions in the exact preserved handoff
artifact. Models stay within one scanning worker; only detached summaries are
serialized. That JAR is explicitly historical and is not bound to the current
dirty consumer sources. Its references cannot establish current-source runtime
reachability or CCL absence. No build or runtime claim follows from the scan.

Each run gets a fresh directory under `evidence/rendering-obligations/` containing
the raw parser result, policy-classified obligations, source identities and a
primary-workflow overview. Historical runs are never overwritten. Native R0
qualification is recorded separately by the rendering fixture.

The semantic annotator records 13 reviewed primary workflow obligations with
inputs/outputs, native ownership/thread rules, intentional donor bug fixes and
required target fixtures. It verifies each source hash against its selected
inventory and writes a fresh `primary-workflows.json`; these rows still require
actual target parity before their proof status can change.
