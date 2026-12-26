package dev.orthlib.storage;

import java.nio.file.Path;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What {@link Round#commit()} did: one result per region file the round wrote, and the values it refused. A committed
 * file is durable. A failed file wrote nothing the library relies on; the caller still holds its entries and commits
 * them again in a later round (docs/region-storage-format.md, section 9.2).
 *
 * @param files one result per region file
 * @param rejected the values refused because their record would be over the store's limit; nothing was written for
 *     their keys
 */
public record RoundResult(List<FileResult> files, List<Rejected> rejected) {
    public RoundResult {
        files = List.copyOf(files);
        rejected = List.copyOf(rejected);
    }

    /** Whether every file committed and no value was refused. */
    public boolean allCommitted() {
        return rejected.isEmpty() && files.stream().allMatch(FileResult::committed);
    }

    /**
     * One region file's commit.
     *
     * @param store the store's name
     * @param file the region file
     * @param entries the puts and deletes the commit carried
     * @param failure why it failed, or null when it committed
     */
    public record FileResult(String store, Path file, int entries, @Nullable Throwable failure) {
        public boolean committed() {
            return failure == null;
        }
    }

    /** A value refused by the size limits (section 4.6). */
    public record Rejected(String store, Key key, RecordTooLargeException cause) {
    }
}
