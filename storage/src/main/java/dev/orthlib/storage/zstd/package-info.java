/**
 * A pure-Java zstd decoder and encoder (RFC 8878) for the region storage format's codec 2
 * (docs/region-storage-format.md, section 8). The decoder decodes one frame of the v1 profile into exactly the
 * record's raw length, with an optional standard zstd dictionary, and refuses everything else with a typed
 * {@link dev.orthlib.storage.zstd.ZstdException}. The encoder writes frames in that profile. Both work on
 * {@code byte[]} with little-endian {@link java.lang.invoke.VarHandle} views, and use no native code and no
 * {@code sun.misc.Unsafe}; the decoder also takes {@link java.lang.foreign.MemorySegment} at its API edge.
 *
 * <p>Every build decodes codec 2. A storage group writes it only when its configuration opts in
 * ({@code StorageConfig.WriteCodec.ZSTD}); codec 1 stays the default until the encoder qualifies.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.storage.zstd;
