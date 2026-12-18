package dev.orthlib.api.world;

import dev.orthlib.api.ownership.OwnerIdentity;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class WorldObservationsTest {
    private static final OwnerIdentity WORLD = new OwnerIdentity("test:world", new UUID(0, 1));
    private static final BlockVolume ALL = new BlockVolume(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
        (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1);
    private static final WorldObservations.Limits LIMITS = WorldObservations.Limits.DEFAULT;

    @Test
    void fullCoordinatesDoNotAliasAcrossHeightOrNegativeSectionSeams() {
        var values = new HashMap<BlockPosition, String>();
        values.put(new BlockPosition(7, 0, 11), "surface");
        values.put(new BlockPosition(7, 4096, 11), "upper");
        values.put(new BlockPosition(-17, -17, -17), "negative");
        values.put(new BlockPosition(-16, -16, -16), "next section");
        assertEquals(4, values.size());
        assertEquals("surface", values.get(new BlockPosition(7, 0, 11)));
        assertEquals("upper", values.get(new BlockPosition(7, 4096, 11)));
    }

    @Test
    void halfOpenBoundsPreserveTheHighestIntegerCellAndFullContainment() {
        var last = new BlockPosition(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        var single = BlockVolume.cell(last);
        assertEquals(1, single.cells());
        assertTrue(ALL.contains(single));
        assertTrue(single.contains(last));
        assertFalse(single.contains(new BlockPosition(Integer.MAX_VALUE - 1, Integer.MAX_VALUE, Integer.MAX_VALUE)));
        var lower = new BlockVolume(-16, -32, -16, 0, 0, 0);
        assertTrue(lower.contains(new BlockPosition(-1, -1, -1)));
        assertFalse(lower.contains(new BlockPosition(0, -1, -1)));
        assertFalse(lower.contains(new BlockVolume(-16, -32, -16, 0, 1, 0)));
        assertThrows(IllegalArgumentException.class, () -> new BlockVolume(1, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new BlockVolume((long) Integer.MIN_VALUE - 1, 0, 0, 0, 1, 1));
    }

    @Test
    void completeTreeFootprintContainsKnownAirAndUsesEveryCell() {
        var observed = new ArrayList<BlockPosition>();
        var service = service(position -> {
            observed.add(position);
            return new WorldObservations.Present<>(position.y() < 0 ? "stone" : "air");
        });
        var volume = new BlockVolume(-17, -4, -16, -16, 48, -15);
        var known = assertInstanceOf(WorldObservations.Known.class, service.capture(volume, LIMITS));
        assertEquals(new WorldObservations.Work(52, 53), known.work());
        assertEquals(52, known.snapshot().values().size());
        assertEquals(new BlockPosition(-17, -4, -16), observed.getFirst());
        assertEquals(new BlockPosition(-17, 47, -16), observed.getLast());
        assertEquals("air", known.snapshot().at(new BlockPosition(-17, 0, -16)));
        assertEquals("stone", known.snapshot().at(new BlockPosition(-17, -4, -16)));
        assertEquals(WORLD, known.snapshot().world());
        assertThrows(UnsupportedOperationException.class, () -> known.snapshot().values().clear());
        assertThrows(IllegalArgumentException.class, () -> known.snapshot().at(new BlockPosition(-17, 48, -16)));
    }

    @Test
    void missingMiddleCubeCannotBecomeACompleteTreeObservation() {
        var reads = new AtomicInteger();
        var service = service(position -> {
            reads.incrementAndGet();
            return position.y() == 16 ? new WorldObservations.Missing<>(WorldObservations.MissingReason.ABSENT)
                : new WorldObservations.Present<>("air");
        });
        var result = assertInstanceOf(WorldObservations.Unavailable.class,
            service.capture(new BlockVolume(0, -4, 0, 1, 48, 1), LIMITS));
        assertEquals(new BlockPosition(0, 16, 0), result.position());
        assertEquals(WorldObservations.MissingReason.ABSENT, result.reason());
        assertEquals(21, reads.get());
        assertEquals(new WorldObservations.Work(21, 22), result.work());
    }

    @Test
    void missingBelowGroundAndPlaceholderAreNotKnownAir() {
        for (var reason : WorldObservations.MissingReason.values()) {
            var reads = new AtomicInteger();
            var service = service(position -> {
                reads.incrementAndGet();
                return new WorldObservations.Missing<>(reason);
            });
            var result = assertInstanceOf(WorldObservations.Unavailable.class,
                service.capture(new BlockVolume(0, -4, 0, 1, 48, 1), LIMITS));
            assertEquals(reason, result.reason());
            assertEquals(new BlockPosition(0, -4, 0), result.position());
            assertEquals(1, reads.get());
        }
    }

    @Test
    void arrayOrderingAndIndexingUseEveryAxis() {
        var positions = new ArrayList<BlockPosition>();
        var service = new WorldObservations<>(WORLD, ALL, () -> {}, () -> WORLD, position -> {
            positions.add(position);
            return new WorldObservations.Present<>(position);
        });
        var known = assertInstanceOf(WorldObservations.Known.class,
            service.capture(new BlockVolume(-1, -1, -1, 1, 1, 1), LIMITS));
        assertEquals(List.of(new BlockPosition(-1, -1, -1), new BlockPosition(0, -1, -1),
            new BlockPosition(-1, -1, 0), new BlockPosition(0, -1, 0),
            new BlockPosition(-1, 0, -1), new BlockPosition(0, 0, -1),
            new BlockPosition(-1, 0, 0), new BlockPosition(0, 0, 0)), positions);
        for (var position : positions) assertEquals(position, known.snapshot().at(position));
    }

    @Test
    void arithmeticAndAllBudgetsRejectBeforeProviderOrIdentityCallbacks() {
        var callbacks = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, ALL, () -> {}, () -> {
            callbacks.incrementAndGet(); return WORLD;
        }, position -> { callbacks.incrementAndGet(); return new WorldObservations.Present<>("air"); });
        var overflow = assertInstanceOf(WorldObservations.Exhausted.class, service.capture(ALL, LIMITS));
        assertEquals(WorldObservations.Limit.VOLUME_OVERFLOW, overflow.limit());
        var two = new BlockVolume(0, 0, 0, 2, 1, 1);
        var limits = List.of(new WorldObservations.Limits(1, 2, 2),
            new WorldObservations.Limits(2, 1, 2), new WorldObservations.Limits(2, 2, 1));
        var reasons = List.of(WorldObservations.Limit.CELLS, WorldObservations.Limit.PROVIDER_CALLS,
            WorldObservations.Limit.RETAINED_CELLS);
        for (int i = 0; i < limits.size(); i++) {
            var exhausted = assertInstanceOf(WorldObservations.Exhausted.class, service.capture(two, limits.get(i)));
            assertEquals(reasons.get(i), exhausted.limit());
            assertEquals(new WorldObservations.Work(0, 0), exhausted.work());
        }
        assertEquals(0, callbacks.get());
        assertThrows(IllegalArgumentException.class,
            () -> new WorldObservations.Limits(WorldObservations.MAX_CAPTURE_CELLS + 1, 0, 0));
    }

    @Test
    void outsideFootprintIsRejectedAsAWholeBeforeAnyProviderCall() {
        var calls = new AtomicInteger();
        var domain = new BlockVolume(-16, -16, -16, 16, 16, 16);
        var service = new WorldObservations<>(WORLD, domain, () -> {}, () -> {
            calls.incrementAndGet(); return WORLD;
        }, position -> { calls.incrementAndGet(); return new WorldObservations.Present<>("air"); });
        var result = service.capture(new BlockVolume(0, 15, 0, 1, 17, 1), LIMITS);
        assertInstanceOf(WorldObservations.Outside.class, result);
        assertEquals(0, calls.get());
    }

    @Test
    void emptyVolumesDoNoTraversalEvenWithHugeOtherAxes() {
        var calls = new AtomicInteger();
        var service = service(position -> { calls.incrementAndGet(); return new WorldObservations.Present<>("air"); });
        for (var empty : List.of(
            new BlockVolume(0, Integer.MIN_VALUE, Integer.MIN_VALUE, 0, (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1),
            new BlockVolume(Integer.MIN_VALUE, 0, Integer.MIN_VALUE, (long) Integer.MAX_VALUE + 1, 0, (long) Integer.MAX_VALUE + 1),
            new BlockVolume(Integer.MIN_VALUE, Integer.MIN_VALUE, 0, (long) Integer.MAX_VALUE + 1, (long) Integer.MAX_VALUE + 1, 0))) {
            var known = assertInstanceOf(WorldObservations.Known.class,
                service.capture(empty, new WorldObservations.Limits(0, 0, 0)));
            assertTrue(known.snapshot().values().isEmpty());
            assertEquals(new WorldObservations.Work(0, 1), known.work());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void worldReplacementBeforeOrDuringReadNeverPublishesCapturedValues() {
        var current = new AtomicReference<>(WORLD);
        var next = new OwnerIdentity(WORLD.key(), new UUID(0, 2));
        var reads = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, ALL, () -> {}, current::get, position -> {
            reads.incrementAndGet(); current.set(next); return new WorldObservations.Present<>("air");
        });
        var volume = new BlockVolume(0, 0, 0, 2, 1, 1);
        var result = assertInstanceOf(WorldObservations.Stale.class, service.capture(volume, LIMITS));
        assertEquals(new WorldObservations.Work(1, 2), result.work());
        assertEquals(1, reads.get());
        result = assertInstanceOf(WorldObservations.Stale.class, service.capture(volume, LIMITS));
        assertEquals(new WorldObservations.Work(0, 1), result.work());
        current.set(null);
        assertInstanceOf(WorldObservations.Stale.class, service.capture(volume, LIMITS));
        assertEquals(1, reads.get());
    }

    @Test
    void sameWorldEditsRequireASeparateCaptureAndDoNotRewriteHistory() {
        var state = new AtomicReference<>("air");
        var service = service(position -> new WorldObservations.Present<>(state.get()));
        var cell = BlockVolume.cell(new BlockPosition(0, 0, 0));
        var before = assertInstanceOf(WorldObservations.Known.class, service.capture(cell, LIMITS));
        state.set("stone");
        var after = assertInstanceOf(WorldObservations.Known.class, service.capture(cell, LIMITS));
        assertEquals(before.snapshot().world(), after.snapshot().world());
        assertEquals(List.of("air"), before.snapshot().values());
        assertEquals(List.of("stone"), after.snapshot().values());
    }

    @Test
    void wrongThreadRejectsBeforeProviderAndDoesNotPoisonLaterCapture() {
        var wrong = new AtomicBoolean();
        var calls = new AtomicInteger();
        var service = new WorldObservations<>(WORLD, ALL, () -> {
            if (wrong.get()) throw new IllegalStateException("Wrong thread");
        }, () -> { calls.incrementAndGet(); return WORLD; }, position -> new WorldObservations.Present<>("air"));
        wrong.set(true);
        assertThrows(IllegalStateException.class,
            () -> service.capture(BlockVolume.cell(new BlockPosition(0, 0, 0)), LIMITS));
        assertEquals(0, calls.get());
        wrong.set(false);
        assertInstanceOf(WorldObservations.Known.class,
            service.capture(BlockVolume.cell(new BlockPosition(0, 0, 0)), LIMITS));
    }

    @Test
    void reentryAndOperationalFailurePropagateWithoutLeavingCaptureActive() {
        var holder = new AtomicReference<WorldObservations<String>>();
        var recurse = new AtomicBoolean(true);
        var cell = BlockVolume.cell(new BlockPosition(0, 0, 0));
        var service = service(position -> {
            if (recurse.get()) holder.get().capture(cell, LIMITS);
            return new WorldObservations.Present<>("air");
        });
        holder.set(service);
        assertThrows(IllegalStateException.class, () -> service.capture(cell, LIMITS));
        recurse.set(false);
        assertInstanceOf(WorldObservations.Known.class, service.capture(cell, LIMITS));
        var problem = new IllegalArgumentException("Reader failure");
        var bad = service(position -> { throw problem; });
        assertSame(problem, assertThrows(IllegalArgumentException.class, () -> bad.capture(cell, LIMITS)));
        assertSame(problem, assertThrows(IllegalArgumentException.class, () -> bad.capture(cell, LIMITS)));
    }

    private static WorldObservations<String> service(WorldObservations.Reader<String> reader) {
        return new WorldObservations<>(WORLD, ALL, () -> {}, () -> WORLD, reader);
    }
}
