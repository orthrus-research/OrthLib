# Documents and single-file persistence

These Java 26 core APIs add bounded original-byte loading, explicit forward
migration and required-atomic file replacement. They depend only on the JDK and
OrthLib validation values. Document grammars, schemas, registries, content,
paths and authorizations remain consumer-owned.

## Bounded loading

`DocumentLoader<T>` first reads the complete original encoding within an inclusive
raw-byte bound. It reads at most one additional probe byte to distinguish an exact
boundary from excess. A limit rejection does not invoke the decoder. A stalled
stream or device failure is an `IOException`, not a usable partial document.

`load(InputStream)` borrows and never closes the supplied stream. Its decoder
receives a private in-memory stream over the admitted original bytes, so a parser
can close that stream without closing the borrowed source. `load(Path)` owns and
closes its opened file. Neither overload changes or rewrites the source.

The decoder must validate the complete encoding, including trailing-data policy
and the exact explicit version field. It returns `Versioned<T>`. Missing fields,
wrong version types and schema violations should throw `DecodeException` with an
appropriate bounded problem and path. A missing or future version never becomes
an implicit default. The loader itself rejects versions newer than its target.

`utf8Reader(input)` supplies a reporting UTF-8 decoder. Malformed byte sequences
become a bounded `INVALID_VALUE` data rejection without retaining the raw decoder
message or exception cause. Like `InputStreamReader`, closing this helper closes
its input. It makes no BOM, document grammar or character-budget decisions.
Consumers can layer the existing `BoundedReader` and `DecodeBudget` over it to
enforce character, token, depth and schema bounds.

Default limits admit 2,097,152 original bytes, disable rejection retention and
allow at most 32 migration steps. Explicit limits may allow up to 256 steps.
Bytes, character counts, parsed-node counts and decompressed sizes are different
budgets. A consumer decoding compressed input must separately bound the
decompressor's output and parser allocations; a raw-byte cap is not that bound.

## Explicit migrations

A loader copies its migration plan. Each `Step<T>` has an explicit source and
destination version and a consumer-supplied transformation. Versions are
nonnegative; every edge advances strictly, sources are unique and destinations
cannot pass the target. At most 256 configured edges are admitted. Skipped
version numbers are permitted when explicitly declared by an edge.

After decoding, the loader checks the entire route from the source version to
the target, including its step bound, before invoking any migration. A missing
route or excess step count invokes no migration callback. Already-current values
need no transformation. There are no downgrade paths or automatic writes.

```java
var loader = new DocumentLoader<Settings>(
    new DocumentLoader.Limits(65_536, 65_536, 4),
    "my_mod:settings-json", 2,
    input -> decodeSettings(DocumentLoader.utf8Reader(input)),
    List.of(new DocumentLoader.Step<>(1, 2, old -> migrateSettings(old)))
);
DecodeResult<DocumentLoader.Loaded<Settings>> result = loader.load(configPath);
```

`Settings`, `decodeSettings` and `migrateSettings` are consumer code. The decoder
returns its exact source version and complete schema value. It and every
migration must produce immutable or exclusively owned values with no mutable
caller aliases. The library cannot infer a deep copy or undo a callback's external
effects; parsing and migration callbacks must perform no external mutations.
If old and new schemas need distinct types, a consumer-owned sealed value family
can represent those versions. Each transformation must validate the resulting
schema; the loader provides no content-specific final validator.

Success returns the current value, source and target versions and an immutable
migration path including both endpoints. Only `DecodeException` becomes a
`DecodeResult.Rejected`; no partially migrated value is returned. Other I/O
failures, programming exceptions, null callback outputs and fatal errors retain
their operational types.

## Original-byte retention

An explicit positive retention budget enables full-or-none rejected input
retention. A safely admitted complete encoding at or below that budget becomes
`RejectedData.Complete` with the consumer's format identifier and the exact
original bytes. Its arrays are owned and copied on access. This differs from the
NBT adapter's re-encoded snapshot envelope.

Oversized original input or a complete encoding larger than the retention budget
produces `Omitted(LIMIT)`. Disabled retention produces `None`. Interrupted input
remains an operational I/O failure and has no retained complete payload. A prefix
is never described as complete. Retention is in memory; external quarantine and
recovery policy remain consumer work.

## Required-atomic file replacement

`AtomicFiles.replace(target, completeEncoding, maxBytes)` is an explicit separate
write. It checks the encoded-byte bound and owns a copy before file effects. It
then creates a unique temporary sibling, writes the complete encoding, forces the
temporary file, closes it and requests an atomic move to the target. The parent
directory must already exist. No non-atomic fallback or backup is performed.

```java
byte[] encoding = encodeCurrentSettings(acceptedSettings); // Consumer schema.
AtomicFiles.Replacement replaced = AtomicFiles.replace(configPath, encoding, 65_536);
```

The encoder's own allocation budget belongs to the consumer: passing an already
allocated byte array cannot retroactively bound its production. The caller must
not concurrently mutate that array during the call. Success reports the exact
byte count. The target is replaced with the temporary file's directory entry and
metadata; existing target-specific permissions or attributes are not copied.

Filesystem providers may support atomic creation but refuse atomic replacement
of an existing target. Such refusal is reported; the helper does not broaden its
guarantee by retrying without `ATOMIC_MOVE`. The helper replaces a path entry and
preserves supplied path segments instead of lexically normalizing symlink/parent
combinations. It is not a symlink-confinement or path-authorization boundary.

`ReplacementException` is local operational evidence with the failing phase and
one of these effects:

| Effect | Meaning |
| --- | --- |
| `UNCHANGED` | Failure occurred before invoking the move, or the provider explicitly reported that atomic moves are unsupported. The helper has not replaced the target. |
| `REPLACED` | The move returned successfully. A successful `Replacement` has this effect. |
| `UNCERTAIN` | The move threw another I/O failure; the caller must inspect authoritative storage before retrying. |

Owned output closure and temporary-file deletion are attempted after failure.
They are each attempted once; cleanup failures are retained as suppressed
evidence with their own phases. A move failure is not rolled back or retried.
Unexpected runtime exceptions and fatal errors keep their types; a fatal cleanup
error takes precedence over an ordinary failure while retaining its evidence.
They do not promise application recovery or a queryable file effect.

Forcing the temporary file does not prove directory metadata synchronization or
power-loss durability. This helper is neither an ACID transaction nor a
multi-file commit, and it does not lock the target or detect concurrent writers.
Consumers must coordinate exclusive writers, own their paths and decide backup,
recovery, authorization and startup policy. External filesystem changes may
invalidate an observation that was true before this operation.

## Verification boundary

Focused tests cover byte admission and one-byte probes, stalled and interrupted
input, stream ownership, strict UTF-8, complete original retention, migration
routes and callback failures, and no-write loading. Persistence tests combine
real temporary-directory replacement with an internal filesystem seam for
write, force, close, move and cleanup failure injection, including an uncertain
move that already changed the target. These are standalone JVM/filesystem checks;
they do not qualify game saves, native loader integration or full-pack behavior.

The APIs are new OrthLib implementations. Candidate consumer seams were inspected
read-only: a guide mod's strict UTF-8 page and item-index loaders, and Riven's mapping
and persisted definition files. Neither consumer is modified or migrated here.
