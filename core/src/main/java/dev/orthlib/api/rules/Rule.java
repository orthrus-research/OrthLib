package dev.orthlib.api.rules;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Immutable structure. Leaf functions must observe context without causing effects. */
public sealed interface Rule<C> permits Rule.Leaf, Rule.Junction, Rule.Negation, Rule.Constant {

    static <C> Rule<C> leaf(String id, Function<? super C, RuleState> check) {
        if (id == null || id.isBlank() || id.length() > 128 || id.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("leaf id must be 1..128 non-control characters and not blank");
        }
        return new Leaf<>(id, Objects.requireNonNull(check, "check"));
    }

    static <C> Rule<C> all(List<? extends Rule<C>> children) {
        return new Junction<>(true, children);
    }

    static <C> Rule<C> any(List<? extends Rule<C>> children) {
        return new Junction<>(false, children);
    }

    static <C> Rule<C> not(Rule<C> child) {
        return new Negation<>(Objects.requireNonNull(child, "child"));
    }

    static <C> Rule<C> constant(RuleState state) {
        return new Constant<>(Objects.requireNonNull(state, "state"));
    }

    final class Leaf<C> implements Rule<C> {
        final String id;
        final Function<? super C, RuleState> check;

        private Leaf(String id, Function<? super C, RuleState> check) {
            this.id = id;
            this.check = check;
        }
    }

    final class Junction<C> implements Rule<C> {
        final boolean all;
        final List<Rule<C>> children;

        private Junction(boolean all, List<? extends Rule<C>> children) {
            Objects.requireNonNull(children, "children");
            if (children.size() > RulePlan.MAX_NODES) throw new IllegalArgumentException("too many children");
            this.all = all;
            this.children = List.copyOf(children);
        }
    }

    final class Negation<C> implements Rule<C> {
        final Rule<C> child;

        private Negation(Rule<C> child) {
            this.child = child;
        }
    }

    final class Constant<C> implements Rule<C> {
        final RuleState state;

        private Constant(RuleState state) {
            this.state = state;
        }
    }
}
