package dev.orthlib.api.world;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class NonLoadingBlockViewTest {

    private final WorldBounds bounds = new WorldBounds(new VerticalBounds(-1664, 384), -32, -32, 32, 32);

    @Test
    void knownAirIsDistinctFromMissingDataAndOutsideCells() {
        Map<BlockPosition, String> resident = new HashMap<>();
        BlockPosition air = new BlockPosition(0, 0, 0);
        BlockPosition solid = new BlockPosition(0, -1664, 0);
        resident.put(air, "air");
        resident.put(solid, "stone");
        AtomicInteger reads = new AtomicInteger();
        var view = new NonLoadingBlockView<>(bounds, () -> {}, position -> {
            reads.incrementAndGet();
            return Optional.ofNullable(resident.get(position));
        });
        assertEquals(new BlockObservation.Known<>("air"), view.observe(air));
        assertEquals(new BlockObservation.Known<>("stone"), view.observe(solid));
        assertInstanceOf(BlockObservation.Unavailable.class, view.observe(new BlockPosition(0, 16, 0)));
        assertEquals(3, reads.get());
        for (BlockPosition outside : new BlockPosition[] {new BlockPosition(0, 384, 0),
                new BlockPosition(0, -1665, 0), new BlockPosition(32, 0, 0)}) {
            assertInstanceOf(BlockObservation.OutsideBounds.class, view.observe(outside));
        }
        assertEquals(3, reads.get(), "outside cells cannot admit the reader");
        resident.remove(air);
        assertInstanceOf(BlockObservation.Unavailable.class, view.observe(air), "no stale state cache");
    }

    @Test
    void wrongThreadFailsBeforeReadingEvenForOutsideCells() throws Exception {
        Thread owner = Thread.currentThread();
        AtomicInteger reads = new AtomicInteger();
        var view = new NonLoadingBlockView<>(bounds, () -> {
            if (Thread.currentThread() != owner) throw new IllegalStateException("wrong thread");
        }, position -> {
            reads.incrementAndGet();
            return Optional.of("air");
        });
        try (var worker = Executors.newSingleThreadExecutor()) {
            for (BlockPosition position : new BlockPosition[] {new BlockPosition(0, 0, 0),
                    new BlockPosition(0, 384, 0)}) {
                var future = worker.submit(() -> view.observe(position));
                var failure = assertThrows(ExecutionException.class, future::get);
                assertInstanceOf(IllegalStateException.class, failure.getCause());
            }
        }
        assertEquals(0, reads.get());
        assertEquals(new BlockObservation.Known<>("air"), view.observe(new BlockPosition(0, 0, 0)));
    }

    @Test
    void retiredOwnerAndReaderFailuresPropagateWithoutRetryOrFallback() {
        AtomicInteger reads = new AtomicInteger();
        var retired = new NonLoadingBlockView<String>(bounds, () -> {
            throw new IllegalStateException("retired world");
        }, position -> {
            reads.incrementAndGet();
            return Optional.of("air");
        });
        assertThrows(IllegalStateException.class, () -> retired.observe(new BlockPosition(0, 0, 0)));
        assertEquals(0, reads.get());
        RuntimeException failure = new IllegalStateException("owner failure");
        var broken = new NonLoadingBlockView<String>(bounds, () -> {}, position -> {
            reads.incrementAndGet();
            throw failure;
        });
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> broken.observe(new BlockPosition(0, 0, 0))));
        assertEquals(1, reads.get());
    }

    @Test
    void malformedCallbacksAndNullStatesAreRejected() {
        assertThrows(NullPointerException.class, () -> new BlockObservation.Known<>(null));
        assertThrows(NullPointerException.class, () -> new NonLoadingBlockView<String>(null, () -> {}, p -> Optional.empty()));
        assertThrows(NullPointerException.class, () -> new NonLoadingBlockView<String>(bounds, null, p -> Optional.empty()));
        assertThrows(NullPointerException.class, () -> new NonLoadingBlockView<String>(bounds, () -> {}, null));
        var view = new NonLoadingBlockView<String>(bounds, () -> {}, p -> null);
        assertThrows(NullPointerException.class, () -> view.observe(new BlockPosition(0, 0, 0)));
        assertThrows(NullPointerException.class, () -> view.observe(null));
        assertSame(bounds, view.bounds());
    }
}
