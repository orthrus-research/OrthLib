package dev.orthlib.storage.zstd;

/**
 * The output of match finding for one block, and the input of entropy coding: the block's literals, and its
 * sequences (literal length, match length, offset value). It also holds the three repeat offsets as the decoder will
 * hold them, and turns each match's offset into its offset value (RFC 8878, section 3.1.1.5): a repeat code when the
 * offset is a repeat offset, with the shift that a literal length of 0 brings, or the offset plus 3.
 */
final class SequenceStore {
    final byte[] literals;
    int literalCount;
    final int[] literalLengths;
    final int[] matchLengths;
    final int[] offsetValues;
    int count;
    int rep1;
    int rep2;
    int rep3;

    /** A store for blocks of at most {@code blockMax} bytes with matches of at least {@code minMatch}. */
    SequenceStore(int blockMax, int minMatch) {
        literals = new byte[blockMax + EncoderWindow.SLACK];
        int max = blockMax / minMatch + 1;
        literalLengths = new int[max];
        matchLengths = new int[max];
        offsetValues = new int[max];
    }

    /** Starts a frame's repeat offsets: the dictionary's, or 1, 4 and 8. */
    void startFrame(EncoderWindow w) {
        EncoderDictionary d = w.dictionary;
        if (d == null) {
            rep1 = 1;
            rep2 = 4;
            rep3 = 8;
        } else {
            rep1 = d.dictionary.repeat1;
            rep2 = d.dictionary.repeat2;
            rep3 = d.dictionary.repeat3;
        }
    }

    void startBlock() {
        literalCount = 0;
        count = 0;
    }

    /** Adds literals that no sequence follows (the end of a block). */
    void addLiterals(byte[] src, int from, int length) {
        System.arraycopy(src, from, literals, literalCount, length);
        literalCount += length;
    }

    /**
     * Adds a sequence: {@code literalLength} literals from {@code src[from]}, then a match of {@code matchLength} bytes
     * at distance {@code offset}. Updates the repeat offsets as the decoder will.
     */
    void add(byte[] src, int from, int literalLength, int offset, int matchLength) {
        System.arraycopy(src, from, literals, literalCount, literalLength);
        literalCount += literalLength;
        int value;
        if (literalLength > 0) {
            if (offset == rep1) {
                value = 1;
            } else if (offset == rep2) {
                value = 2;
                rep2 = rep1;
                rep1 = offset;
            } else if (offset == rep3) {
                value = 3;
                rep3 = rep2;
                rep2 = rep1;
                rep1 = offset;
            } else {
                value = offset + 3;
                rep3 = rep2;
                rep2 = rep1;
                rep1 = offset;
            }
        } else if (offset == rep2) {
            value = 1;
            rep2 = rep1;
            rep1 = offset;
        } else if (offset == rep3) {
            value = 2;
            rep3 = rep2;
            rep2 = rep1;
            rep1 = offset;
        } else if (offset == rep1 - 1) {
            value = 3;
            rep3 = rep2;
            rep2 = rep1;
            rep1 = offset;
        } else {
            value = offset + 3;
            rep3 = rep2;
            rep2 = rep1;
            rep1 = offset;
        }
        int n = count++;
        literalLengths[n] = literalLength;
        matchLengths[n] = matchLength;
        offsetValues[n] = value;
    }
}
