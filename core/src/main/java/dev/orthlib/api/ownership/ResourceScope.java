package dev.orthlib.api.ownership;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;

/**
 * Thread-confined ownership of closeable resources. Closing the scope detaches every resource
 * before attempting releases in reverse adoption order. A release is never retried automatically.
 * References retained by the caller are borrowed; a resource must not belong to another owner.
 */
public final class ResourceScope implements AutoCloseable {

    private final Runnable requireThread;
    private final IdentityHashMap<AutoCloseable, Entry> owned = new IdentityHashMap<>();
    private final List<Entry> order = new ArrayList<>();
    private boolean closed;
    private boolean releasing;

    public ResourceScope(Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
    }

    /**
     * Takes exclusive ownership only on successful return. The returned lease permits early release;
     * closing an old lease cannot affect another adoption. Duplicate live resource identities are
     * rejected even if the resources override equality. Reusing a released resource is unsupported.
     */
    public Lease own(AutoCloseable resource) {
        requireThread.run();
        requireIdle();
        if (closed) throw new IllegalStateException("Resource scope is closed");
        Objects.requireNonNull(resource);
        if (owned.containsKey(resource)) throw new IllegalArgumentException("Resource is already owned");
        var entry = new Entry(resource);
        var lease = new Lease(entry);
        owned.put(resource, entry);
        order.add(entry);
        return lease;
    }

    /** Passive immutable status; reading it never invokes a resource or cleanup callback. */
    public Snapshot snapshot() {
        requireThread.run();
        return new Snapshot(closed, owned.size());
    }

    /**
     * Logically closes and detaches the complete scope before cleanup. Independent releases are all
     * attempted, including after a fatal error. Fatal errors retain their type and take precedence
     * over ordinary cleanup failures; this is not a promise of recovery from JVM failure.
     */
    @Override
    public void close() throws CleanupException {
        requireThread.run();
        if (closed) return;
        requireIdle();
        var detached = new ArrayList<AutoCloseable>(order.size());
        for (int i = order.size() - 1; i >= 0; i--) {
            detached.add(Objects.requireNonNull(order.get(i).resource));
        }
        closed = true;
        for (Entry entry : order) {
            entry.resource = null;
            entry.released = true;
        }
        owned.clear();
        order.clear();
        release(detached);
    }

    private void close(Entry entry) throws CleanupException {
        requireThread.run();
        if (entry.released) return;
        requireIdle();
        AutoCloseable resource = Objects.requireNonNull(entry.resource);
        if (owned.get(resource) != entry) throw new IllegalStateException("Resource lease is not owned");
        owned.remove(resource);
        order.remove(entry);
        entry.resource = null;
        entry.released = true;
        release(List.of(resource));
    }

    private void release(List<AutoCloseable> resources) throws CleanupException {
        releasing = true;
        Throwable failure = null;
        try {
            for (AutoCloseable resource : resources) {
                try {
                    resource.close();
                } catch (Exception | Error error) {
                    if (failure == null) {
                        failure = error;
                    } else if (error instanceof Error && !(failure instanceof Error)) {
                        if (error != failure) error.addSuppressed(failure);
                        failure = error;
                    } else if (error != failure) {
                        failure.addSuppressed(error);
                    }
                }
            }
        } finally {
            releasing = false;
        }
        if (failure instanceof Error error) throw error;
        if (failure instanceof Exception error) {
            throw new CleanupException(new Snapshot(closed, owned.size()), error);
        }
    }

    private void requireIdle() {
        if (releasing) throw new IllegalStateException("Reentrant resource ownership mutation");
    }

    /** A one-shot identity lease. No resource reference is retained after its release is detached. */
    public final class Lease implements AutoCloseable {

        private final Entry entry;

        private Lease(Entry entry) {
            this.entry = entry;
        }

        public boolean released() {
            requireThread.run();
            return entry.released;
        }

        @Override
        public void close() throws CleanupException {
            ResourceScope.this.close(entry);
        }
    }

    public record Snapshot(boolean closed, int ownedResources) {

        public Snapshot {
            if (ownedResources < 0 || (closed && ownedResources != 0)) {
                throw new IllegalArgumentException("Invalid resource scope snapshot");
            }
        }
    }

    /** Logical detachment is complete even when physical cleanup failed. */
    public static final class CleanupException extends Exception {

        private final Snapshot snapshot;

        private CleanupException(Snapshot snapshot, Exception cause) {
            super("Owned resource cleanup failed after detachment", cause);
            this.snapshot = snapshot;
        }

        public Snapshot snapshot() {
            return snapshot;
        }
    }

    private static final class Entry {

        private @Nullable AutoCloseable resource;
        private boolean released;

        private Entry(AutoCloseable resource) {
            this.resource = resource;
        }
    }
}
