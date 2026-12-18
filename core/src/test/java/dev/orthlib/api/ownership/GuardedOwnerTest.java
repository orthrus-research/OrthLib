package dev.orthlib.api.ownership;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class GuardedOwnerTest {

    @Test
    void logicalIdentityDoesNotConferIncarnationOrRevisionFreshness() {
        var first = new GuardedOwner("test:screen", () -> { });
        var replacement = new GuardedOwner("test:screen", () -> { });
        var observed = first.observe();
        assertEquals(observed.owner().key(), replacement.observe().owner().key());
        assertNotEquals(observed.owner().incarnation(), replacement.observe().owner().incarnation());
        assertEquals(GuardedOwner.Match.STALE_OWNER, replacement.match(observed));
        first.invalidate();
        assertEquals(GuardedOwner.Match.STALE_REVISION, first.match(observed));
        assertEquals(GuardedOwner.Match.CURRENT, first.match(first.observe()));
    }

    @Test
    void staleClosedAndDeniedEntriesNeverInvokeMutation() {
        var owner = new GuardedOwner("test:owner", () -> { });
        var other = new GuardedOwner("test:other", () -> { });
        var checks = new AtomicInteger();
        var mutations = new AtomicInteger();
        var observed = owner.observe();
        assertEquals(GuardedOwner.ActionOutcome.STALE_OWNER,
            owner.execute(other.observe(), () -> { checks.incrementAndGet(); return true; }, mutations::incrementAndGet));
        owner.invalidate();
        assertEquals(GuardedOwner.ActionOutcome.STALE_REVISION,
            owner.execute(observed, () -> { checks.incrementAndGet(); return true; }, mutations::incrementAndGet));
        var current = owner.observe();
        assertEquals(GuardedOwner.ActionOutcome.DENIED,
            owner.execute(current, () -> { checks.incrementAndGet(); return false; }, mutations::incrementAndGet));
        assertEquals(current, owner.observe());
        owner.close();
        assertEquals(GuardedOwner.ActionOutcome.CLOSED,
            owner.execute(current, () -> { checks.incrementAndGet(); return true; }, mutations::incrementAndGet));
        assertEquals(1, checks.get());
        assertEquals(0, mutations.get());
        owner.close();
        assertThrows(IllegalStateException.class, owner::observe);
        assertThrows(IllegalStateException.class, owner::invalidate);
    }

    @Test
    void admittedMutationInvalidatesBeforeCallbackEvenWhenItThrows() {
        var owner = new GuardedOwner("test:owner", () -> { });
        var observed = owner.observe();
        var failure = new IllegalArgumentException("partial consumer mutation");
        assertSame(failure, assertThrows(IllegalArgumentException.class, () -> owner.execute(observed, () -> true, () -> {
            assertEquals(GuardedOwner.Match.STALE_REVISION, owner.match(observed));
            assertEquals(1, owner.observe().revision());
            throw failure;
        })));
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, owner.execute(owner.observe(), () -> true, () -> { }));
        assertEquals(2, owner.observe().revision());
    }

    @Test
    void failedContextAndFatalMutationRestoreEntryState() {
        var owner = new GuardedOwner("test:owner", () -> { });
        var before = owner.observe();
        var failure = new AssertionError("consumer fatal");
        assertSame(failure, assertThrows(AssertionError.class,
            () -> owner.execute(before, () -> { throw failure; }, () -> fail("mutation"))));
        assertEquals(before, owner.observe());
        assertSame(failure, assertThrows(AssertionError.class,
            () -> owner.execute(before, () -> true, () -> { throw failure; })));
        assertEquals(1, owner.observe().revision());
        owner.invalidate();
        assertEquals(2, owner.observe().revision());
    }

    @Test
    void reentrantOwnershipMutationsAreRejectedWithoutHidingTheOuterEffect() {
        var owner = new GuardedOwner("test:owner", () -> { });
        var before = owner.observe();
        assertThrows(IllegalStateException.class,
            () -> owner.execute(before, () -> { owner.invalidate(); return true; }, () -> fail("mutation")));
        assertEquals(before, owner.observe());
        assertThrows(IllegalStateException.class, () -> owner.execute(before, () -> true, owner::close));
        assertEquals(1, owner.observe().revision());
        assertEquals(GuardedOwner.ActionOutcome.APPLIED, owner.execute(owner.observe(), () -> true, () -> {
            assertThrows(IllegalStateException.class, () -> owner.execute(owner.observe(), () -> true, () -> { }));
        }));
    }

    @Test
    void threadCheckPrecedesEveryOwnerEffectIncludingClose() {
        var allowed = new AtomicBoolean(true);
        Runnable check = () -> { if (!allowed.get()) throw new IllegalStateException("wrong thread"); };
        var owner = new GuardedOwner("test:owner", check);
        var observed = owner.observe();
        allowed.set(false);
        assertThrows(IllegalStateException.class, owner::observe);
        assertThrows(IllegalStateException.class, () -> owner.match(observed));
        assertThrows(IllegalStateException.class, owner::invalidate);
        assertThrows(IllegalStateException.class, owner::close);
        assertThrows(IllegalStateException.class,
            () -> owner.execute(observed, () -> fail("context"), () -> fail("mutation")));
        allowed.set(true);
        assertEquals(observed, owner.observe());
        owner.close();
        allowed.set(false);
        assertThrows(IllegalStateException.class, owner::close);
    }

    @Test
    void revisionOverflowDoesNotInvokeMutationOrWrapToAnOldObservation() {
        var identity = new OwnerIdentity("test:owner", UUID.randomUUID());
        var owner = new GuardedOwner(identity, Long.MAX_VALUE - 1, () -> { });
        assertEquals(Long.MAX_VALUE, owner.invalidate().revision());
        var observed = owner.observe();
        assertThrows(ArithmeticException.class, owner::invalidate);
        assertThrows(ArithmeticException.class,
            () -> owner.execute(observed, () -> true, () -> fail("mutation")));
        assertEquals(observed, owner.observe());
        owner.close();
    }

    @Test
    void observationDataRejectsInvalidIdentifiersAndRevisions() {
        var uuid = UUID.randomUUID();
        assertDoesNotThrow(() -> new OwnerIdentity("x:" + "a".repeat(126), uuid));
        assertThrows(IllegalArgumentException.class, () -> new OwnerIdentity("x:" + "a".repeat(127), uuid));
        for (String key : new String[] { "", "unqualified", "X:a", ":x", "x:", "x:a b" }) {
            assertThrows(IllegalArgumentException.class, () -> new OwnerIdentity(key, uuid));
        }
        assertThrows(NullPointerException.class, () -> new OwnerIdentity("test:owner", null));
        assertThrows(IllegalArgumentException.class,
            () -> new ObservedHandle(new OwnerIdentity("test:owner", uuid), -1));
    }
}
