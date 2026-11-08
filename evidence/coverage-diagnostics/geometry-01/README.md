# Geometry 01 diagnostic evidence

The original native process exited successfully, but its frozen semantic
collector rejected the synthetic checker bounds. That attempt remains failed;
no accepted collection was written or substituted.

`original-semantic-failure.txt` reproduces the original error using the original
frozen collector and retained native outputs. `diagnostic.json` binds those
inputs, both collector versions, the selected target, the source snapshot and
all 64 JSON artifacts and 19 captures by SHA-256.

The retained selected Cleanroom patch explicitly removes the former 0.01-pixel
UV inset. The registered 16 by 16 origin sprite therefore has exact bounds
`[0, 1, 0, 1]`; all six native checker buffers contain the corresponding exact
float32 endpoints. The proof includes the original userdev archive and selected
patched Minecraft class identities. The copied patch retains its original bytes
and upstream provenance; it is evidence, not OrthLib production code.

The second correction admits and exhaustively checks the native flat world's
fourth layer: 256 upward grass top faces at height four in `CUTOUT_MIPPED`.
The complete 16 by 16 grid, fixture-object exclusion, raw buffer hashes and
lighting bounds remain checked. Native ground appearance is outside OrthLib
material parity.

The corrected semantic replay reconciled all 53 scoped cases. Its record has
`diagnosticOnly: true`, `nativeQualification: false`, and
`requiresFreshQualification: true`. It does not retroactively qualify this run.
`replay.py` preserves the read-only reproduction procedure and writes evidence
exclusively so existing results cannot be overwritten.
