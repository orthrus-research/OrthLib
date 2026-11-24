# Bounded decoding

`dev.orthlib.api.validation` provides JDK-only limits, accounting, diagnostic paths
and complete-value/rejection results. It performs no loading, registration or
resource mutation. `DecodeBudget` belongs to one synchronous operation; it is
not thread-safe or a reservation system.

All character limits count UTF-16 code units. `DecodePath` renders at most 512
characters and `DecodeProblem` retains at most 256 message characters. Diagnostic
paths are displays, not identifiers: long or control-containing keys may render
ambiguously. Schema messages should be trusted descriptions, not payload dumps.

`DecodeResult.Success<T>` contains the complete schema result. A
`DecodeResult.Rejected<T>` contains a problem and explicit rejected-data retention
state, with no partial usable value. Arbitrary `T` ownership is the schema
author's contract. `RejectedData.Complete` owns its byte array and copies it on
access. It represents a complete encoding, never a truncated prefix.

## Presentation manifests

`VisualJson` preserves its format-one schema, duplicate-key checks, exact numeric
fields, Gson `LEGACY_STRICT` grammar, source-path diagnostics and borrowed Reader
ownership. Its default limits are now:

| Resource | Inclusive limit |
| --- | ---: |
| Source UTF-16 units, including whitespace | 1,048,576 |
| Depth, with root at zero | 64 |
| Value nodes | 65,536 |
| Raw string/key contents, excluding enclosing quotes | 16,384 |
| Numeric token source units | 128 |

These source/token limits are additional admission constraints. Escape spellings
count in full: `\u0041` costs six source units, while a raw surrogate pair costs
two. A streaming length guard checks incoming characters before Gson receives
them, so a giant token cannot first become an unbounded String or BigDecimal.
Gson remains the grammar authority. The guard allocates no token buffers.

Manifest error text is bounded. Error causes preserve the file-not-found and
end-of-input categories through fresh exceptions; other causes retain only a
bounded exception class name. No raw message or cause chain is retained, so
logging the error cannot reproduce an attacker-controlled payload message.

`BoundedReader` does not need mark/reset. It bounds bulk reads and skips; at an
exact source limit it may probe one further character to distinguish EOF from
excess, without returning that character. Closing the wrapper closes its source;
`VisualJson` does not close the wrapper or the caller's Reader.

## Common NBT adapter

`dev.orthlib.minecraft.nbt` uses inherited public NBT APIs and has no client,
registry, GTCEu, AE2 or MUI dependency. It validates **already-materialized** trees;
it does not bound the earlier wire parsing, decompression or allocation step.
The caller must own the source thread and exclude concurrent mutation.

```java
DecodeResult<Integer> result = NbtDecoder.decodeVersioned(
    input, NbtLimits.DEFAULT, "version",
    Map.of(1, root -> root.field("amount").intValue())
);
```

`NbtDecoder` checks exact native implementations, depth, node occurrences, total
key/string characters, per-string length, array elements and encoded bytes before
copying. It rejects cycles, embedded END values and unknown tag subclasses.
Repeated acyclic references count at every occurrence. Depth configuration is
capped at 256. Encoded size uses NBT's modified-UTF rules, including its 65,535-byte
string boundary, and accounts for all three array widths without narrowing sums.

The resulting `NbtNode` owns a private snapshot. Typed getters do not use native
numeric coercion: an INT cannot satisfy a BYTE field, and a boolean must be a BYTE
containing zero or one. Field/index paths distinguish missing values, wrong types
and unsupported versions. Arrays and raw tags are copied on access; child views
expose no mutable backing tags. Version dispatch requires an exact INT and uses a
copied version map. Missing or future versions never become default/empty data.

Only explicit `DecodeException` schema rejections become rejected results.
Programming errors, null schema results and JVM Errors propagate. A schema's
arbitrary output must establish its own immutable or exclusively owned contract.

`NbtLimits.DEFAULT` permits 64 levels, 65,536 values, 1,048,576 total UTF-16 key/string
units, 16,384 units per key/string, 262,144 array elements, and 2,097,152 encoded
bytes. The encoded-byte budget includes an uncompressed named-root compound
containing the value under the key `value`.

## Rejected-data retention

Retention is disabled by default. A positive `NbtLimits.maxRetainedBytes` enables
full-or-none retention after safe tree validation. The format is
`orthlib:nbt-envelope-v1`: ordinary uncompressed NBT with an empty root name and a
compound containing the rejected value at `value`. It is a complete encoding of
the owned snapshot, not a claim to preserve an earlier input stream's byte order.

A bounded writer returns either complete owned bytes or an explicit omission
reason. Structural/size rejection before copying omits retention; it does not
make an unbounded quarantine copy. Consumers requiring lossless oversized
quarantine need separately bounded external storage and recovery policy.

There is deliberately no ItemStack/FluidStack or identity/quantity schema here.
Registry lookup, identity normalization, amount ranges, migration defaults and
material ownership belong to the consuming adapter or mod.

## Verification boundary

Current compilation and runtime requirements are the set's platform (Java 26), which the
build and the verification harness read. The [implementation handoff](master-plan-2-completion.md)
links current aggregate regression evidence; older results below retain their
original toolchain and artifact identities.

The historical Java 25 build (`--no-build-cache :core:cleanTest cleanTest build`) passed
36 core tests and 27 root tests, with no failures or skips. The 24 new tests cover
exact boundaries, virtual oversized Readers, escaped and chunked JSON, exact NBT
types, cycles, all array widths, modified-UTF sizes, version dispatch, defensive
copying and full-or-none retention. Empty-list type checks use bytes accepted by
the inherited NBT parser, including legal typed-empty lists. No Minecraft process
was launched; these data-layer results do not establish full-pack compatibility.
