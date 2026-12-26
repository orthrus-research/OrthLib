package dev.orthlib.storage;

import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One group-level write (docs/region-storage-format.md, section 6.3), under the group's commit permit. Add changes
 * with {@link #put} and {@link #delete}, then {@link #commit()} once; {@link #close()} releases the permit. A round may
 * be prepared on one thread and committed on another, but is not for concurrent use.
 */
public final class Round implements AutoCloseable {
    /** A change waiting for the commit: the caller's bytes (kept, not copied), or null for a delete. */
    record Pending(Key key, byte @Nullable [] value) {
    }

    private final StorageGroup group;
    final long id;
    final Map<RegionFile, LinkedHashMap<Integer, Pending>> changes = new LinkedHashMap<>();
    private boolean committed;
    private boolean closed;

    Round(StorageGroup group, long id) {
        this.group = group;
        this.id = id;
    }

    /** The round's id, which every I/O event of its commit carries. */
    public long id() {
        return id;
    }

    /**
     * Sets a key's value. The array is not copied: do not change it until {@link #commit()} returns. A later change
     * of the same key in this round replaces this one.
     *
     * @throws RecordTooLargeException when the value is over the store's maximum raw bytes; nothing is added
     */
    public Round put(Store store, Key key, byte[] value) throws RecordTooLargeException {
        check(store, key);
        if (value.length > store.spec().maxRawBytes()) {
            throw new RecordTooLargeException("a value of " + value.length + " bytes is over the store's maximum of "
                    + store.spec().maxRawBytes() + " raw bytes");
        }
        changes.computeIfAbsent(store.file(key), f -> new LinkedHashMap<>()).put(store.slot(key),
                new Pending(key, value));
        return this;
    }

    /** Removes a key's value. */
    public Round delete(Store store, Key key) {
        check(store, key);
        changes.computeIfAbsent(store.file(key), f -> new LinkedHashMap<>()).put(store.slot(key),
                new Pending(key, null));
        return this;
    }

    private void check(Store store, Key key) {
        if (closed || committed) {
            throw new IllegalStateException("the round is " + (closed ? "closed" : "committed"));
        }
        if (store.group() != group) {
            throw new IllegalArgumentException(store + " belongs to another group");
        }
        store.checkKey(key);
    }

    /**
     * Commits the round: encodes, writes and forces every file, and returns once every committed file is durable.
     * One result per file; a failed file never stops the others.
     */
    public RoundResult commit() {
        if (closed || committed) {
            throw new IllegalStateException("the round is " + (closed ? "closed" : "committed"));
        }
        committed = true;
        return group.commit(this);
    }

    /** Releases the commit permit. Changes not committed are dropped. */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            group.release(this);
        }
    }
}
