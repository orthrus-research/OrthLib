package dev.orthlib.storage;

/**
 * The limits a decoder works under, taken from the record header and the root before the decoder runs
 * (docs/region-storage-format.md, sections 4.5 and 8).
 *
 * @param rawLength the exact number of bytes the payload must decode to
 * @param maxRawBytes the root's maximum raw bytes: the largest output, and for codec 2 the largest window a frame
 *     without a single segment may declare
 */
public record DecodeLimits(int rawLength, int maxRawBytes) {
    public DecodeLimits {
        if (rawLength < 0 || maxRawBytes < 0 || rawLength > maxRawBytes) {
            throw new IllegalArgumentException("raw length " + rawLength + " is outside 0 … " + maxRawBytes);
        }
    }
}
