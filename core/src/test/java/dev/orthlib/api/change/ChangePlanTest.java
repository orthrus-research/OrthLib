package dev.orthlib.api.change;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ChangePlanTest {
    private static PreparedChange change(boolean current, Runnable apply, Runnable rollback) {
        return new PreparedChange() {
            public boolean isCurrent() { return current; }
            public void apply() { apply.run(); }
            public void rollback() { rollback.run(); }
        };
    }
    @Test void staleOrDeniedRejectsBeforeAnyEffect() {
        AtomicInteger calls = new AtomicInteger();
        var first = change(true, calls::incrementAndGet, calls::decrementAndGet);
        var stale = change(false, calls::incrementAndGet, calls::decrementAndGet);
        assertEquals(ChangePlan.Outcome.REJECTED, new ChangePlan(() -> {}, List.of(), List.of(first, stale)).execute().outcome());
        assertEquals(ChangePlan.Outcome.REJECTED, new ChangePlan(() -> {}, List.of(() -> false), List.of(first)).execute().outcome());
        assertEquals(0, calls.get());
    }
    @Test void restoresPartialFailureInReverseOrderAndContinuesAfterRollbackFailure() {
        List<String> calls = new ArrayList<>();
        var a = change(true, () -> calls.add("apply-a"), () -> calls.add("undo-a"));
        var b = change(true, () -> { calls.add("apply-b"); throw new IllegalArgumentException(); },
                () -> { calls.add("undo-b"); throw new IllegalStateException(); });
        var result = new ChangePlan(() -> {}, List.of(), List.of(a, b)).execute();
        assertEquals(List.of("apply-a", "apply-b", "undo-b", "undo-a"), calls);
        assertEquals(ChangePlan.Outcome.ROLLBACK_INCOMPLETE, result.outcome());
        assertEquals(2, result.entered()); assertEquals(1, result.completed());
        assertEquals(2, result.failures().size());
    }
    @Test void successfulRollbackIncludesFailingChange() {
        AtomicInteger value = new AtomicInteger();
        var c = change(true, () -> { value.set(42); throw new IllegalStateException(); }, () -> value.set(0));
        assertEquals(ChangePlan.Outcome.ROLLED_BACK, new ChangePlan(() -> {}, List.of(), List.of(c)).execute().outcome());
        assertEquals(0, value.get());
    }
    @Test void ownsPlanListsAndIsOneShot() {
        List<PreparedChange> changes = new ArrayList<>();
        AtomicInteger value = new AtomicInteger();
        changes.add(change(true, value::incrementAndGet, value::decrementAndGet));
        var plan = new ChangePlan(() -> {}, List.of(), changes); changes.clear();
        assertEquals(ChangePlan.Outcome.APPLIED, plan.execute().outcome());
        assertThrows(IllegalStateException.class, plan::execute); assertEquals(1, value.get());
    }
    @Test void threadCheckPrecedesConsumption() {
        boolean[] allowed = {true};
        var plan = new ChangePlan(() -> { if (!allowed[0]) throw new IllegalStateException(); }, List.of(), List.of());
        allowed[0] = false; assertThrows(IllegalStateException.class, plan::execute);
        allowed[0] = true; assertEquals(ChangePlan.Outcome.APPLIED, plan.execute().outcome());
    }
    @Test void preflightFailuresAreLocalDiagnosticsAndFatalErrorsPropagate() {
        var plan = new ChangePlan(() -> {}, List.of(() -> { throw new IllegalArgumentException("guard"); }), List.of());
        var result = plan.execute();
        assertEquals(ChangePlan.Phase.GUARD, result.failures().getFirst().phase());
        Error fatal = new AssertionError("fatal");
        var fatalPlan = new ChangePlan(() -> {}, List.of(), List.of(change(true, () -> { throw fatal; }, () -> fail("no fatal recovery guarantee"))));
        assertSame(fatal, assertThrows(AssertionError.class, fatalPlan::execute));
        assertThrows(IllegalStateException.class, fatalPlan::execute);
    }
    @Test void reentryCannotApplyTwiceAndBoundsAreEnforced() {
        ChangePlan[] reference = new ChangePlan[1];
        reference[0] = new ChangePlan(() -> {}, List.of(), List.of(change(true, () -> reference[0].execute(), () -> {})));
        assertEquals(ChangePlan.Outcome.ROLLED_BACK, reference[0].execute().outcome());
        assertThrows(IllegalArgumentException.class, () -> new ChangePlan(() -> {}, java.util.Collections.nCopies(257, () -> true), List.of()));
    }
    @Test void rejectsDuplicatePreparedIdentityBeforeCallbacksButAcceptsDistinctEqualValues() {
        AtomicInteger calls = new AtomicInteger();
        class EqualChange implements PreparedChange {
            public boolean isCurrent() { calls.incrementAndGet(); return true; }
            public void apply() { calls.incrementAndGet(); }
            public void rollback() { calls.incrementAndGet(); }
            @Override public boolean equals(Object other) { return other instanceof EqualChange; }
            @Override public int hashCode() { return 1; }
        }
        var first = new EqualChange();
        assertThrows(IllegalArgumentException.class, () -> new ChangePlan(() -> {}, List.of(), List.of(first, first)));
        assertEquals(0, calls.get());
        assertEquals(ChangePlan.Outcome.APPLIED, new ChangePlan(() -> {}, List.of(), List.of(first, new EqualChange())).execute().outcome());
        assertEquals(4, calls.get());
    }
}
