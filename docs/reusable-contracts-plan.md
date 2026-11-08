# Reusable contract scope

Historical baseline, identified explicitly during the 7 November 2026 closeout.
The Java 25 requirements, commands and results below describe that earlier
checkpoint. They are not instructions for the current checkout. Current
implementation and verification use the exact Java 26 target in
[Master Plan 2](master-plan-2.md) and the [verification guide](../verification/README.md).

This change adds the shared ownership, validation and lifecycle contracts identified while implementing the GregTech Modern backports. OrthLib owns the resulting Java 25 APIs. GregTech, AE2, MUI, recipe policy and world access remain outside the core library.

The starting project is preserved at `61953d3b3b25c24b237d893cecbee9b58ae7ddbd`. Its baseline and new contracts are covered by the [integrated verification checkpoint](reusable-contracts-validation.md).

| Contract family | Implementation owner | Boundary |
| --- | --- | --- |
| Bounded decoding and typed results | Validation worker | JDK-only budgets/results in core; JSON integration; separate common Minecraft NBT adapter. |
| Identity, incarnation and revision guards | Presentation worker | Opaque identities and owner-thread validation; consumers retain authorization and world lookup. |
| Status snapshots and attempt capture | Presentation worker | Immutable bounded data and nested diagnostic capture; no runtime evaluation in presentation reads. |
| Snapshot edit sessions | Presentation worker | Consumer-supplied validation and resource ownership, with explicit rejected versus committed cleanup outcomes. |
| Prepared reversible changes | Coordinator | Settings-only preparation, guards and reverse rollback; no claim of arbitrary resource-transfer atomicity. |
| Wake and retry gates | Control worker | Caller-driven state and clock; no scheduler or event bus. |
| Bounded rule composition | Control worker | Explicit unavailable evidence and invalid structure; no world or recipe rules. |
| Attempt-scoped transformation pipelines | Control worker | Ordered bounded transformations with explicit owned-copy policies and reentrancy rejection. |
| Owned quantities and remainder settlement | Coordinator | Checked accepted amounts and retained remainders; sink behavior and durable storage stay consumer-owned. |
| Development test kit | Coordinator | Parity-before-timing, source-bound process checkpoints, conservation and optional image-region visibility checks. Excluded from runtime jars. |

## Validation boundaries

The checked result includes independent contract review, adverse-case tests, a fresh integrated build, exported-jar consumer execution, process checkpoints and artifact inspection. Native Cleanroom and full-pack qualification require their own evidence; standalone tests cannot substitute for those lanes.

Donor source references and any adapted source provenance are recorded with the final contracts. Signal and GregTech migration remain separate consumer work.
