package dev.orthlib.api.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static dev.orthlib.api.rules.RuleState.PASS;
import static org.junit.jupiter.api.Assertions.*;

final class RuleBoundsTest {

    @Test
    void duplicateIdsInSkippedBranchesRejectBeforeAnyCallback() {
        var calls = new AtomicInteger();
        Rule<Object> same = Rule.leaf("same", ignored -> {
            calls.incrementAndGet();
            return PASS;
        });
        var rule = Rule.any(List.of(Rule.constant(PASS), same, same));
        assertThrows(IllegalArgumentException.class, () -> RulePlan.compile(rule));
        assertEquals(0, calls.get());
    }

    @Test
    void leafBoundAdmits128AndRejects129() {
        var children = new ArrayList<Rule<Object>>();
        for (int i = 0; i < 128; i++) children.add(Rule.leaf("leaf" + i, ignored -> PASS));
        assertEquals(128, RulePlan.compile(Rule.all(children)).evaluate(new Object()).observations().size());
        children.add(Rule.leaf("overflow", ignored -> PASS));
        assertThrows(IllegalArgumentException.class, () -> RulePlan.compile(Rule.all(children)));
    }

    @Test
    void depthBoundAdmits32AndRejects33() {
        Rule<Object> rule = Rule.constant(PASS);
        for (int i = 1; i < 32; i++) rule = Rule.not(rule);
        RulePlan.compile(rule);
        Rule<Object> overflow = Rule.not(rule);
        assertThrows(IllegalArgumentException.class, () -> RulePlan.compile(overflow));
    }

    @Test
    void nodeBoundCountsOccurrencesRatherThanSharedIdentity() {
        Rule<Object> shared = Rule.constant(PASS);
        RulePlan.compile(Rule.all(Collections.nCopies(255, shared)));
        assertThrows(IllegalArgumentException.class,
                () -> RulePlan.compile(Rule.all(Collections.nCopies(256, shared))));
        assertThrows(IllegalArgumentException.class, () -> Rule.all(Collections.nCopies(257, shared)));
    }

    @Test
    void repeatedSubtreesDoNotBypassOccurrenceLimits() {
        Rule<Object> shared = Rule.all(Collections.nCopies(128, Rule.constant(PASS)));
        assertThrows(IllegalArgumentException.class, () -> RulePlan.compile(Rule.all(List.of(shared, shared))));
    }

    @Test
    void invalidIdsAndNullStructureRejectBeforeEvaluation() {
        for (var id : List.of("", " ", "line\nbreak", "\u007f", "x".repeat(129))) {
            assertThrows(IllegalArgumentException.class, () -> Rule.leaf(id, ignored -> PASS));
        }
        Rule.leaf("x".repeat(128), ignored -> PASS);
        assertThrows(NullPointerException.class, () -> RulePlan.compile(null));
        assertThrows(NullPointerException.class, () -> Rule.not(null));
        assertThrows(NullPointerException.class, () -> Rule.all(Collections.singletonList(null)));
    }
}
