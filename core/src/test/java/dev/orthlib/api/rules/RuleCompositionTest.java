package dev.orthlib.api.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.rules.RuleState.*;
import static org.junit.jupiter.api.Assertions.*;

final class RuleCompositionTest {

    @Test
    void allAndAnyCoverEveryPairOfEvidenceStates() {
        for (var left : RuleState.values()) {
            for (var right : RuleState.values()) {
                RuleState all = left == FAIL || right == FAIL ? FAIL :
                        left == UNAVAILABLE || right == UNAVAILABLE ? UNAVAILABLE : PASS;
                RuleState any = left == PASS || right == PASS ? PASS :
                        left == UNAVAILABLE || right == UNAVAILABLE ? UNAVAILABLE : FAIL;
                var children = List.of(Rule.constant(left), Rule.constant(right));
                assertEquals(all, evaluate(Rule.all(children)).state());
                assertEquals(any, evaluate(Rule.any(children)).state());
            }
        }
    }

    @Test
    void knownPassWinsAfterUnavailableWithoutEvaluatingLaterBranches() {
        var calls = new ArrayList<String>();
        var result = evaluate(Rule.any(List.of(leaf("unknown", UNAVAILABLE, calls),
                leaf("yes", PASS, calls), leaf("unused", FAIL, calls))));
        assertEquals(PASS, result.state());
        assertEquals(List.of("unknown", "yes"), calls);
        assertEquals(List.of(new RuleEvaluation.Observation("unknown", UNAVAILABLE),
                new RuleEvaluation.Observation("yes", PASS)), result.observations());
    }

    @Test
    void knownFailureWinsAfterUnavailableInAll() {
        var calls = new ArrayList<String>();
        var result = evaluate(Rule.all(List.of(leaf("unknown", UNAVAILABLE, calls),
                leaf("no", FAIL, calls), leaf("unused", PASS, calls))));
        assertEquals(FAIL, result.state());
        assertEquals(List.of("unknown", "no"), calls);
    }

    @Test
    void inversionPreservesUnavailableAndEmptyJunctionsHaveIdentities() {
        assertEquals(UNAVAILABLE, evaluate(Rule.not(Rule.constant(UNAVAILABLE))).state());
        assertEquals(FAIL, evaluate(Rule.not(Rule.constant(PASS))).state());
        assertEquals(PASS, evaluate(Rule.not(Rule.constant(FAIL))).state());
        assertEquals(PASS, evaluate(Rule.all(List.of())).state());
        assertEquals(FAIL, evaluate(Rule.any(List.of())).state());
    }

    @Test
    void nestedOrderIsStableAndNoLeafGroupingOccurs() {
        var calls = new ArrayList<String>();
        var rule = Rule.all(List.of(leaf("first", PASS, calls),
                Rule.not(Rule.any(List.of(leaf("second", FAIL, calls), leaf("third", FAIL, calls)))),
                leaf("fourth", PASS, calls)));
        assertEquals(PASS, evaluate(rule).state());
        assertEquals(List.of("first", "second", "third", "fourth"), calls);
    }

    @Test
    void childListsAndObservationListsAreOwned() {
        var children = new ArrayList<Rule<Object>>();
        children.add(Rule.leaf("saved", ignored -> PASS));
        var rule = Rule.all(children);
        children.clear();
        var evaluation = evaluate(rule);
        assertEquals(1, evaluation.observations().size());
        assertThrows(UnsupportedOperationException.class, evaluation.observations()::clear);
    }

    @Test
    void plansDoNotCacheAcrossContextsOrEvaluations() {
        var calls = new AtomicInteger();
        Rule<Integer> rule = Rule.leaf("count", value -> {
            calls.incrementAndGet();
            return value > 0 ? PASS : FAIL;
        });
        var plan = RulePlan.compile(rule);
        assertEquals(PASS, plan.evaluate(1).state());
        assertEquals(FAIL, plan.evaluate(0).state());
        assertEquals(2, calls.get());
    }

    @Test
    void brokenCallbacksAreDistinctFromUnavailable() {
        var cause = new UnsupportedOperationException("private details");
        var exception = assertThrows(RuleEvaluationException.class,
                () -> evaluate(Rule.leaf("broken", ignored -> { throw cause; })));
        assertEquals("broken", exception.leafId());
        assertSame(cause, exception.getCause());
        assertThrows(RuleEvaluationException.class, () -> evaluate(Rule.leaf("null", ignored -> null)));
    }

    @Test
    void fatalErrorsPropagateUnchanged() {
        var fatal = new AssertionError("fatal");
        assertSame(fatal, assertThrows(AssertionError.class,
                () -> evaluate(Rule.leaf("fatal", ignored -> { throw fatal; }))));
    }

    private static Rule<Object> leaf(String id, RuleState state, List<String> calls) {
        return Rule.leaf(id, ignored -> {
            calls.add(id);
            return state;
        });
    }

    private static RuleEvaluation evaluate(Rule<Object> rule) {
        return RulePlan.compile(rule).evaluate(new Object());
    }
}
