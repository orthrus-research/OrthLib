package dev.orthlib.storage.zstd;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;

/**
 * A standard zstd dictionary (RFC 8878, section 5): magic {@code 0xEC30A437}, dictionary id, entropy tables, then
 * content. Parsing builds its tables once. A dictionary is immutable, so one instance may serve any number of
 * decoders on any threads.
 */
public final class ZstdDictionary {
    /** The magic of a standard zstd dictionary, as a little-endian {@code int}. */
    public static final int MAGIC = 0xEC30A437;

    private final int id;
    private final int size;
    /** The content, followed by {@link ZstdDecoder#PADDING} zero bytes for wide copies. */
    final byte[] content;
    final int contentLength;
    final int[] huffman = new int[Huffman.TABLE_SIZE];
    final int huffmanBits;
    final SequenceTable literals = new SequenceTable(SequenceTable.Kind.LITERALS);
    final SequenceTable offsets = new SequenceTable(SequenceTable.Kind.OFFSETS);
    final SequenceTable matches = new SequenceTable(SequenceTable.Kind.MATCHES);
    final int repeat1;
    final int repeat2;
    final int repeat3;
    /** The Huffman weight of each byte value (0 for none), for the encoder. */
    final byte[] huffmanWeights;
    /** The normalized counts of the three sequence tables, for the encoder. */
    final FseCounts literalCounts;
    final FseCounts offsetCounts;
    final FseCounts matchCounts;
    /** The encoder's tables for this dictionary, made on first use (see {@link #encoderTables}). */
    private volatile @Nullable EncoderDictionary encoderTables;

    /** A table description as read: normalized counts (-1 for "less than 1") of symbols {@code 0..maxSymbol}. */
    record FseCounts(short[] counts, int maxSymbol, int log) {
        static FseCounts of(Fse.Description d) {
            return new FseCounts(Arrays.copyOf(d.counts, d.maxSymbol + 1), d.maxSymbol, d.accuracyLog);
        }
    }

    private ZstdDictionary(byte[] b) throws ZstdException {
        int end = b.length;
        if (end < 8) throw dictionary("dictionary is shorter than its header");
        if (LittleEndian.getInt(b, 0) != MAGIC) throw dictionary("dictionary does not start with the zstd dictionary magic");
        id = LittleEndian.getInt(b, 4);
        // A frame names its dictionary by id, and a frame without one names none, so id 0 could not be checked: a
        // frame with no dictionary id would decode against this dictionary's history.
        if (id == 0) throw dictionary("dictionary id 0 cannot be named by a frame");
        size = b.length;
        try {
            int pos = 8;
            Huffman.Scratch scratch = new Huffman.Scratch();
            int h = Huffman.readTable(b, pos, end, huffman, scratch);
            huffmanBits = h >>> 16;
            huffmanWeights = scratch.weights.clone();
            pos += h & 0xFFFF;
            Fse.Description d = new Fse.Description();
            int[] cells = new int[1 << Fse.MAX_LOG];
            int[] next = new int[256];
            pos += offsets.read(b, pos, end, d, cells, next);
            offsetCounts = FseCounts.of(d);
            pos += matches.read(b, pos, end, d, cells, next);
            matchCounts = FseCounts.of(d);
            pos += literals.read(b, pos, end, d, cells, next);
            literalCounts = FseCounts.of(d);
            if (end - pos < 12) throw dictionary("dictionary ends inside its repeat offsets");
            int contentSize = end - pos - 12;
            int r1 = LittleEndian.getInt(b, pos);
            int r2 = LittleEndian.getInt(b, pos + 4);
            int r3 = LittleEndian.getInt(b, pos + 8);
            for (int r : new int[] {r1, r2, r3}) {
                if (r == 0 || Integer.compareUnsigned(r, contentSize) > 0) {
                    throw dictionary("dictionary repeat offset " + Integer.toUnsignedString(r) + " is out of range");
                }
            }
            repeat1 = r1;
            repeat2 = r2;
            repeat3 = r3;
            contentLength = contentSize;
            content = Arrays.copyOfRange(b, pos + 12, end + ZstdDecoder.PADDING);
        } catch (ZstdException e) {
            if (e.reason() == ZstdException.Reason.DICTIONARY) throw e;
            throw dictionary("dictionary entropy tables are invalid: " + e.getMessage());
        }
    }

    private static ZstdException dictionary(String message) {
        return new ZstdException(ZstdException.Reason.DICTIONARY, message);
    }

    /**
     * Parses a standard zstd dictionary. The array is copied, so the caller may reuse it.
     *
     * @throws ZstdException with reason {@link ZstdException.Reason#DICTIONARY} if it is not a valid dictionary
     */
    public static ZstdDictionary parse(byte[] bytes) throws ZstdException {
        return new ZstdDictionary(bytes.clone());
    }

    /** The dictionary id from its header, which frames compressed with it name (unsigned). */
    public int id() {
        return id;
    }

    /** The dictionary's size in bytes, header and tables included. */
    public int size() {
        return size;
    }

    /** The size of the content that frames may reference. */
    public int contentSize() {
        return contentLength;
    }

    /**
     * The encoder's tables for this dictionary: its entropy tables in encoding form and a hash index of its content.
     * Made once, on the first frame encoded against the dictionary, and shared by every encoder after that.
     */
    EncoderDictionary encoderTables() {
        EncoderDictionary t = encoderTables;
        if (t == null) {
            // Two threads may both build it; the tables are deterministic, so either result serves.
            t = new EncoderDictionary(this);
            encoderTables = t;
        }
        return t;
    }
}
