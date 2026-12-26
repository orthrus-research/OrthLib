package dev.orthlib.storage.zstd;

/**
 * A match-finding strategy: it splits each block of a frame into sequences and literals. Strategies are
 * interchangeable; the entropy stage ({@link BlockEntropyEncoder}) codes whatever a strategy produces. A strategy keeps
 * its own tables from one frame to the next and must give the same sequences for the same window and level.
 */
interface MatchFinder {
    /** Starts a frame whose window is loaded. */
    void startFrame(EncoderWindow window);

    /**
     * Fills the store (already started for the block) with the sequences and literals of
     * {@code window.bytes[blockStart, blockEnd)}. Matches end by {@code blockEnd}, may start back as far as the
     * dictionary's first byte, and are at least four bytes long; the store's repeat offsets are the decoder's.
     */
    void parse(EncoderWindow window, int blockStart, int blockEnd, SequenceStore store);

    /** Ends the frame. */
    void endFrame(EncoderWindow window);
}
