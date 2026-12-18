package dev.orthlib.api.validation;

/**
 * Limits for one operation. Text lengths count UTF-16 code units, including escaped source characters
 * when guarding a textual reader. A tree adapter instead charges its keys and string values.
 * Root depth is zero. Limits are inclusive; a zero node budget rejects every value.
 */
public record DecodeLimits(int maxDepth, long maxNodes, long maxTextCharacters,
                           int maxStringCharacters, int maxNumberCharacters) {

    public DecodeLimits {
        if (maxDepth < 0 || maxDepth > 256 || maxNodes < 0 || maxTextCharacters < 0 ||
            maxStringCharacters < 0 || maxNumberCharacters < 0) {
            throw new IllegalArgumentException("Invalid decode limits (maximum supported depth is 256)");
        }
    }
}
