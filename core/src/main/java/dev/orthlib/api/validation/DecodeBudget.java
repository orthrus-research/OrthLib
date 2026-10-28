package dev.orthlib.api.validation;

import java.util.Objects;

/** Mutable accounting for one synchronous decode, not shared across operations or threads. */
public final class DecodeBudget {

    private final DecodeLimits limits;
    private long remainingNodes;
    private long remainingCharacters;

    public DecodeBudget(DecodeLimits limits) {
        this.limits = Objects.requireNonNull(limits);
        this.remainingNodes = limits.maxNodes();
        this.remainingCharacters = limits.maxTextCharacters();
    }

    public DecodeLimits limits() { return limits; }
    public long remainingCharacters() { return remainingCharacters; }

    public void node(int depth, DecodePath path) throws DecodeException {
        if (depth < 0) throw new IllegalArgumentException("Negative depth");
        if (depth > limits.maxDepth()) throw limit(path, "Nesting limit exceeded");
        if (remainingNodes == 0) throw limit(path, "Node limit exceeded");
        remainingNodes--;
    }

    public void characters(long count, DecodePath path) throws DecodeException {
        if (count < 0) throw new IllegalArgumentException("Negative character count");
        if (count > remainingCharacters) throw limit(path, "Text input limit exceeded");
        remainingCharacters -= count;
    }

    public void stringLength(long count, DecodePath path) throws DecodeException {
        if (count < 0) throw new IllegalArgumentException("Negative string length");
        if (count > limits.maxStringCharacters()) throw limit(path, "String or key limit exceeded");
    }

    public void numberLength(long count, DecodePath path) throws DecodeException {
        if (count < 0) throw new IllegalArgumentException("Negative number length");
        if (count > limits.maxNumberCharacters()) throw limit(path, "Numeric token limit exceeded");
    }

    public static DecodeException limit(DecodePath path, String message) {
        return new DecodeException(new DecodeProblem(DecodeProblem.Code.LIMIT, path, message));
    }
}
