import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.VerticalQuery;
import dev.orthlib.api.world.WorldObservations;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Independent exported-core consumer for complete diagnostics and bounded vertical support queries. */
public final class WorldConsumerProbe {
    private static int checks;

    public static void main(String[] args) {
        var owner = new OwnerIdentity("fixture:world", UUID.randomUUID());
        var current = new AtomicReference<>(owner);
        var reads = new AtomicInteger();
        var missing = new AtomicReference<Integer>();
        var all = new BlockVolume(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
            (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1);
        Thread thread = Thread.currentThread();
        var observations = new WorldObservations<>(owner, all, () -> {
            if (Thread.currentThread() != thread) throw new IllegalStateException("Not the owner thread");
        }, current::get, position -> {
            reads.incrementAndGet();
            return Integer.valueOf(position.y()).equals(missing.get())
                ? new WorldObservations.Missing<String>(WorldObservations.MissingReason.ABSENT)
                : new WorldObservations.Present<>(position.y() < 0 ? "stone" : "air");
        });
        var tree = new BlockVolume(-17, -4, -16, -16, 48, -15);
        var complete = observations.capture(tree, WorldObservations.Limits.DEFAULT);
        require(complete instanceof WorldObservations.Known<?>, "All-known footprint");
        if (complete instanceof WorldObservations.Known<String>(var snapshot, var work)) {
            require(snapshot.values().size() == 52 && work.providerCalls() == 52, "Complete bounded storage");
            require(snapshot.at(new BlockPosition(-17, 0, -16)).equals("air"), "Known air remains known");
            require(snapshot.at(new BlockPosition(-17, -4, -16)).equals("stone"), "Lower footprint is included");
        }
        missing.set(16);
        reads.set(0);
        var gap = observations.capture(tree, WorldObservations.Limits.DEFAULT);
        require(gap instanceof WorldObservations.Unavailable<?> && reads.get() == 21,
            "Middle gap stops before later cells and is never complete");
        reads.set(0);
        require(observations.capture(all, WorldObservations.Limits.DEFAULT) instanceof WorldObservations.Exhausted<?>
            && reads.get() == 0, "Volume overflow rejects before provider work");
        current.set(new OwnerIdentity(owner.key(), UUID.randomUUID()));
        require(observations.capture(tree, WorldObservations.Limits.DEFAULT) instanceof WorldObservations.Stale<?>
            && reads.get() == 0, "World replacement rejects before provider work");
        require(!new BlockPosition(7, 0, 11).equals(new BlockPosition(7, 4096, 11)), "Full XYZ identity");
        require(BlockVolume.cell(new BlockPosition(Integer.MAX_VALUE, 0, 0)).cells() == 1,
            "Highest integer cell is representable");
        current.set(owner);
        missing.set(null);
        var support = new VerticalQuery.Request(-17, 2, -16, VerticalQuery.Direction.DOWN, 8);
        var found = observations.query(support, VerticalQuery.Limits.DEFAULT, "stone"::equals, () -> false);
        require(found instanceof VerticalQuery.Match<?>, "Loaded support after complete prefix");
        if (found instanceof VerticalQuery.Match<String>(var world, var position, var value, var completedCells, var work)) {
            require(position.y() == -1 && completedCells == 4 && work.providerCalls() == 4,
                "Nearest support and bounded calls");
        }
        missing.set(1);
        var unresolved = observations.query(support, VerticalQuery.Limits.DEFAULT, "stone"::equals, () -> false);
        require(unresolved instanceof VerticalQuery.Unavailable<?> && unresolved.completedCells() == 1,
            "Missing prefix prevents later support");
        missing.set(null);
        require(observations.query(support, new VerticalQuery.Limits(2, 8, 8), "stone"::equals, () -> false)
            instanceof VerticalQuery.Exhausted<?>, "Finite support work budget");
        int readsBeforeCancellation = reads.get();
        var cancelled = observations.query(support, VerticalQuery.Limits.DEFAULT, "stone"::equals, () -> true);
        require(cancelled instanceof VerticalQuery.Cancelled<?> && reads.get() == readsBeforeCancellation
            && cancelled.work().predicateCalls() == 0, "Cancellation before state access");
        System.out.println("{\"checks\":" + checks + ",\"status\":\"passed\",\"nativeQualified\":false}");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
