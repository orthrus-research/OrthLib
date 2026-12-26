package dev.orthlib.storage.zstd;

import dev.orthlib.storage.zstd.ZstdException.Reason;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Decodes one zstd frame of the region storage format's codec 2 profile (docs/region-storage-format.md, section 8),
 * following RFC 8878.
 *
 * <p>The caller passes the limits: the record's raw length, which the frame's content size must equal and the output
 * may never pass, and the root's maximum raw bytes, which bounds the raw length and the window of a frame that is not
 * single-segment. The decoder accepts raw, RLE and compressed blocks, every literals and sequences mode, and standard
 * dictionaries. It refuses a content checksum, a missing content size, a dictionary id other than the given
 * dictionary's (no dictionary means no id), skippable frames and any byte after the frame.
 *
 * <p>A decoder allocates its fixed workspace (about 150 KiB) once, and a decode allocates nothing more except the
 * output array of {@link #decode(byte[], int, int, int, ZstdDictionary, int)} and, at the {@link MemorySegment} edge,
 * a staging copy for native segments. A decoder is not thread-safe: use one per thread. Dictionaries may be shared.
 */
public final class ZstdDecoder {
    /** The zstd frame magic, as a little-endian {@code int}. */
    public static final int MAGIC = 0xFD2FB528;

    private static final int BLOCK_MAX = 128 * 1024;
    /** Room for wide copies: the literals buffer and dictionary content end with this many spare bytes. */
    static final int PADDING = 32;
    private static final byte[] NO_CONTENT = new byte[0];

    private final byte[] literals = new byte[BLOCK_MAX + PADDING];
    private final int[] huffmanWork = new int[Huffman.TABLE_SIZE];
    private final Huffman.Scratch huffmanScratch = new Huffman.Scratch();
    private final SequenceTable literalsWork = new SequenceTable(SequenceTable.Kind.LITERALS);
    private final SequenceTable offsetsWork = new SequenceTable(SequenceTable.Kind.OFFSETS);
    private final SequenceTable matchesWork = new SequenceTable(SequenceTable.Kind.MATCHES);
    private final Fse.Description description = new Fse.Description();
    private final int[] fseCells = new int[1 << Fse.MAX_LOG];
    private final int[] symbolNext = new int[256];
    private final BackwardBits bits = new BackwardBits();
    private byte[] stagingIn = NO_CONTENT;
    private byte[] stagingOut = NO_CONTENT;

    // The frame being decoded.
    private int blockMax;
    private byte[] dict = NO_CONTENT;
    private int dictContentLength;
    private int @Nullable [] huffman;
    private int huffmanBits;
    private @Nullable SequenceTable literalsTable;
    private @Nullable SequenceTable offsetsTable;
    private @Nullable SequenceTable matchesTable;
    private long repeat1;
    private long repeat2;
    private long repeat3;

    // The literals of the block being decoded: litArray[litPos, litEnd).
    private byte[] litArray = NO_CONTENT;
    private int litPos;
    private int litEnd;

    /** Makes a decoder with its workspace. */
    public ZstdDecoder() {
    }

    /**
     * Decodes the frame at {@code src[srcOffset, srcOffset + srcLength)} into {@code dst[dstOffset, dstOffset +
     * rawLength)}. The two ranges must not overlap.
     *
     * @param rawLength the record's raw length: the frame's content size must equal it
     * @param dictionary the record's dictionary, or null for none
     * @param maxRawBytes the root's maximum raw bytes: it bounds {@code rawLength} and the window of a frame that is
     *     not single-segment
     * @return {@code rawLength}
     * @throws ZstdException if the frame is not one this decoder accepts
     */
    public int decode(byte[] src, int srcOffset, int srcLength, byte[] dst, int dstOffset, int rawLength,
            @Nullable ZstdDictionary dictionary, int maxRawBytes) throws ZstdException {
        Objects.checkFromIndexSize(srcOffset, srcLength, src.length);
        Objects.checkFromIndexSize(dstOffset, rawLength, dst.length);
        int ip = header(src, srcOffset, srcOffset + srcLength, rawLength, dictionary, maxRawBytes);
        blocks(src, ip, srcOffset + srcLength, dst, dstOffset, dstOffset + rawLength);
        return rawLength;
    }

    /**
     * Decodes the frame at {@code src[srcOffset, srcOffset + srcLength)} into a new array of {@code rawLength} bytes,
     * allocated only once the frame header has passed its checks. Parameters as in {@link #decode(byte[], int, int,
     * byte[], int, int, ZstdDictionary, int)}.
     */
    public byte[] decode(byte[] src, int srcOffset, int srcLength, int rawLength, @Nullable ZstdDictionary dictionary,
            int maxRawBytes) throws ZstdException {
        Objects.checkFromIndexSize(srcOffset, srcLength, src.length);
        if (rawLength < 0) throw new IllegalArgumentException("negative raw length " + rawLength);
        int ip = header(src, srcOffset, srcOffset + srcLength, rawLength, dictionary, maxRawBytes);
        byte[] dst = new byte[rawLength];
        blocks(src, ip, srcOffset + srcLength, dst, 0, rawLength);
        return dst;
    }

    /**
     * Decodes the frame that fills {@code src} into {@code dst}, whose size is the raw length. Heap segments over
     * {@code byte[]} are used in place; other segments go through a staging array that the decoder keeps.
     * Parameters as in {@link #decode(byte[], int, int, byte[], int, int, ZstdDictionary, int)}.
     */
    public void decode(MemorySegment src, MemorySegment dst, @Nullable ZstdDictionary dictionary, int maxRawBytes)
            throws ZstdException {
        if (dst.isReadOnly()) throw new IllegalArgumentException("the output segment is read-only");
        if (src.byteSize() > Integer.MAX_VALUE || dst.byteSize() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("segments over 2 GiB are not supported");
        }
        int srcLength = (int) src.byteSize();
        int rawLength = (int) dst.byteSize();
        if (rawLength > maxRawBytes) throw new ZstdException(Reason.SIZE, "raw length " + rawLength + " is over the limit " + maxRawBytes);
        byte[] in;
        int inOffset;
        if (src.heapBase().orElse(null) instanceof byte[] array) {
            in = array;
            inOffset = (int) src.address();
        } else {
            if (stagingIn.length < srcLength) stagingIn = new byte[srcLength];
            MemorySegment.copy(src, ValueLayout.JAVA_BYTE, 0, stagingIn, 0, srcLength);
            in = stagingIn;
            inOffset = 0;
        }
        if (dst.heapBase().orElse(null) instanceof byte[] array) {
            decode(in, inOffset, srcLength, array, (int) dst.address(), rawLength, dictionary, maxRawBytes);
        } else {
            if (stagingOut.length < rawLength) stagingOut = new byte[rawLength];
            decode(in, inOffset, srcLength, stagingOut, 0, rawLength, dictionary, maxRawBytes);
            MemorySegment.copy(stagingOut, 0, dst, ValueLayout.JAVA_BYTE, 0, rawLength);
        }
    }

    // Frame header (RFC 8878, section 3.1.1.1) and the v1 profile checks. Returns the position of the first block.
    private int header(byte[] src, int ip, int end, int rawLength, @Nullable ZstdDictionary dictionary,
            int maxRawBytes) throws ZstdException {
        if (maxRawBytes < 0) throw new IllegalArgumentException("negative limit " + maxRawBytes);
        if (rawLength > maxRawBytes) {
            throw new ZstdException(Reason.SIZE, "raw length " + rawLength + " is over the limit " + maxRawBytes);
        }
        if (end - ip < 4) throw ZstdException.truncated("input is shorter than a frame magic");
        int magic = LittleEndian.getInt(src, ip);
        if (magic != MAGIC) {
            if ((magic & 0xFFFFFFF0) == 0x184D2A50) throw new ZstdException(Reason.PROFILE, "skippable frame");
            throw new ZstdException(Reason.BAD_MAGIC, "not a zstd frame");
        }
        ip += 4;
        if (ip >= end) throw ZstdException.truncated("frame header is truncated");
        int descriptor = src[ip++] & 0xFF;
        int contentSizeFlag = descriptor >>> 6;
        boolean singleSegment = (descriptor & 0x20) != 0;
        if ((descriptor & 0x08) != 0) throw ZstdException.corrupt("frame header reserved bit is set");
        if ((descriptor & 0x04) != 0) throw new ZstdException(Reason.PROFILE, "frame has a content checksum");
        int dictionaryIdFlag = descriptor & 3;
        int dictionaryIdSize = dictionaryIdFlag == 3 ? 4 : dictionaryIdFlag;
        int contentSizeSize = contentSizeFlag == 0 ? (singleSegment ? 1 : 0) : 1 << contentSizeFlag;
        if (end - ip < (singleSegment ? 0 : 1) + dictionaryIdSize + contentSizeSize) {
            throw ZstdException.truncated("frame header is truncated");
        }
        long window = 0;
        if (!singleSegment) {
            int w = src[ip++] & 0xFF;
            long base = 1L << (10 + (w >>> 3));
            window = base + (base >>> 3) * (w & 7);
        }
        long dictionaryId = switch (dictionaryIdSize) {
            case 1 -> src[ip] & 0xFF;
            case 2 -> LittleEndian.getShort(src, ip);
            case 4 -> LittleEndian.getInt(src, ip) & 0xFFFFFFFFL;
            default -> 0;
        };
        ip += dictionaryIdSize;
        long contentSize = switch (contentSizeSize) {
            case 1 -> src[ip] & 0xFF;
            case 2 -> LittleEndian.getShort(src, ip) + 256L;
            case 4 -> LittleEndian.getInt(src, ip) & 0xFFFFFFFFL;
            case 8 -> LittleEndian.getLong(src, ip);
            default -> -1;
        };
        ip += contentSizeSize;
        if (contentSizeSize == 0) throw new ZstdException(Reason.PROFILE, "frame has no content size");
        if (contentSize != rawLength) {
            throw new ZstdException(Reason.SIZE, "frame content size " + Long.toUnsignedString(contentSize)
                + " differs from the raw length " + rawLength);
        }
        if (singleSegment) {
            window = contentSize;
        } else if (window > maxRawBytes) {
            throw new ZstdException(Reason.PROFILE, "frame window " + window + " is over the limit " + maxRawBytes);
        }
        long expectedId = dictionary == null ? 0 : dictionary.id() & 0xFFFFFFFFL;
        if (dictionaryId != expectedId) {
            throw new ZstdException(Reason.DICTIONARY, dictionary == null
                ? "frame names dictionary " + dictionaryId + " but none was given"
                : "frame names dictionary " + dictionaryId + ", not " + expectedId);
        }
        blockMax = (int) Math.min(window, BLOCK_MAX);
        if (dictionary == null) {
            dict = NO_CONTENT;
            huffman = null;
            literalsTable = null;
            offsetsTable = null;
            matchesTable = null;
            repeat1 = 1;
            repeat2 = 4;
            repeat3 = 8;
        } else {
            dict = dictionary.content;
            dictContentLength = dictionary.contentLength;
            huffman = dictionary.huffman;
            huffmanBits = dictionary.huffmanBits;
            literalsTable = dictionary.literals;
            offsetsTable = dictionary.offsets;
            matchesTable = dictionary.matches;
            repeat1 = dictionary.repeat1;
            repeat2 = dictionary.repeat2;
            repeat3 = dictionary.repeat3;
        }
        return ip;
    }

    // Blocks (RFC 8878, section 3.1.1.2), up to the last one, which must end the input.
    private void blocks(byte[] src, int ip, int end, byte[] dst, int outStart, int outEnd) throws ZstdException {
        int op = outStart;
        while (true) {
            if (end - ip < 3) throw ZstdException.truncated("block header is truncated");
            int header = LittleEndian.get24(src, ip);
            ip += 3;
            int size = header >>> 3;
            int type = (header >>> 1) & 3;
            if (type == 3) throw ZstdException.corrupt("reserved block type");
            if (size > blockMax) throw ZstdException.corrupt("block size " + size + " is over the maximum " + blockMax);
            switch (type) {
                case 0 -> {
                    if (end - ip < size) throw ZstdException.truncated("raw block is truncated");
                    if (outEnd - op < size) throw pastRawLength();
                    System.arraycopy(src, ip, dst, op, size);
                    ip += size;
                    op += size;
                }
                case 1 -> {
                    if (ip >= end) throw ZstdException.truncated("RLE block is truncated");
                    if (outEnd - op < size) throw pastRawLength();
                    Arrays.fill(dst, op, op + size, src[ip]);
                    ip += 1;
                    op += size;
                }
                default -> {
                    if (end - ip < size) throw ZstdException.truncated("compressed block is truncated");
                    int blockStart = op;
                    int sequences = literalsSection(src, ip, ip + size, outEnd - op);
                    op = sequencesSection(src, sequences, ip + size, dst, outStart, op, outEnd);
                    if (op - blockStart > blockMax) throw ZstdException.corrupt("block decodes past its maximum size");
                    ip += size;
                }
            }
            if ((header & 1) != 0) break;
        }
        if (ip != end) throw new ZstdException(Reason.PROFILE, "bytes after the frame");
        if (op != outEnd) throw new ZstdException(Reason.SIZE, "frame decodes to fewer bytes than its content size");
    }

    private static ZstdException pastRawLength() {
        return new ZstdException(Reason.SIZE, "output would pass the raw length");
    }

    // Literals section (RFC 8878, section 3.1.1.3.1). Sets litArray/litPos/litEnd; returns the sequences' position.
    private int literalsSection(byte[] src, int ip, int end, int outRoom) throws ZstdException {
        if (ip >= end) throw ZstdException.truncated("literals section is missing");
        int b0 = src[ip] & 0xFF;
        int type = b0 & 3;
        int format = (b0 >>> 2) & 3;
        if (type < 2) {
            int headerSize;
            int size;
            switch (format) {
                case 1 -> {
                    headerSize = 2;
                    if (end - ip < 2) throw ZstdException.truncated("literals header is truncated");
                    size = (b0 >>> 4) | (src[ip + 1] & 0xFF) << 4;
                }
                case 3 -> {
                    headerSize = 3;
                    if (end - ip < 3) throw ZstdException.truncated("literals header is truncated");
                    size = (b0 >>> 4) | (src[ip + 1] & 0xFF) << 4 | (src[ip + 2] & 0xFF) << 12;
                }
                default -> {
                    headerSize = 1;
                    size = b0 >>> 3;
                }
            }
            if (size > blockMax) throw ZstdException.corrupt("literals size " + size + " is over the block maximum");
            ip += headerSize;
            if (type == 0) {
                if (end - ip < size) throw ZstdException.truncated("raw literals are truncated");
                litArray = src;
                litPos = ip;
                litEnd = ip + size;
                return ip + size;
            }
            if (ip >= end) throw ZstdException.truncated("RLE literals are truncated");
            if (size > outRoom) throw pastRawLength();
            Arrays.fill(literals, 0, size, src[ip]);
            litArray = literals;
            litPos = 0;
            litEnd = size;
            return ip + 1;
        }
        int headerSize = format < 2 ? 3 : format + 2;
        int fieldBits = format < 2 ? 10 : format == 2 ? 14 : 18;
        if (end - ip < headerSize) throw ZstdException.truncated("literals header is truncated");
        long h = 0;
        for (int k = 0; k < headerSize; k++) h |= (src[ip + k] & 0xFFL) << (8 * k);
        int mask = (1 << fieldBits) - 1;
        int size = (int) (h >>> 4) & mask;
        int compressedSize = (int) (h >>> (4 + fieldBits)) & mask;
        boolean fourStreams = format != 0;
        if (size > blockMax) throw ZstdException.corrupt("literals size " + size + " is over the block maximum");
        if (fourStreams && size < 6) throw ZstdException.corrupt("too few literals for four streams");
        if (size > outRoom) throw pastRawLength();
        ip += headerSize;
        if (end - ip < compressedSize) throw ZstdException.truncated("compressed literals are truncated");
        int streamsEnd = ip + compressedSize;
        if (type == 2) {
            int t = Huffman.readTable(src, ip, streamsEnd, huffmanWork, huffmanScratch);
            huffman = huffmanWork;
            huffmanBits = t >>> 16;
            ip += t & 0xFFFF;
        } else if (huffman == null) {
            throw ZstdException.corrupt("treeless literals with no previous Huffman table");
        }
        int[] table = huffman;
        int maxBits = huffmanBits;
        if (!fourStreams) {
            Huffman.decodeStream(table, maxBits, src, ip, streamsEnd, literals, 0, size, bits);
        } else {
            if (streamsEnd - ip < 10) throw ZstdException.corrupt("four-stream literals are too short");
            int s1 = LittleEndian.getShort(src, ip);
            int s2 = LittleEndian.getShort(src, ip + 2);
            int s3 = LittleEndian.getShort(src, ip + 4);
            int p1 = ip + 6;
            int p2 = p1 + s1;
            int p3 = p2 + s2;
            int p4 = p3 + s3;
            if (p4 >= streamsEnd) throw ZstdException.corrupt("literal stream sizes pass the literals section");
            Huffman.decodeFour(table, maxBits, src, p1, p2, p3, p4, streamsEnd, literals, (size + 3) / 4, size, bits);
        }
        litArray = literals;
        litPos = 0;
        litEnd = size;
        return streamsEnd;
    }

    // Sequences section (RFC 8878, sections 3.1.1.3.2 and 3.1.1.4), executed as it is decoded. Returns the new op.
    private int sequencesSection(byte[] src, int ip, int end, byte[] dst, int outStart, int op, int outEnd)
            throws ZstdException {
        if (ip >= end) throw ZstdException.truncated("sequences section is missing");
        int count = src[ip++] & 0xFF;
        if (count >= 128) {
            if (count == 255) {
                if (end - ip < 2) throw ZstdException.truncated("sequence count is truncated");
                count = LittleEndian.getShort(src, ip) + 0x7F00;
                ip += 2;
            } else {
                if (ip >= end) throw ZstdException.truncated("sequence count is truncated");
                count = ((count - 128) << 8) + (src[ip++] & 0xFF);
            }
        }
        if (count == 0) {
            if (ip != end) throw ZstdException.corrupt("bytes after an empty sequences section");
            return lastLiterals(dst, op, outEnd);
        }
        if (ip >= end) throw ZstdException.truncated("sequence modes are missing");
        int modes = src[ip++] & 0xFF;
        if ((modes & 3) != 0) throw ZstdException.corrupt("sequence modes reserved bits are set");
        ip = table(SequenceTable.Kind.LITERALS, modes >>> 6, src, ip, end);
        ip = table(SequenceTable.Kind.OFFSETS, (modes >>> 4) & 3, src, ip, end);
        ip = table(SequenceTable.Kind.MATCHES, (modes >>> 2) & 3, src, ip, end);
        SequenceTable ll = Objects.requireNonNull(literalsTable);
        SequenceTable of = Objects.requireNonNull(offsetsTable);
        SequenceTable ml = Objects.requireNonNull(matchesTable);

        BackwardBits br = bits;
        if (!br.init(src, ip, end)) throw ZstdException.corrupt("sequence bitstream is invalid");
        // The bitstream's state lives in locals in this loop (BackwardBits holds it outside): bits is the container
        // of the eight bytes at ptr, consumed the number of its top bits already read.
        final int start = ip;
        long bits = br.bits;
        int consumed = br.consumed;
        int ptr = br.ptr;
        int llState = (int) (((bits << consumed) >>> 1) >>> (63 - ll.log));
        consumed += ll.log;
        int ofState = (int) (((bits << consumed) >>> 1) >>> (63 - of.log));
        consumed += of.log;
        int mlState = (int) (((bits << consumed) >>> 1) >>> (63 - ml.log));
        consumed += ml.log;

        int[] llCells = ll.cells;
        int[] llBase = ll.base;
        int[] ofCells = of.cells;
        int[] mlCells = ml.cells;
        int[] mlBase = ml.base;
        byte[] lits = litArray;
        int litPosition = litPos;
        int literalsEnd = litEnd;
        int litLimit = lits.length - PADDING;
        byte[] dictionary = dict;
        int dictLength = dictLength();
        long r1 = repeat1;
        long r2 = repeat2;
        long r3 = repeat3;
        for (int left = count; left > 0; left--) {
            // Reload: afterwards at least 57 bits can be read, unless the stream's start is near. A stream shorter than
            // eight bytes starts with ptr at its start and is never reloaded.
            if (ptr != start && consumed <= 64) {
                if (ptr >= start + 8) {
                    ptr -= consumed >>> 3;
                    consumed &= 7;
                } else if (ptr != start) {
                    int n = Math.min(consumed >>> 3, ptr - start);
                    ptr -= n;
                    consumed -= n << 3;
                }
                bits = LittleEndian.getLong(src, ptr);
            }
            int llc = llCells[llState];
            int ofc = ofCells[ofState];
            int mlc = mlCells[mlState];
            int ofCode = ofc >>> 24;
            int mlBits = mlc >>> 24;
            int llBits = llc >>> 24;
            int litLength = llBase[llState];
            int matchLength = mlBase[mlState];
            long offset;
            if (ofCode > 1) {
                offset = (1L << ofCode) + ((((bits << consumed) >>> 1) >>> (63 - ofCode))) - 3;
                consumed += ofCode;
                r3 = r2;
                r2 = r1;
                r1 = offset;
            } else {
                int index = ofCode + (litLength == 0 ? 1 : 0);
                if (ofCode != 0) {
                    index += (int) ((bits << consumed) >>> 63);
                    consumed++;
                }
                // index: 0 = repeat 1, 1 = repeat 2, 2 = repeat 3, 3 = repeat 1 minus one.
                if (index == 0) {
                    offset = r1;
                } else if (index == 1) {
                    offset = r2;
                    r2 = r1;
                    r1 = offset;
                } else {
                    if (index == 2) {
                        offset = r3;
                    } else {
                        offset = r1 - 1;
                        if (offset == 0) throw ZstdException.corrupt("repeat offset is zero");
                    }
                    r3 = r2;
                    r2 = r1;
                    r1 = offset;
                }
            }
            if (ofCode + mlBits + llBits > 31) {
                // Rare: long offsets with long lengths. Reload before the lengths and again before the states.
                if (ptr != start && consumed <= 64) {
                    if (ptr >= start + 8) {
                        ptr -= consumed >>> 3;
                        consumed &= 7;
                    } else if (ptr != start) {
                        int n = Math.min(consumed >>> 3, ptr - start);
                        ptr -= n;
                        consumed -= n << 3;
                    }
                    bits = LittleEndian.getLong(src, ptr);
                }
                matchLength += (int) (((bits << consumed) >>> 1) >>> (63 - mlBits));
                consumed += mlBits;
                litLength += (int) (((bits << consumed) >>> 1) >>> (63 - llBits));
                consumed += llBits;
                if (ptr != start && consumed <= 64) {
                    if (ptr >= start + 8) {
                        ptr -= consumed >>> 3;
                        consumed &= 7;
                    } else if (ptr != start) {
                        int n = Math.min(consumed >>> 3, ptr - start);
                        ptr -= n;
                        consumed -= n << 3;
                    }
                    bits = LittleEndian.getLong(src, ptr);
                }
            } else {
                matchLength += (int) (((bits << consumed) >>> 1) >>> (63 - mlBits));
                consumed += mlBits;
                litLength += (int) (((bits << consumed) >>> 1) >>> (63 - llBits));
                consumed += llBits;
            }
            if (left > 1) {
                int nb = (llc >>> 16) & 0xFF;
                llState = (llc & 0xFFFF) + (int) (((bits << consumed) >>> 1) >>> (63 - nb));
                consumed += nb;
                nb = (mlc >>> 16) & 0xFF;
                mlState = (mlc & 0xFFFF) + (int) (((bits << consumed) >>> 1) >>> (63 - nb));
                consumed += nb;
                nb = (ofc >>> 16) & 0xFF;
                ofState = (ofc & 0xFFFF) + (int) (((bits << consumed) >>> 1) >>> (63 - nb));
                consumed += nb;
            }

            // Execute: the literals, then the match.
            if (litLength > literalsEnd - litPosition) throw ZstdException.corrupt("sequence uses more literals than the block has");
            int sequenceEnd = op + litLength + matchLength;
            if (litLength + matchLength > outEnd - op) throw pastRawLength();
            if (sequenceEnd <= outEnd - PADDING && litPosition + litLength <= litLimit) {
                wideCopy(lits, litPosition, dst, op, litLength);
            } else {
                System.arraycopy(lits, litPosition, dst, op, litLength);
            }
            litPosition += litLength;
            op += litLength;
            long history = op - outStart;
            if (offset > history + dictLength) throw ZstdException.corrupt("offset " + offset + " is before the start of the content");
            int distance = (int) offset;
            if (distance <= history) {
                copyMatch(dst, op - distance, op, matchLength, outEnd);
            } else {
                int back = distance - (int) history;
                int n = Math.min(back, matchLength);
                if (sequenceEnd <= outEnd - PADDING) wideCopy(dictionary, dictLength - back, dst, op, n);
                else System.arraycopy(dictionary, dictLength - back, dst, op, n);
                if (matchLength > n) copyMatch(dst, outStart, op + n, matchLength - n, outEnd);
            }
            op = sequenceEnd;
        }
        br.bits = bits;
        br.consumed = consumed;
        br.ptr = ptr;
        if (!br.complete()) throw ZstdException.corrupt("sequence bitstream does not end with its last sequence");
        repeat1 = r1;
        repeat2 = r2;
        repeat3 = r3;
        litPos = litPosition;
        return lastLiterals(dst, op, outEnd);
    }

    private int dictLength() {
        return dict == NO_CONTENT ? 0 : dictContentLength;
    }

    private int lastLiterals(byte[] dst, int op, int outEnd) throws ZstdException {
        int n = litEnd - litPos;
        if (n > outEnd - op) throw pastRawLength();
        System.arraycopy(litArray, litPos, dst, op, n);
        litPos = litEnd;
        return op + n;
    }

    /**
     * Copies {@code length} bytes from {@code src} to {@code dst} (different arrays, or ranges far enough apart) in
     * steps of sixteen, so it may write up to {@link #PADDING} - 1 bytes past the end and read as far past the
     * source's. The caller ensures that both arrays have that room.
     */
    private static void wideCopy(byte[] src, int from, byte[] dst, int to, int length) {
        LittleEndian.putLong(dst, to, LittleEndian.getLong(src, from));
        LittleEndian.putLong(dst, to + 8, LittleEndian.getLong(src, from + 8));
        if (length > 16) {
            if (length > 256) {
                System.arraycopy(src, from + 16, dst, to + 16, length - 16);
                return;
            }
            int end = to + length;
            from += 16;
            to += 16;
            do {
                LittleEndian.putLong(dst, to, LittleEndian.getLong(src, from));
                LittleEndian.putLong(dst, to + 8, LittleEndian.getLong(src, from + 8));
                from += 16;
                to += 16;
            } while (to < end);
        }
    }

    // For a match distance d below 8: after the first eight bytes, copy from d * ceil(8 / d) back, which repeats the
    // same pattern at a distance of at least eight.
    private static final int[] SHORT_STEP = {0, 8, 8, 9, 8, 10, 12, 14};

    /**
     * Copies a match of {@code length} bytes from {@code from} to {@code to} in {@code a}, each byte after the one
     * before it (the ranges may overlap). Writes nothing at or past {@code limit}, but may write up to
     * {@link #PADDING} bytes past the match when the room is there.
     */
    private static void copyMatch(byte[] a, int from, int to, int length, int limit) {
        int distance = to - from;
        int end = to + length;
        if (end > limit - PADDING) {
            if (distance >= length) {
                System.arraycopy(a, from, a, to, length);
                return;
            }
            // Near the end of the output: the bulk in wide steps (they stop short of the limit), the tail by bytes.
            int bulk = limit - PADDING - to;
            if (bulk > 0) {
                copyMatch(a, from, to, bulk, limit);
                from += bulk;
                to += bulk;
            }
            while (to < end) a[to++] = a[from++];
            return;
        }
        if (distance == 1) {
            // A run of one byte: write it eight at a time.
            long v = (a[from] & 0xFFL) * 0x0101010101010101L;
            do {
                LittleEndian.putLong(a, to, v);
                LittleEndian.putLong(a, to + 8, v);
                to += 16;
            } while (to < end);
            return;
        }
        if (distance < length && length > 64) {
            // A long repeat of the last `distance` bytes. The bytes from `from` on repeat with that period, so a
            // whole number of periods can be copied at once without overlap, and the copied run doubles each time.
            int done = 0;
            while (done < length) {
                int n = Math.min(done + distance, length - done);
                System.arraycopy(a, from, a, to + done, n);
                done += n;
            }
            return;
        }
        if (distance < 8) {
            for (int i = 0; i < 8; i++) a[to + i] = a[from + i];
            from = to + 8 - SHORT_STEP[distance];
            to += 8;
        } else if (distance >= length && length > 256) {
            System.arraycopy(a, from, a, to, length);
            return;
        }
        // The distance is at least eight here, so each eight-byte read is of bytes already written.
        LittleEndian.putLong(a, to, LittleEndian.getLong(a, from));
        LittleEndian.putLong(a, to + 8, LittleEndian.getLong(a, from + 8));
        if (to + 16 < end) {
            from += 16;
            to += 16;
            do {
                LittleEndian.putLong(a, to, LittleEndian.getLong(a, from));
                LittleEndian.putLong(a, to + 8, LittleEndian.getLong(a, from + 8));
                from += 16;
                to += 16;
            } while (to < end);
        }
    }

    // One field's table for this block, by its mode. Returns the position after the table's description, if any.
    private int table(SequenceTable.Kind kind, int mode, byte[] src, int ip, int end) throws ZstdException {
        SequenceTable work = switch (kind) {
            case LITERALS -> literalsWork;
            case OFFSETS -> offsetsWork;
            case MATCHES -> matchesWork;
        };
        SequenceTable table;
        switch (mode) {
            case 0 -> table = switch (kind) {
                case LITERALS -> SequenceTable.LITERALS_PREDEFINED;
                case OFFSETS -> SequenceTable.OFFSETS_PREDEFINED;
                case MATCHES -> SequenceTable.MATCHES_PREDEFINED;
            };
            case 1 -> {
                if (ip >= end) throw ZstdException.truncated("RLE sequence symbol is missing");
                int symbol = src[ip++] & 0xFF;
                if (symbol > kind.maxSymbol) throw ZstdException.corrupt("RLE sequence symbol " + symbol + " is out of range");
                work.fillRle(symbol);
                table = work;
            }
            case 2 -> {
                ip += work.read(src, ip, end, description, fseCells, symbolNext);
                table = work;
            }
            default -> {
                table = switch (kind) {
                    case LITERALS -> literalsTable;
                    case OFFSETS -> offsetsTable;
                    case MATCHES -> matchesTable;
                };
                if (table == null) throw ZstdException.corrupt("repeat mode with no previous table");
            }
        }
        switch (kind) {
            case LITERALS -> literalsTable = table;
            case OFFSETS -> offsetsTable = table;
            case MATCHES -> matchesTable = table;
        }
        return ip;
    }
}
