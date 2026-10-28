package dev.orthlib.api.quantity;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OwnedRemainderTest {
    @Test void exactLongConservationAcrossPartialTransfers() {
        var owned = new OwnedRemainder<>(() -> {}, new Quantity<>("water", Long.MAX_VALUE));
        assertEquals(Long.MAX_VALUE - 7, owned.offer(q -> 7).lastKnown().amount());
        assertEquals(Long.MAX_VALUE - 7, owned.offer(q -> 0).lastKnown().amount());
        assertEquals(OwnedRemainder.State.COMPLETE, owned.offer(Quantity::amount).state());
        owned.offer(q -> { fail("zero must skip sink"); return 0; });
    }
    @Test void uncertainSinkCannotBeRetriedWithoutAuthoritativeReconciliation() {
        var owned = new OwnedRemainder<>(() -> {}, new Quantity<>("item", 10));
        long[] actual = {10};
        var failed = owned.offer(q -> { actual[0] -= 4; throw new IllegalStateException(); });
        assertEquals(OwnedRemainder.State.UNCERTAIN, failed.state());
        assertEquals(10, failed.lastKnown().amount());
        assertThrows(IllegalStateException.class, () -> owned.offer(q -> 0));
        assertThrows(IllegalArgumentException.class, () -> owned.reconcile(11));
        owned.reconcile(actual[0]);
        assertEquals(6, owned.offer(q -> 0).lastKnown().amount());
        assertEquals(OwnedRemainder.State.COMPLETE, owned.offer(q -> { actual[0] -= q.amount(); return q.amount(); }).state());
        assertEquals(0, actual[0]);
    }
    @Test void invalidAcceptanceNeverCreatesNegativeOrIncreasedBalance() {
        for (long answer : new long[] {-1, 11, Long.MAX_VALUE}) {
            var owned = new OwnedRemainder<>(() -> {}, new Quantity<>("item", 10));
            assertEquals(OwnedRemainder.Cause.INVALID_ACCEPTANCE, owned.offer(q -> answer).cause());
            assertEquals(10, owned.snapshot().lastKnown().amount());
        }
        assertThrows(IllegalArgumentException.class, () -> new Quantity<>("item", -1));
    }
    @Test void caughtReentryStillPoisonsTheOuterOffer() {
        var owned = new OwnedRemainder<>(() -> {}, new Quantity<>("item", 10));
        var result = owned.offer(q -> {
            assertThrows(IllegalStateException.class, () -> owned.offer(inner -> 1));
            assertThrows(IllegalStateException.class, () -> owned.reconcile(0));
            return 10;
        });
        assertEquals(OwnedRemainder.Cause.REENTRANT, result.cause());
        assertEquals(10, result.lastKnown().amount());
    }
    @Test void fatalErrorPropagatesAndRetainsUncertainty() {
        var owned = new OwnedRemainder<>(() -> {}, new Quantity<>("item", 1));
        Error error = new AssertionError();
        assertSame(error, assertThrows(AssertionError.class, () -> owned.offer(q -> { throw error; })));
        assertEquals(OwnedRemainder.Cause.FATAL_ERROR, owned.snapshot().cause());
    }
    @Test void threadCheckPrecedesSinkOrReconciliation() {
        boolean[] allowed = {true};
        var owned = new OwnedRemainder<>(() -> { if (!allowed[0]) throw new IllegalStateException(); }, new Quantity<>("item", 1));
        allowed[0] = false;
        assertThrows(IllegalStateException.class, owned::snapshot);
        assertThrows(IllegalStateException.class, () -> owned.offer(q -> { fail("wrong thread"); return 0; }));
        assertThrows(IllegalStateException.class, () -> owned.reconcile(0));
        allowed[0] = true; assertEquals(1, owned.snapshot().lastKnown().amount());
    }
}
