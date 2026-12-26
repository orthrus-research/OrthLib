# Validation and NBT source provenance

The new `dev.orthlib.api.validation` and `dev.orthlib.minecraft.nbt` implementations
are independently authored OrthLib contracts. The API design references the
following GTCEu backport source at local integration commit
`610848c9a669c4c98fdb8d6afa7ddff33dbfa0e0`:

| Reference | Design evidence retained |
| --- | --- |
| `src/main/java/gregtech/api/recipes/conditions/ConditionPayloads.java` | Validate bounded structure before copying untrusted descriptors. |
| `src/main/java/gregtech/api/recipes/conditions/RecipeCondition.java` | Keep malformed/unknown data distinct from an empty successful value. |
| `src/main/java/gregtech/common/metatileentities/multi/multiblockpart/appeng/pattern/PatternBufferCodec.java` | Exact tag checks, explicit size limits and quantity/identity separation. |
| `src/main/java/gregtech/common/metatileentities/multi/multiblockpart/appeng/pattern/PatternBufferStorage.java` | Do not expose partially decoded resources; make rejected-data retention explicit. |

No GTCEu/AE2 ledger implementation, recipe type or ItemStack codec is copied into
these packages. The NBT adapter uses public classes from the pinned Cleanroom
0.7.12-alpha runtime, including `NBTTagLongArray.getLongArray()`; it introduces no
reflection, Mixin or access transformer.

The existing `VisualJson` and `ManifestException` remain adaptations of Signal
commit `7f3783c19aeb548cc1a1b24c11102340db93cee8`, documented in
[`signal-core-extraction.md`](../signal-core-extraction.md). This change adds
OrthLib budget enforcement and bounded diagnostics while preserving their schema
and public entry points. Existing source attribution remains applicable.

Any later copied donor implementation must retain its applicable license and
attribution; this design-reference mapping does not replace those obligations.
