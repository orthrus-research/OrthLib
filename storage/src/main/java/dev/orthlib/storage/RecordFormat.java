package dev.orthlib.storage;

import java.util.zip.CRC32C;
import org.jspecify.annotations.Nullable;

/** The record of docs/region-storage-format.md, section 4.5: a 32-byte header, then the stored payload. */
final class RecordFormat {
    static final int CODEC = 4;
    static final int DICT_SLOT = 5;
    static final int SLOT = 6;
    static final int STORED = 8;
    static final int RAW = 12;
    static final int SEQUENCE = 16;
    static final int EPOCH = 20;
    static final int FLAGS = 24;
    static final int CRC = 28;

    private RecordFormat() {
    }

    /** The bytes a record of this payload length takes on disk, padded to whole units. */
    static int paddedLength(int storedLength) {
        return Format.units((long) Format.RECORD_HEADER + storedLength) * Format.UNIT;
    }

    /**
     * Writes a record at {@code at} in {@code out}: the header, then the payload. The padding after it is left as it
     * is in {@code out} (zero in a fresh array).
     */
    static void write(byte[] out, int at, int codec, int dictSlot, int slot, byte[] payload, int payloadOff,
            int payloadLen, int rawLength, int sequence, int epoch) {
        Le.i32(out, at, Format.RECORD_MAGIC);
        Le.u8(out, at + CODEC, codec);
        Le.u8(out, at + DICT_SLOT, dictSlot);
        Le.u16(out, at + SLOT, slot);
        Le.i32(out, at + STORED, payloadLen);
        Le.i32(out, at + RAW, rawLength);
        Le.i32(out, at + SEQUENCE, sequence);
        Le.i32(out, at + EPOCH, epoch);
        Le.i32(out, at + FLAGS, 0);
        System.arraycopy(payload, payloadOff, out, at + Format.RECORD_HEADER, payloadLen);
        Le.i32(out, at + CRC, crc(out, at, payloadLen));
    }

    static int crc(byte[] b, int at, int storedLength) {
        CRC32C crc = new CRC32C();
        crc.update(b, at, CRC);
        crc.update(b, at + Format.RECORD_HEADER, storedLength);
        return (int) crc.getValue();
    }

    /**
     * Checks a record read for an index entry, as section 4.5 lists. {@code b[at, at + length)} holds the record.
     *
     * @param expectedEpoch the epoch the record must carry, or null when the read does not check it (recovery checks
     *     it for the last commit's records, section 5.2)
     * @return null when the record is accepted, otherwise the reason it is corrupt
     */
    static ReadResult.@Nullable Reason check(byte[] b, int at, int length, int slot, int sequence,
            @Nullable Integer expectedEpoch, int maxRecordBytes, int maxRawBytes, DictionaryTable dictionaries) {
        if (length < Format.RECORD_HEADER || at < 0 || b.length - at < length) {
            return ReadResult.Reason.BAD_LENGTH;
        }
        if (Le.i32(b, at) != Format.RECORD_MAGIC) {
            return ReadResult.Reason.BAD_MAGIC;
        }
        long stored = Le.u32(b, at + STORED);
        if (stored + Format.RECORD_HEADER != length) {
            return ReadResult.Reason.BAD_LENGTH;
        }
        if (stored > maxRecordBytes - Format.RECORD_HEADER) {
            return ReadResult.Reason.TOO_LARGE;
        }
        long raw = Le.u32(b, at + RAW);
        if (raw > maxRawBytes) {
            return ReadResult.Reason.TOO_LARGE;
        }
        if (Le.i32(b, at + CRC) != crc(b, at, (int) stored)) {
            return ReadResult.Reason.BAD_CHECKSUM;
        }
        if (Le.i32(b, at + FLAGS) != 0) {
            return ReadResult.Reason.BAD_FLAGS;
        }
        if (Le.u16(b, at + SLOT) != slot) {
            return ReadResult.Reason.WRONG_SLOT;
        }
        if (Le.i32(b, at + SEQUENCE) != sequence) {
            return ReadResult.Reason.WRONG_SEQUENCE;
        }
        if (expectedEpoch != null && Le.i32(b, at + EPOCH) != expectedEpoch) {
            return ReadResult.Reason.WRONG_EPOCH;
        }
        int codec = Le.u8(b, at + CODEC);
        if (!Codecs.known(codec)) {
            return ReadResult.Reason.UNKNOWN_CODEC;
        }
        if (codec == Codecs.STORED && stored != raw) {
            return ReadResult.Reason.BAD_LENGTH;
        }
        int dictSlot = Le.u8(b, at + DICT_SLOT);
        if (dictSlot != 0 && dictionaries.bySlot(dictSlot) == null) {
            return ReadResult.Reason.UNKNOWN_DICTIONARY;
        }
        return null;
    }
}
