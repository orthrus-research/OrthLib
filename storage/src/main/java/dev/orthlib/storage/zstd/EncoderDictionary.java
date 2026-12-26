package dev.orthlib.storage.zstd;

/**
 * A dictionary in the encoder's form: its Huffman code and FSE tables as encoding tables, which a frame may repeat,
 * and a hash-chain index of its content, which the match finder searches after the record's own positions (as zstd's
 * attached dictionaries do). Immutable once built, so one serves every encoder.
 */
final class EncoderDictionary {
    /** The hash index's table size, the same as the record's (log 2). */
    static final int HASH_LOG = 15;

    final ZstdDictionary dictionary;
    final byte[] content;
    final int contentLength;
    final HuffmanEncoder.@org.jspecify.annotations.Nullable Table huffman;
    final FseEncoder.Table literals = new FseEncoder.Table(9);
    final FseEncoder.Table offsets = new FseEncoder.Table(9);
    final FseEncoder.Table matches = new FseEncoder.Table(9);
    /** For each hash of four bytes, the last content position with it, or -1. */
    final int[] head = new int[1 << HASH_LOG];
    /** For each content position, the previous one with the same hash, or -1. */
    final int[] chain;

    EncoderDictionary(ZstdDictionary d) {
        dictionary = d;
        contentLength = d.contentLength;
        content = java.util.Arrays.copyOf(d.content, contentLength);
        HuffmanEncoder.Table h = new HuffmanEncoder.Table();
        huffman = h.fromWeights(d.huffmanWeights) ? h : null;
        int[] symbols = new int[1 << 9];
        int[] scratch = new int[256];
        build(literals, d.literalCounts, symbols, scratch);
        build(offsets, d.offsetCounts, symbols, scratch);
        build(matches, d.matchCounts, symbols, scratch);
        java.util.Arrays.fill(head, -1);
        chain = new int[contentLength];
        for (int p = 0; p + 8 <= contentLength; p++) {
            int hash = HashChainMatchFinder.hash4(LittleEndian.getInt(content, p));
            chain[p] = head[hash];
            head[hash] = p;
        }
    }

    private static void build(FseEncoder.Table t, ZstdDictionary.FseCounts c, int[] symbols, int[] scratch) {
        t.build(c.counts(), c.maxSymbol(), c.log(), symbols, scratch);
    }
}
