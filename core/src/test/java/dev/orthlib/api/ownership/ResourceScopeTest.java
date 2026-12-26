package dev.orthlib.api.ownership;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class ResourceScopeTest {

    @Test
    void closesInReverseOrderAndReleasesEarlyLeaseOnlyOnce() throws Exception {
        var visits = new ArrayList<String>();
        var scope = new ResourceScope(() -> { });
        var first = scope.own(() -> visits.add("first"));
        var second = scope.own(() -> visits.add("second"));
        var third = scope.own(() -> visits.add("third"));
        assertEquals(new ResourceScope.Snapshot(false, 3), scope.snapshot());
        second.close();
        second.close();
        assertEquals(List.of("second"), visits);
        assertTrue(second.released());
        assertFalse(first.released());
        assertFalse(third.released());
        scope.close();
        scope.close();
        first.close();
        third.close();
        assertEquals(List.of("second", "third", "first"), visits);
        assertEquals(new ResourceScope.Snapshot(true, 0), scope.snapshot());
        assertTrue(first.released());
        assertTrue(third.released());
    }

    @Test
    void resourceEqualityDoesNotMergeDifferentOwnershipAndDuplicateIdentityIsRejected() throws Exception {
        var visits = new ArrayList<Integer>();
        var first = new EqualResource(1, visits);
        var second = new EqualResource(2, visits);
        assertEquals(first, second);
        var scope = new ResourceScope(() -> { });
        var firstLease = scope.own(first);
        assertThrows(IllegalArgumentException.class, () -> scope.own(first));
        var secondLease = scope.own(second);
        firstLease.close();
        firstLease.close();
        assertEquals(1, scope.snapshot().ownedResources());
        assertFalse(secondLease.released());
        scope.close();
        assertEquals(List.of(1, 2), visits);
    }

    @Test
    void failedAdoptionAfterCloseDoesNotReleaseCallersResource() throws Exception {
        var scope = new ResourceScope(() -> { });
        scope.close();
        var releases = new AtomicInteger();
        AutoCloseable callerOwned = releases::incrementAndGet;
        assertThrows(IllegalStateException.class, () -> scope.own(callerOwned));
        assertEquals(0, releases.get());
        callerOwned.close();
        assertEquals(1, releases.get());
    }

    @Test
    void finalCloseDetachesAllLeasesBeforeAnyCallbackAndAttemptsIndependentFailures() {
        var scope = new ResourceScope(() -> { });
        var visits = new ArrayList<String>();
        var firstFailure = new IOException("third release");
        var laterFailure = new IllegalStateException("second release");
        var first = scope.own(() -> visits.add("first"));
        var second = scope.own(() -> { visits.add("second"); throw laterFailure; });
        var third = scope.own(() -> {
            assertEquals(new ResourceScope.Snapshot(true, 0), scope.snapshot());
            assertTrue(first.released());
            assertTrue(second.released());
            visits.add("third");
            throw firstFailure;
        });
        var failure = assertThrows(ResourceScope.CleanupException.class, scope::close);
        assertEquals(new ResourceScope.Snapshot(true, 0), failure.snapshot());
        assertSame(firstFailure, failure.getCause());
        assertArrayEquals(new Throwable[] { laterFailure }, firstFailure.getSuppressed());
        assertEquals(List.of("third", "second", "first"), visits);
        assertTrue(third.released());
        assertDoesNotThrow(scope::close);
        assertDoesNotThrow(third::close);
        assertEquals(3, visits.size());
    }

    @Test
    void earlyCleanupFailureDetachesItsLeaseAndLeavesOtherOwnershipIntact() throws Exception {
        var scope = new ResourceScope(() -> { });
        var releases = new AtomicInteger();
        var failing = scope.own(() -> { releases.incrementAndGet(); throw new IOException("release"); });
        var remaining = scope.own(releases::incrementAndGet);
        var failure = assertThrows(ResourceScope.CleanupException.class, failing::close);
        assertEquals(new ResourceScope.Snapshot(false, 1), failure.snapshot());
        assertTrue(failing.released());
        assertFalse(remaining.released());
        failing.close();
        assertEquals(1, releases.get());
        scope.close();
        assertEquals(2, releases.get());
    }

    @Test
    void fatalCleanupPreservesItsIdentityAndStillAttemptsOtherResources() {
        var scope = new ResourceScope(() -> { });
        var visits = new ArrayList<Integer>();
        var ordinary = new IOException("ordinary");
        var fatal = new AssertionError("fatal");
        var laterFatal = new LinkageError("later fatal");
        scope.own(() -> { visits.add(1); throw laterFatal; });
        scope.own(() -> visits.add(2));
        scope.own(() -> { visits.add(3); throw fatal; });
        scope.own(() -> { visits.add(4); throw ordinary; });
        assertSame(fatal, assertThrows(AssertionError.class, scope::close));
        assertEquals(List.of(4, 3, 2, 1), visits);
        assertArrayEquals(new Throwable[] { ordinary, laterFatal }, fatal.getSuppressed());
        assertEquals(new ResourceScope.Snapshot(true, 0), scope.snapshot());
        assertDoesNotThrow(scope::close);
    }

    @Test
    void repeatedFailureInstanceDoesNotSuppressItself() {
        var scope = new ResourceScope(() -> { });
        var failure = new IOException("shared");
        scope.own(() -> { throw failure; });
        scope.own(() -> { throw failure; });
        var result = assertThrows(ResourceScope.CleanupException.class, scope::close);
        assertSame(failure, result.getCause());
        assertEquals(0, failure.getSuppressed().length);
    }

    @Test
    void threadChecksPrecedeAdoptionReadsAndEvenIdempotentRelease() throws Exception {
        var allowed = new AtomicBoolean(true);
        Runnable check = () -> { if (!allowed.get()) throw new IllegalStateException("wrong thread"); };
        var scope = new ResourceScope(check);
        var releases = new AtomicInteger();
        var lease = scope.own(releases::incrementAndGet);
        allowed.set(false);
        assertThrows(IllegalStateException.class, () -> scope.own(releases::incrementAndGet));
        assertThrows(IllegalStateException.class, scope::snapshot);
        assertThrows(IllegalStateException.class, lease::released);
        assertThrows(IllegalStateException.class, lease::close);
        assertThrows(IllegalStateException.class, scope::close);
        assertEquals(0, releases.get());
        allowed.set(true);
        assertEquals(new ResourceScope.Snapshot(false, 1), scope.snapshot());
        lease.close();
        scope.close();
        allowed.set(false);
        assertThrows(IllegalStateException.class, lease::close);
        assertThrows(IllegalStateException.class, scope::close);
        assertEquals(1, releases.get());
    }

    @Test
    void rejectsReentrantOwnershipChangesButAllowsReadAndOneShotClose() throws Exception {
        var scope = new ResourceScope(() -> { });
        var leaseHolder = new ResourceScope.Lease[1];
        var unexpected = new AtomicInteger();
        leaseHolder[0] = scope.own(() -> {
            assertEquals(new ResourceScope.Snapshot(false, 0), scope.snapshot());
            assertTrue(leaseHolder[0].released());
            leaseHolder[0].close();
            assertThrows(IllegalStateException.class, () -> scope.own(unexpected::incrementAndGet));
            assertThrows(IllegalStateException.class, scope::close);
        });
        leaseHolder[0].close();
        assertEquals(0, unexpected.get());
        scope.own(scope::close);
        scope.close();
        assertEquals(new ResourceScope.Snapshot(true, 0), scope.snapshot());
    }

    @Test
    void rejectsInvalidArgumentsAndImpossibleSnapshots() {
        assertThrows(NullPointerException.class, () -> new ResourceScope(null));
        var scope = new ResourceScope(() -> { });
        assertThrows(NullPointerException.class, () -> scope.own(null));
        assertThrows(IllegalArgumentException.class, () -> new ResourceScope.Snapshot(false, -1));
        assertThrows(IllegalArgumentException.class, () -> new ResourceScope.Snapshot(true, 1));
    }

    private record EqualResource(int identity, List<Integer> releases) implements AutoCloseable {

        @Override public void close() { releases.add(identity); }
        @Override public boolean equals(Object other) { return other instanceof EqualResource; }
        @Override public int hashCode() { return 0; }
    }
}
