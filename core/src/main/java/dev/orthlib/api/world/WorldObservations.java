package dev.orthlib.api.world;

import dev.orthlib.api.ownership.OwnerIdentity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Synchronous, owner-thread complete-volume capture through a consumer-qualified nonloading reader.
 * Values must be immutable. The reader and identity supplier must not mutate the world, invoke
 * foreign world-reading callbacks or reenter capture/query. This class owns no world, tickets or executor.
 *
 * <p>Incarnation checks detect replacement of the world, not ordinary edits. Coherence requires the
 * host to exclude mutation during this operation. A snapshot is historical immediately after capture;
 * reread relevant cells before acting. No global world revision or cross-tick lease is invented.</p>
 */
public final class WorldObservations<S> {
    public static final int MAX_CAPTURE_CELLS = 1_048_576;

    /** Complete-volume admission bounds; insufficient capacity rejects before any provider call. */
    public record Limits(int maxCells, int maxProviderCalls, int maxRetainedCells) {
        public static final Limits DEFAULT = new Limits(65_536, 65_536, 65_536);

        public Limits {
            if (maxCells < 0 || maxCells > MAX_CAPTURE_CELLS || maxProviderCalls < 0
                    || maxProviderCalls > MAX_CAPTURE_CELLS || maxRetainedCells < 0
                    || maxRetainedCells > MAX_CAPTURE_CELLS) {
                throw new IllegalArgumentException("Invalid bounded observation limits");
            }
        }
    }

    /** The adapter classifies placeholders explicitly; known air is a Present value. */
    public sealed interface Cell<S> permits Present, Missing {}

    public record Present<S>(S value) implements Cell<S> {
        public Present { Objects.requireNonNull(value); }
    }

    public enum MissingReason { ABSENT, PLACEHOLDER, NOT_READY }

    public record Missing<S>(MissingReason reason) implements Cell<S> {
        public Missing { Objects.requireNonNull(reason); }
    }

    @FunctionalInterface
    public interface Reader<S> {
        /** Read exactly this cell without loading, generation, mutation or foreign callbacks. */
        Cell<S> read(BlockPosition position);
    }

    /** Counts calls made by capture; provider-internal work requires separate adapter instrumentation. */
    public record Work(int providerCalls, int identityChecks) {
        public Work {
            if (providerCalls < 0 || identityChecks < 0) throw new IllegalArgumentException("Negative work");
        }
    }

    public sealed interface Result<S> permits Known, Unavailable, Outside, Exhausted, Stale {
        Work work();
    }

    public record Known<S>(Snapshot<S> snapshot, Work work) implements Result<S> {
        public Known { Objects.requireNonNull(snapshot); Objects.requireNonNull(work); }
    }

    /** No partial values are retained. Position identifies the first unresolved cell in Y/Z/X order. */
    public record Unavailable<S>(BlockPosition position, MissingReason reason, Work work) implements Result<S> {
        public Unavailable { Objects.requireNonNull(position); Objects.requireNonNull(reason); Objects.requireNonNull(work); }
    }

    /** The complete requested bounds are not contained in the captured domain. */
    public record Outside<S>(BlockVolume requested, BlockVolume domain, Work work) implements Result<S> {
        public Outside { Objects.requireNonNull(requested); Objects.requireNonNull(domain); Objects.requireNonNull(work); }
    }

    public enum Limit { VOLUME_OVERFLOW, CELLS, PROVIDER_CALLS, RETAINED_CELLS }

    public record Exhausted<S>(Limit limit, Work work) implements Result<S> {
        public Exhausted { Objects.requireNonNull(limit); Objects.requireNonNull(work); }
    }

    /** The world incarnation changed or the host retired it (currentWorld returned null). */
    public record Stale<S>(OwnerIdentity expectedWorld, Work work) implements Result<S> {
        public Stale { Objects.requireNonNull(expectedWorld); Objects.requireNonNull(work); }
    }

    /** Complete immutable reference storage for this footprint, in Y/Z/X order with X fastest. */
    public static final class Snapshot<S> {
        private final OwnerIdentity world;
        private final BlockVolume volume;
        private final List<S> values;

        private Snapshot(OwnerIdentity world, BlockVolume volume, ArrayList<S> values) {
            this.world = world;
            this.volume = volume;
            // Capture transfers its private, exactly sized list and never retains a mutable alias.
            this.values = Collections.unmodifiableList(values);
        }

        public OwnerIdentity world() { return world; }
        public BlockVolume volume() { return volume; }
        public List<S> values() { return values; }

        /** Returns the captured value; never consults a live world or performs provider work. */
        public S at(BlockPosition position) {
            if (!volume.contains(position)) throw new IllegalArgumentException("Cell is outside the captured volume");
            long index = ((position.y() - volume.minY()) * (volume.maxZ() - volume.minZ())
                + position.z() - volume.minZ()) * (volume.maxX() - volume.minX()) + position.x() - volume.minX();
            return values.get(Math.toIntExact(index));
        }
    }

    private static final Work NONE = new Work(0, 0);
    private final OwnerIdentity world;
    private final BlockVolume domain;
    private final Runnable requireThread;
    private final Supplier<OwnerIdentity> currentWorld;
    private final Reader<S> reader;
    private boolean capturing;

    /**
     * Creates a service for one world incarnation and captured domain. currentWorld may return null
     * after retirement. The host's thread assertion must reject before capture touches ownership.
     */
    public WorldObservations(OwnerIdentity world, BlockVolume domain, Runnable requireThread,
                             Supplier<OwnerIdentity> currentWorld, Reader<S> reader) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
        this.world = Objects.requireNonNull(world);
        this.domain = Objects.requireNonNull(domain);
        this.currentWorld = Objects.requireNonNull(currentWorld);
        this.reader = Objects.requireNonNull(reader);
    }

    public Result<S> capture(BlockVolume requested, Limits limits) {
        requireThread.run();
        if (capturing) throw new IllegalStateException("Reentrant world observation");
        Objects.requireNonNull(requested);
        Objects.requireNonNull(limits);
        if (!domain.contains(requested)) return new Outside<>(requested, domain, NONE);
        long count;
        try {
            count = requested.cells();
        } catch (ArithmeticException overflow) {
            return new Exhausted<>(Limit.VOLUME_OVERFLOW, NONE);
        }
        if (count > limits.maxCells()) return new Exhausted<>(Limit.CELLS, NONE);
        if (count > limits.maxProviderCalls()) return new Exhausted<>(Limit.PROVIDER_CALLS, NONE);
        if (count > limits.maxRetainedCells()) return new Exhausted<>(Limit.RETAINED_CELLS, NONE);
        capturing = true;
        try {
            int reads = 0;
            int checks = 1;
            if (!world.equals(currentWorld.get())) return new Stale<>(world, new Work(reads, checks));
            var values = new ArrayList<S>((int) count);
            if (count == 0) return new Known<>(new Snapshot<>(world, requested, values), new Work(reads, checks));
            for (long y = requested.minY(); y < requested.maxY(); y++) {
                for (long z = requested.minZ(); z < requested.maxZ(); z++) {
                    for (long x = requested.minX(); x < requested.maxX(); x++) {
                        var position = new BlockPosition((int) x, (int) y, (int) z);
                        Cell<S> cell = Objects.requireNonNull(reader.read(position), "Reader returned null");
                        reads++;
                        checks++;
                        if (!world.equals(currentWorld.get())) return new Stale<>(world, new Work(reads, checks));
                        switch (cell) {
                            case Present<S>(var value) -> values.add(value);
                            case Missing<S>(var reason) -> {
                                return new Unavailable<>(position, reason, new Work(reads, checks));
                            }
                        }
                    }
                }
            }
            return new Known<>(new Snapshot<>(world, requested, values), new Work(reads, checks));
        } finally {
            capturing = false;
        }
    }

    /**
     * Tests a finite vertical prefix, stopping at the first match or unresolved cell. The predicate
     * receives only detached immutable state; all callbacks must obey this service's ownership and
     * nonloading contract. Cancellation is cooperative between cells and cannot interrupt a callback.
     */
    public VerticalQuery.Result<S> query(VerticalQuery.Request requested, VerticalQuery.Limits limits,
                                          Predicate<? super S> predicate, BooleanSupplier cancelled) {
        requireThread.run();
        if (capturing) throw new IllegalStateException("Reentrant world observation");
        Objects.requireNonNull(requested);
        Objects.requireNonNull(limits);
        Objects.requireNonNull(predicate);
        Objects.requireNonNull(cancelled);
        long lastY = requested.lastY();
        if (lastY < Integer.MIN_VALUE || lastY > Integer.MAX_VALUE) {
            long outsideY = requested.direction() == VerticalQuery.Direction.UP
                ? (long) Integer.MAX_VALUE + 1 : (long) Integer.MIN_VALUE - 1;
            return new VerticalQuery.Outside<>(requested, VerticalQuery.OutsideReason.COORDINATE_DOMAIN,
                outsideY, 0, new VerticalQuery.Work(0, 0, 0, 0));
        }
        capturing = true;
        try {
            int reads = 0;
            int predicates = 0;
            int checks = 1;
            int cancellations = 0;
            if (!world.equals(currentWorld.get()))
                return new VerticalQuery.Stale<>(world, 0, new VerticalQuery.Work(0, 0, checks, 0));
            int completed = 0;
            while (completed < requested.cells()) {
                int y = (int) (requested.referenceY() + (long) completed * requested.direction().step());
                var position = new BlockPosition(requested.x(), y, requested.z());
                if (!domain.contains(position))
                    return new VerticalQuery.Outside<>(requested, VerticalQuery.OutsideReason.WORLD_DOMAIN,
                        y, completed, new VerticalQuery.Work(reads, predicates, checks, cancellations));
                VerticalQuery.Limit exhausted = completed >= limits.maxCells() ? VerticalQuery.Limit.CELLS
                    : reads >= limits.maxProviderCalls() ? VerticalQuery.Limit.PROVIDER_CALLS
                    : predicates >= limits.maxPredicateCalls() ? VerticalQuery.Limit.PREDICATE_CALLS : null;
                if (exhausted != null)
                    return new VerticalQuery.Exhausted<>(exhausted, position, completed,
                        new VerticalQuery.Work(reads, predicates, checks, cancellations));
                boolean stop = cancelled.getAsBoolean();
                cancellations++;
                checks++;
                if (!world.equals(currentWorld.get()))
                    return new VerticalQuery.Stale<>(world, completed,
                        new VerticalQuery.Work(reads, predicates, checks, cancellations));
                if (stop)
                    return new VerticalQuery.Cancelled<>(position, completed,
                        new VerticalQuery.Work(reads, predicates, checks, cancellations));
                Cell<S> cell = Objects.requireNonNull(reader.read(position), "Reader returned null");
                reads++;
                checks++;
                if (!world.equals(currentWorld.get()))
                    return new VerticalQuery.Stale<>(world, completed,
                        new VerticalQuery.Work(reads, predicates, checks, cancellations));
                switch (cell) {
                    case Missing<S>(var reason) -> {
                        return new VerticalQuery.Unavailable<>(position, reason, completed,
                            new VerticalQuery.Work(reads, predicates, checks, cancellations));
                    }
                    case Present<S>(var value) -> {
                        boolean match = predicate.test(value);
                        predicates++;
                        checks++;
                        if (!world.equals(currentWorld.get()))
                            return new VerticalQuery.Stale<>(world, completed,
                                new VerticalQuery.Work(reads, predicates, checks, cancellations));
                        completed++;
                        if (match)
                            return new VerticalQuery.Match<>(world, position, value, completed,
                                new VerticalQuery.Work(reads, predicates, checks, cancellations));
                    }
                }
            }
            return new VerticalQuery.CompleteMiss<>(world, completed,
                new VerticalQuery.Work(reads, predicates, checks, cancellations));
        } finally {
            capturing = false;
        }
    }
}
