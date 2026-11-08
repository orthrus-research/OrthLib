# X2 final evidence: x2-20261106-02

Decision: retain scalar production. Numerical parity passed; timing promotion
was inconclusive under the unchanged registered calibration gate. See
[the experiment report](../../../../../docs/experiments/x2-vector-kernels.md).

- `registered-profile.md` is the exact profile frozen before final preparation
  and measurement. The current report adds findings without changing that copy.
- `manifest.json` binds the exact Java 26 installation, host, core JAR,
  dependencies, experimental sources, generated classes, commands and timings.
- `parity.log` records 22 cases, 139,964 points and three explicit rejections.
- `calibration.json` and `calibration.log` retain every scalar calibration
  observation, including the size-7 adverse fork-2 transient.
- `calibrated-rule.json` records the threshold frozen before comparison and the
  inconclusive calibration status.
- `comparison.json` and `comparison.log` retain all 24 measured rows with three
  forks and five iterations each, including confidence intervals and GC metrics.
- `decision.json` contains the deterministic gate evaluation. Its allocation
  failures refer to un-attributed aggregate profiler readings; they do not
  establish a kernel allocation site.
- `sources/` and `platform.json` preserve the measured source and target inputs.
- `sha256.json` hashes the immutable receipt files and source snapshots; this
  explanatory README is outside that index.

These files are byte-for-byte copies of the completed local run under
`verification/experiments/x2/runs/x2-20261106-02`. The ignored run directory also
retains generated classes and dependency/core JARs. Third-party binaries are not
vendored in this evidence directory; their exact URLs and hashes are in the
manifest. The source runner accepts a fresh run ID for reproduction and refuses
to overwrite an existing run. Reproduction requires the identified core JAR, or
a new explicitly identified reference artifact and separately scoped results.

No production source, dependency, flag, native instance or public API was changed
by this experiment. The earlier `x2-20261106-01` was preparation-only and is not
performance evidence.
