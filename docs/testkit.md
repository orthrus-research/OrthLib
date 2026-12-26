# Development test kit

The separate `orthlib-testkit` Java 26 artifact is for development and verification. It is not embedded in the mod or core jars. Its tests run through the root `check` task.

`ParityProbe` compares selected identities, result digests, lifecycle order and caller-defined input fingerprints before exposing timing. It repeats those comparisons during measured passes and discards all timings after drift or mutation. Results separate measured, rejected and aborted runs. The ordered corpus digest includes each case identity and input fingerprint; measurements from different digests must not be pooled. Copying, fingerprints and the completeness of observations are consumer responsibilities. The simple aggregate timings are not warmed, forked statistical benchmarks or evidence of Minecraft performance.

`ProcessCheckpoint` stores a bounded payload with source, dependency and resource SHA-256 fingerprints. Resuming requires another process identity and PID, the same checkpoint and fingerprints, and an intact payload hash. It owns payload arrays and refuses to overwrite earlier evidence. It does not discover the correct source/dependency/resource set: the harness must fingerprint all inputs that affect its claim. PID reuse may conservatively reject a legitimate restart. This is an accidental-drift check, not authentication against forged files. Tests run a second JVM; they do not start a game or qualify world persistence.

`Conservation` compares exact quantities by consumer-supplied immutable keys, using arbitrary-precision totals. The caller must include every independently owned bucket exactly once. `RegionVisibility` checks the selected image region against the consumer's alpha and pixel-count thresholds. A threshold of zero permits deliberately transparent regions. Neither helper imposes game content policy.

`EvidenceHash` streams SHA-256 over files and verifies expected digests. Fresh source-bound records belong beside the harness evidence; they do not replace native client/server, graphics, pack compatibility or human acceptance testing.

The design is informed by independent GTCEu backport parity, persistence, conservation and asset checks at local integration commit `610848c9a669c4c98fdb8d6afa7ddff33dbfa0e0`. These generic helpers are new implementations and contain no game fixtures or copied donor implementation.
