package dev.orthlib.api.rules;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** Validates the entire tree before any callback; plans have no evaluation cache. */
public final class RulePlan<C> {

    public static final int MAX_NODES = 256;
    public static final int MAX_DEPTH = 32;
    public static final int MAX_LEAVES = 128;

    private final Rule<C> root;

    private RulePlan(Rule<C> root) {
        this.root = root;
    }

    public static <C> RulePlan<C> compile(Rule<C> root) {
        Objects.requireNonNull(root, "root");
        var pending = new ArrayDeque<NodeDepth<C>>();
        pending.push(new NodeDepth<>(root, 1));
        var ids = new HashSet<String>();
        int nodes = 0;
        while (!pending.isEmpty()) {
            var entry = pending.pop();
            if (++nodes > MAX_NODES || entry.depth > MAX_DEPTH) {
                throw new IllegalArgumentException("rule structure exceeds node or depth bound");
            }
            switch (entry.node) {
                case Rule.Leaf<C> leaf -> {
                    if (!ids.add(leaf.id)) throw new IllegalArgumentException("duplicate leaf id: " + leaf.id);
                    if (ids.size() > MAX_LEAVES) throw new IllegalArgumentException("too many leaves");
                }
                case Rule.Junction<C> junction -> {
                    if (nodes + pending.size() + junction.children.size() > MAX_NODES) {
                        throw new IllegalArgumentException("too many node occurrences");
                    }
                    for (int i = junction.children.size() - 1; i >= 0; i--) {
                        pending.push(new NodeDepth<>(junction.children.get(i), entry.depth + 1));
                    }
                }
                case Rule.Negation<C> negation -> pending.push(new NodeDepth<>(negation.child, entry.depth + 1));
                case Rule.Constant<C> ignored -> { }
            }
        }
        return new RulePlan<>(root);
    }

    public RuleEvaluation evaluate(C context) {
        Objects.requireNonNull(context, "context");
        var observations = new ArrayList<RuleEvaluation.Observation>();
        return new RuleEvaluation(evaluate(root, context, observations), observations);
    }

    private RuleState evaluate(Rule<C> rule, C context, List<RuleEvaluation.Observation> observations) {
        return switch (rule) {
            case Rule.Constant<C> constant -> constant.state;
            case Rule.Leaf<C> leaf -> {
                RuleState state;
                try {
                    state = Objects.requireNonNull(leaf.check.apply(context), "leaf returned null");
                } catch (RuntimeException failure) {
                    throw new RuleEvaluationException(leaf.id, failure);
                }
                observations.add(new RuleEvaluation.Observation(leaf.id, state));
                yield state;
            }
            case Rule.Negation<C> negation -> switch (evaluate(negation.child, context, observations)) {
                case PASS -> RuleState.FAIL;
                case FAIL -> RuleState.PASS;
                case UNAVAILABLE -> RuleState.UNAVAILABLE;
            };
            case Rule.Junction<C> junction -> {
                boolean unavailable = false;
                RuleState decisive = junction.all ? RuleState.FAIL : RuleState.PASS;
                RuleState result = junction.all ? RuleState.PASS : RuleState.FAIL;
                for (Rule<C> child : junction.children) {
                    RuleState state = evaluate(child, context, observations);
                    if (state == decisive) {
                        result = decisive;
                        unavailable = false;
                        break;
                    }
                    unavailable |= state == RuleState.UNAVAILABLE;
                }
                yield unavailable ? RuleState.UNAVAILABLE : result;
            }
        };
    }

    private record NodeDepth<C>(Rule<C> node, int depth) { }
}
