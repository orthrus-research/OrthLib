package dev.orthlib.api.world;

import dev.orthlib.api.ownership.OwnerIdentity;

import java.util.Objects;

/** Finite, ordered queries over detached immutable cell states; navigation policy stays with the caller. */
public final class VerticalQuery {
    public static final int MAX_VISITED_CELLS = 1_048_576;
    private static final long INTEGER_Y_SPAN = 1L << 32;

    private VerticalQuery() {}

    public enum Direction {
        DOWN(-1), UP(1);

        private final int step;
        Direction(int step) { this.step = step; }
        public int step() { return step; }
    }

    /** Includes referenceY as the first cell. Zero cells is an empty, complete query. */
    public record Request(int x, int referenceY, int z, Direction direction, long cells) {
        public Request {
            Objects.requireNonNull(direction);
            if (cells < 0 || cells > INTEGER_Y_SPAN) throw new IllegalArgumentException("Invalid finite cell count");
        }

        /** Long arithmetic preserves an out-of-domain endpoint for preflight rejection. */
        public long lastY() {
            return cells == 0 ? referenceY : referenceY + (cells - 1) * direction.step();
        }
    }

    /** Exhaustion can follow a known prefix; a valid earlier match may use less than the full window. */
    public record Limits(int maxCells, int maxProviderCalls, int maxPredicateCalls) {
        public static final Limits DEFAULT = new Limits(65_536, 65_536, 65_536);

        public Limits {
            if (maxCells < 0 || maxCells > MAX_VISITED_CELLS || maxProviderCalls < 0
                    || maxProviderCalls > MAX_VISITED_CELLS || maxPredicateCalls < 0
                    || maxPredicateCalls > MAX_VISITED_CELLS) {
                throw new IllegalArgumentException("Invalid bounded query limits");
            }
        }
    }

    public record Work(int providerCalls, int predicateCalls, int identityChecks, int cancellationChecks) {
        public Work {
            if (providerCalls < 0 || predicateCalls < 0 || identityChecks < 0 || cancellationChecks < 0)
                throw new IllegalArgumentException("Negative work");
        }
    }

    /** completedCells includes a matching cell; otherwise it counts only known nonmatching cells. */
    public sealed interface Result<S> permits Match, CompleteMiss, Unavailable, Outside, Exhausted, Cancelled, Stale {
        int completedCells();
        Work work();
    }

    public record Match<S>(OwnerIdentity world, BlockPosition position, S value, int completedCells,
                           Work work) implements Result<S> {
        public Match {
            Objects.requireNonNull(world); Objects.requireNonNull(position); Objects.requireNonNull(value);
            validate(completedCells, work);
            if (completedCells == 0) throw new IllegalArgumentException("A match includes its cell");
        }
    }

    public record CompleteMiss<S>(OwnerIdentity world, int completedCells, Work work) implements Result<S> {
        public CompleteMiss { Objects.requireNonNull(world); validate(completedCells, work); }
    }

    public record Unavailable<S>(BlockPosition position, WorldObservations.MissingReason reason,
                                 int completedCells, Work work) implements Result<S> {
        public Unavailable { Objects.requireNonNull(position); Objects.requireNonNull(reason); validate(completedCells, work); }
    }

    public enum OutsideReason { COORDINATE_DOMAIN, WORLD_DOMAIN }

    /** outsideY is the first outside coordinate; coordinate-domain rejection occurs before traversal. */
    public record Outside<S>(Request requested, OutsideReason reason, long outsideY, int completedCells,
                             Work work) implements Result<S> {
        public Outside { Objects.requireNonNull(requested); Objects.requireNonNull(reason); validate(completedCells, work); }
    }

    public enum Limit { CELLS, PROVIDER_CALLS, PREDICATE_CALLS }

    public record Exhausted<S>(Limit limit, BlockPosition nextPosition, int completedCells,
                               Work work) implements Result<S> {
        public Exhausted { Objects.requireNonNull(limit); Objects.requireNonNull(nextPosition); validate(completedCells, work); }
    }

    public record Cancelled<S>(BlockPosition nextPosition, int completedCells, Work work) implements Result<S> {
        public Cancelled { Objects.requireNonNull(nextPosition); validate(completedCells, work); }
    }

    /** Completed-prefix counts are diagnostic work only after an incarnation change. */
    public record Stale<S>(OwnerIdentity expectedWorld, int completedCells, Work work) implements Result<S> {
        public Stale { Objects.requireNonNull(expectedWorld); validate(completedCells, work); }
    }

    private static void validate(int completedCells, Work work) {
        Objects.requireNonNull(work);
        if (completedCells < 0 || completedCells > MAX_VISITED_CELLS)
            throw new IllegalArgumentException("Invalid completed prefix");
    }
}
