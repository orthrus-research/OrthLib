package dev.orthlib.api.rules;

/** A broken leaf callback, never a substitute for unavailable evidence. Errors propagate directly. */
public final class RuleEvaluationException extends RuntimeException {

    private final String leafId;

    RuleEvaluationException(String leafId, RuntimeException cause) {
        super("Rule callback failed: " + leafId, cause);
        this.leafId = leafId;
    }

    public String leafId() {
        return leafId;
    }
}
