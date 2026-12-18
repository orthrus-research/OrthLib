package dev.orthlib.api.validation;

import java.io.IOException;
import java.util.Objects;

/** Checked schema/budget rejection, usable from Readers without leaking untrusted exception text. */
public final class DecodeException extends IOException {

    private final DecodeProblem problem;

    public DecodeException(DecodeProblem problem) {
        super(Objects.requireNonNull(problem).path() + ": " + problem.message());
        this.problem = problem;
    }

    public DecodeProblem problem() {
        return problem;
    }
}
