package dev.orthlib.api.world;

import dev.orthlib.api.ownership.OwnerIdentity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

final class VerticalQueryTest {
    private static final OwnerIdentity WORLD = new OwnerIdentity("test:world", new UUID(0, 1));
    private static final OwnerIdentity NEXT = new OwnerIdentity(WORLD.key(), new UUID(0, 2));
    private static final BlockVolume ALL = new BlockVolume(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
        (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1);
    private static final VerticalQuery.Limits LIMITS = VerticalQuery.Limits.DEFAULT;

    @Test
    void descendingSupportReturnsTheNearestMatchAfterACompletePrefix() {
        var visited = new ArrayList<BlockPosition>();
        var service = service(position -> {
            visited.add(position);
            return new WorldObservations.Present<>(position.y() <= -17 ? "stone" : "air");
        });
        var result = assertInstanceOf(VerticalQuery.Match.class,
            service.query(request(-15, VerticalQuery.Direction.DOWN, 8), LIMITS, "stone"::equals, () -> false));
        assertEquals(new BlockPosition(-17, -17, 4096), result.position());
        assertEquals("stone", result.value());
        assertEquals(WORLD, result.world());
        assertEquals(3, result.completedCells());
        assertEquals(new VerticalQuery.Work(3, 3, 10, 3), result.work());
        assertEquals(List.of(new BlockPosition(-17, -15, 4096), new BlockPosition(-17, -16, 4096),
            new BlockPosition(-17, -17, 4096)), visited);
    }

    @Test
    void ascendingScanIncludesReferenceAndStopsAtFirstMatch() {
        var calls = new AtomicInteger();
        var service = service(position -> {
            calls.incrementAndGet(); return new WorldObservations.Present<>(position.y() == 4096 ? "air" : "stone");
        });
        var first = assertInstanceOf(VerticalQuery.Match.class,
            service.query(request(4096, VerticalQuery.Direction.UP, 8), LIMITS, "air"::equals, () -> false));
        assertEquals(4096, first.position().y());
        assertEquals(1, calls.get());
        var later = assertInstanceOf(VerticalQuery.Match.class,
            service.query(request(4094, VerticalQuery.Direction.UP, 8), LIMITS, "air"::equals, () -> false));
        assertEquals(4096, later.position().y());
        assertEquals(3, later.completedCells());
    }

    @Test
    void completeMissRequiresEveryRequestedCellAndNoPredicateAfterTheWindow() {
        var service = service(position -> new WorldObservations.Present<>("air"));
        var miss = assertInstanceOf(VerticalQuery.CompleteMiss.class,
            service.query(request(0, VerticalQuery.Direction.DOWN, 4), LIMITS, "stone"::equals, () -> false));
        assertEquals(WORLD, miss.world());
        assertEquals(4, miss.completedCells());
        assertEquals(new VerticalQuery.Work(4, 4, 13, 4), miss.work());
    }

    @Test
    void anUnavailablePrefixPreventsAHitBeyondIt() {
        for (var reason : WorldObservations.MissingReason.values()) {
            var reads = new AtomicInteger();
            var service = service(position -> {
                reads.incrementAndGet();
                return position.y() == 1 ? new WorldObservations.Missing<>(reason)
                    : new WorldObservations.Present<>(position.y() == 0 ? "stone" : "air");
            });
            var gap = assertInstanceOf(VerticalQuery.Unavailable.class,
                service.query(request(2, VerticalQuery.Direction.DOWN, 3), LIMITS, "stone"::equals, () -> false));
            assertEquals(1, gap.position().y());
            assertEquals(reason, gap.reason());
            assertEquals(1, gap.completedCells());
            assertEquals(new VerticalQuery.Work(2, 1, 6, 2), gap.work());
            assertEquals(2, reads.get());
        }
    }

    @Test
    void worldBoundaryStopsWithoutReadButDoesNotInvalidateAnEarlierHit() {
        var domain = new BlockVolume(-18, -1, 4095, -16, 2, 4097);
        var reads = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, domain, () -> {}, () -> WORLD, position -> {
            reads.incrementAndGet(); return new WorldObservations.Present<>("stone");
        });
        var outside = assertInstanceOf(VerticalQuery.Outside.class,
            service.query(request(0, VerticalQuery.Direction.UP, 5), LIMITS, "air"::equals, () -> false));
        assertEquals(VerticalQuery.OutsideReason.WORLD_DOMAIN, outside.reason());
        assertEquals(2, outside.outsideY());
        assertEquals(2, outside.completedCells());
        assertEquals(new VerticalQuery.Work(2, 2, 7, 2), outside.work());
        assertEquals(2, reads.get());
        var hit = assertInstanceOf(VerticalQuery.Match.class,
            service.query(request(0, VerticalQuery.Direction.UP, 5), LIMITS, "stone"::equals, () -> false));
        assertEquals(1, hit.completedCells());
        var lateral = service.query(new VerticalQuery.Request(50, 0, 4096, VerticalQuery.Direction.UP, 1),
            LIMITS, "stone"::equals, () -> false);
        assertInstanceOf(VerticalQuery.Outside.class, lateral);
        assertEquals(3, reads.get());
    }

    @Test
    void integerEndpointsStayExactAndInvalidWholeWindowsRejectBeforeCallbacks() {
        var callbacks = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, ALL, () -> {}, () -> {
            callbacks.incrementAndGet(); return WORLD;
        }, position -> { callbacks.incrementAndGet(); return new WorldObservations.Present<>("stone"); });
        for (var direction : VerticalQuery.Direction.values()) {
            int end = direction == VerticalQuery.Direction.UP ? Integer.MAX_VALUE : Integer.MIN_VALUE;
            var invalid = request(end, direction, 2);
            var result = assertInstanceOf(VerticalQuery.Outside.class,
                service.query(invalid, LIMITS, value -> { callbacks.incrementAndGet(); return true; },
                    () -> { callbacks.incrementAndGet(); return false; }));
            assertEquals(VerticalQuery.OutsideReason.COORDINATE_DOMAIN, result.reason());
            assertEquals((long) end + direction.step(), result.outsideY());
            assertEquals(new VerticalQuery.Work(0, 0, 0, 0), result.work());
        }
        assertEquals(0, callbacks.get());
        for (int end : List.of(Integer.MIN_VALUE, Integer.MAX_VALUE)) {
            var hit = assertInstanceOf(VerticalQuery.Match.class,
                service.query(request(end, VerticalQuery.Direction.UP, 1), LIMITS, "stone"::equals, () -> false));
            assertEquals(end, hit.position().y());
        }
        var full = request(Integer.MIN_VALUE, VerticalQuery.Direction.UP, 1L << 32);
        assertEquals(Integer.MAX_VALUE, full.lastY());
        assertInstanceOf(VerticalQuery.Match.class, service.query(full, LIMITS, "stone"::equals, () -> false));
        assertThrows(IllegalArgumentException.class, () -> request(0, VerticalQuery.Direction.UP, -1));
        assertThrows(IllegalArgumentException.class, () -> request(0, VerticalQuery.Direction.UP, (1L << 32) + 1));
    }

    @Test
    void eachBudgetStopsAtTheExactPrefixBeforeAnotherReadPredicateOrCancellation() {
        var reads = new AtomicInteger();
        var predicates = new AtomicInteger();
        var cancellations = new AtomicInteger();
        var service = service(position -> {
            reads.incrementAndGet(); return new WorldObservations.Present<>("air");
        });
        Predicate<String> predicate = value -> { predicates.incrementAndGet(); return value.equals("stone"); };
        BooleanSupplier cancelled = () -> { cancellations.incrementAndGet(); return false; };
        var limits = List.of(new VerticalQuery.Limits(2, 8, 8), new VerticalQuery.Limits(8, 2, 8),
            new VerticalQuery.Limits(8, 8, 2));
        var reasons = VerticalQuery.Limit.values();
        for (int i = 0; i < limits.size(); i++) {
            reads.set(0); predicates.set(0); cancellations.set(0);
            var exhausted = assertInstanceOf(VerticalQuery.Exhausted.class,
                service.query(request(0, VerticalQuery.Direction.UP, 8), limits.get(i), predicate, cancelled));
            assertEquals(reasons[i], exhausted.limit());
            assertEquals(2, exhausted.completedCells());
            assertEquals(2, exhausted.nextPosition().y());
            assertEquals(new VerticalQuery.Work(2, 2, 7, 2), exhausted.work());
            assertEquals(2, reads.get());
            assertEquals(2, predicates.get());
            assertEquals(2, cancellations.get());
        }
        for (var zero : List.of(new VerticalQuery.Limits(0, 1, 1), new VerticalQuery.Limits(1, 0, 1),
            new VerticalQuery.Limits(1, 1, 0))) {
            reads.set(0); predicates.set(0); cancellations.set(0);
            var exhausted = assertInstanceOf(VerticalQuery.Exhausted.class,
                service.query(request(0, VerticalQuery.Direction.UP, 1), zero, predicate, cancelled));
            assertEquals(new VerticalQuery.Work(0, 0, 1, 0), exhausted.work());
            assertEquals(0, reads.get());
            assertEquals(0, predicates.get());
            assertEquals(0, cancellations.get());
        }
        assertThrows(IllegalArgumentException.class,
            () -> new VerticalQuery.Limits(VerticalQuery.MAX_VISITED_CELLS + 1, 1, 1));
    }

    @Test
    void anExactlyBudgetedWindowCanCompleteOrMatchOnItsFinalCell() {
        var service = service(position -> new WorldObservations.Present<>(position.y() == 1 ? "stone" : "air"));
        var request = request(0, VerticalQuery.Direction.UP, 2);
        var exact = new VerticalQuery.Limits(2, 2, 2);
        var miss = assertInstanceOf(VerticalQuery.CompleteMiss.class,
            service.query(request, exact, value -> false, () -> false));
        assertEquals(2, miss.completedCells());
        assertEquals(new VerticalQuery.Work(2, 2, 7, 2), miss.work());
        var match = assertInstanceOf(VerticalQuery.Match.class,
            service.query(request, exact, "stone"::equals, () -> false));
        assertEquals(1, match.position().y());
        assertEquals(2, match.completedCells());
        assertEquals(new VerticalQuery.Work(2, 2, 7, 2), match.work());
    }

    @Test
    void emptyWindowCompletesWithZeroLimitsAndNoReaderPredicateOrCancellation() {
        var callbacks = new AtomicInteger();
        var service = service(position -> { callbacks.incrementAndGet(); return new WorldObservations.Present<>("air"); });
        var empty = assertInstanceOf(VerticalQuery.CompleteMiss.class,
            service.query(request(Integer.MAX_VALUE, VerticalQuery.Direction.UP, 0),
                new VerticalQuery.Limits(0, 0, 0), value -> { callbacks.incrementAndGet(); return false; },
                () -> { callbacks.incrementAndGet(); return true; }));
        assertEquals(0, empty.completedCells());
        assertEquals(new VerticalQuery.Work(0, 0, 1, 0), empty.work());
        assertEquals(0, callbacks.get());
    }

    @Test
    void cancellationStopsBeforeTheNextReadAndHasAnExactPrefix() {
        var polls = new AtomicInteger();
        var service = service(position -> new WorldObservations.Present<>("air"));
        var cancelled = assertInstanceOf(VerticalQuery.Cancelled.class,
            service.query(request(5, VerticalQuery.Direction.DOWN, 4), LIMITS, "stone"::equals,
                () -> polls.incrementAndGet() == 2));
        assertEquals(1, cancelled.completedCells());
        assertEquals(4, cancelled.nextPosition().y());
        assertEquals(new VerticalQuery.Work(1, 1, 5, 2), cancelled.work());
    }

    @Test
    void worldReplacementAtEveryCallbackCannotPublishAHitOrCancellation() {
        for (int stage = 0; stage < 4; stage++) {
            int chosen = stage;
            var current = new AtomicReference<>(WORLD);
            if (stage == 0) current.set(NEXT);
            var service = new WorldObservations<>(WORLD, ALL, () -> {}, current::get, position -> {
                if (chosen == 2) current.set(NEXT);
                return new WorldObservations.Present<>("stone");
            });
            var stale = assertInstanceOf(VerticalQuery.Stale.class,
                service.query(request(0, VerticalQuery.Direction.DOWN, 3), LIMITS, value -> {
                    if (chosen == 3) current.set(NEXT);
                    return true;
                }, () -> {
                    if (chosen == 1) current.set(NEXT);
                    return chosen == 1;
                }));
            assertEquals(0, stale.completedCells());
            assertEquals(chosen < 2 ? 0 : 1, stale.work().providerCalls());
            assertEquals(chosen == 3 ? 1 : 0, stale.work().predicateCalls());
            assertEquals(chosen + 1, stale.work().identityChecks());
            assertEquals(WORLD, stale.expectedWorld());
        }
    }

    @Test
    void retiredWorldIsStaleAndSameWorldEditsRequireAnotherQuery() {
        var state = new AtomicReference<>("air");
        var current = new AtomicReference<>(WORLD);
        var service = new WorldObservations<>(WORLD, ALL, () -> {}, current::get,
            position -> new WorldObservations.Present<>(state.get()));
        var request = request(0, VerticalQuery.Direction.DOWN, 1);
        assertInstanceOf(VerticalQuery.CompleteMiss.class, service.query(request, LIMITS, "stone"::equals, () -> false));
        state.set("stone");
        var hit = assertInstanceOf(VerticalQuery.Match.class, service.query(request, LIMITS, "stone"::equals, () -> false));
        current.set(null);
        assertInstanceOf(VerticalQuery.Stale.class, service.query(request, LIMITS, "stone"::equals, () -> false));
        assertEquals("stone", hit.value());
    }

    @Test
    void wrongThreadFailsBeforeCallbacksAndDoesNotPoisonTheService() {
        var wrong = new AtomicBoolean();
        var calls = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, ALL, () -> {
            if (wrong.get()) throw new IllegalStateException("Wrong thread");
        }, () -> { calls.incrementAndGet(); return WORLD; }, position -> new WorldObservations.Present<>("air"));
        var request = request(0, VerticalQuery.Direction.UP, 1);
        wrong.set(true);
        assertThrows(IllegalStateException.class, () -> service.query(request, LIMITS, "air"::equals, () -> false));
        assertEquals(0, calls.get());
        wrong.set(false);
        assertInstanceOf(VerticalQuery.Match.class, service.query(request, LIMITS, "air"::equals, () -> false));
    }

    @Test
    void captureAndQueryRejectCrossReentryAndRecoverAfterOriginalExceptions() {
        var holder = new AtomicReference<WorldObservations<String>>();
        var recurse = new AtomicBoolean(true);
        var request = request(0, VerticalQuery.Direction.UP, 1);
        var cell = BlockVolume.cell(new BlockPosition(-17, 0, 4096));
        var service = service(position -> {
            if (recurse.get()) holder.get().query(request, LIMITS, "air"::equals, () -> false);
            return new WorldObservations.Present<>("air");
        });
        holder.set(service);
        assertThrows(IllegalStateException.class, () -> service.capture(cell, WorldObservations.Limits.DEFAULT));
        assertThrows(IllegalStateException.class, () -> service.query(request, LIMITS, "air"::equals, () -> false));
        recurse.set(false);
        assertThrows(IllegalStateException.class, () -> service.query(request, LIMITS, value -> {
            service.capture(cell, WorldObservations.Limits.DEFAULT); return true;
        }, () -> false));
        assertInstanceOf(VerticalQuery.Match.class, service.query(request, LIMITS, "air"::equals, () -> false));
        var problem = new IllegalArgumentException("Callback failure");
        Predicate<String> badPredicate = value -> { throw problem; };
        BooleanSupplier badCancellation = () -> { throw problem; };
        assertSame(problem, assertThrows(IllegalArgumentException.class,
            () -> service.query(request, LIMITS, badPredicate, () -> false)));
        assertSame(problem, assertThrows(IllegalArgumentException.class,
            () -> service.query(request, LIMITS, "air"::equals, badCancellation)));
        var badReader = service(position -> { throw problem; });
        assertSame(problem, assertThrows(IllegalArgumentException.class,
            () -> badReader.query(request, LIMITS, "air"::equals, () -> false)));
        assertSame(problem, assertThrows(IllegalArgumentException.class,
            () -> badReader.query(request, LIMITS, "air"::equals, () -> false)));
        assertInstanceOf(VerticalQuery.Match.class, service.query(request, LIMITS, "air"::equals, () -> false));
    }

    private static VerticalQuery.Request request(int y, VerticalQuery.Direction direction, long count) {
        return new VerticalQuery.Request(-17, y, 4096, direction, count);
    }

    private static WorldObservations<String> service(WorldObservations.Reader<String> reader) {
        return new WorldObservations<>(WORLD, ALL, () -> {}, () -> WORLD, reader);
    }
}
