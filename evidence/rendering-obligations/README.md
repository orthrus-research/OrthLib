# Rendering obligation evidence

The current inventory is [r0-inventory-20261106-03](r0-inventory-20261106-03/README.md).
Its [JSON](r0-inventory-20261106-03/obligations.json) records exact current consumer
source hashes, proposed dispositions and explicit incomplete proof status.
Its [primary workflow map](r0-inventory-20261106-03/primary-workflows.json)
adds 13 manually reviewed behavior contracts, ownership/thread requirements,
intentional differences and target fixtures for the first five consumers.

The source pass inspected 1,746 Java files and selected 188 files with CCL text:
186 import-bearing files plus the mod dependency and mixin-connector references.
The 186 previously inventoried source files still match their transferred hashes.
There are 4,668 source occurrence/obligation rows and four dependency/resource
metadata files. These occurrence counts include declarations, type references and
receiver/member candidates; they are not independent APIs or implementation tasks.

Java 26's Class-File API additionally recorded 2,866 reference rows in the exact
historical consumer JAR (2,224 class entries inspected). Those rows remain
historical; no consumer build or installed runtime was performed by this tool.

Runs 01 and 02 are retained development evidence. Run 01 attributed some generic
container calls to their CCL type arguments; the corrected parser has a regression
fixture for that boundary. Run 02 had the corrected parser but combined newly
covered textual files with changed prior-source files in its summary label.
Run 03 separates those facts. Use run 03 for the current inventory.

Four focused parser-boundary checks passed. The native R0 rendering fixture and
its actual installed receipts are independent evidence. Every generated behavior
row remains incomplete until its capability/profile and consumer review close it.
