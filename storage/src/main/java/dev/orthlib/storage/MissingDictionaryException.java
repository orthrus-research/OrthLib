package dev.orthlib.storage;

/**
 * A dictionary the manifest lists is missing or damaged and cannot be repaired from a supplied copy
 * (docs/region-storage-format.md, section 7). The group refuses to open, before any write.
 */
public final class MissingDictionaryException extends StorageException {
    private static final long serialVersionUID = 1L;
    private final String sha256;

    public MissingDictionaryException(String sha256, String detail) {
        super("dictionary " + sha256 + " is " + detail + ", and no copy of it was supplied to repair it");
        this.sha256 = sha256;
    }

    /** The lowercase hex SHA-256 of the dictionary. */
    public String sha256() {
        return sha256;
    }
}
