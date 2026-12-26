package dev.orthlib.api.rules;

import java.util.List;
import java.util.Objects;

/** Observations include only leaves actually evaluated, in evaluation order. */
public record RuleEvaluation(RuleState state, List<Observation> observations) {

    public RuleEvaluation {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(observations, "observations");
        if (observations.size() > RulePlan.MAX_LEAVES) throw new IllegalArgumentException("too many observations");
        observations = List.copyOf(observations);
    }

    public record Observation(String id, RuleState state) {
        public Observation {
            if (id == null || id.isBlank() || id.length() > 128 || id.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("invalid observation id");
            }
            Objects.requireNonNull(state, "state");
        }
    }
}
