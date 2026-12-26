package dev.orthlib.storage;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * A writer open refused because deciding the last round of an unclean stop would roll back a file whose other root is
 * not whole, or because the files of that round disagree (docs/region-storage-format.md, section 6.4.7). Nothing was
 * written, and the group is not open. The caller may open it read-only, which reads each file of that round alone, or
 * accept per-file recovery of this round with {@code StorageConfig.Builder.recoverPerFile(epoch())}.
 */
public final class UnsafeRecoveryException extends StorageException {
    private static final long serialVersionUID = 1L;
    private final transient Map<Path, String> files;
    private final long epoch;

    public UnsafeRecoveryException(long epoch, Map<Path, String> files) {
        super("the last round before the unclean stop (epoch " + Long.toUnsignedString(epoch)
                + ") cannot be decided safely: " + describe(files) + "; open the group read-only, or accept per-file"
                + " recovery of this round with recoverPerFile(" + Long.toUnsignedString(epoch) + ")");
        this.files = Map.copyOf(files);
        this.epoch = epoch;
    }

    private static String describe(Map<Path, String> files) {
        List<String> parts = files.entrySet().stream().map(e -> e.getKey() + " (" + e.getValue() + ")").sorted()
                .toList();
        return String.join("; ", parts);
    }

    /** Each file the decision cannot be made safely for, with the reason. */
    public Map<Path, String> files() {
        return files;
    }

    /** The epoch of the round that could not be decided. */
    public long epoch() {
        return epoch;
    }
}
