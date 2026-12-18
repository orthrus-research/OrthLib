package dev.orthlib.api.editing;

import dev.orthlib.api.diagnostics.StatusSnapshot;
import org.jspecify.annotations.Nullable;

import java.util.Objects;

/**
 * Operational failure, separate from display data. PUBLISHED means the new state remains current;
 * CLOSED means the session is already detached. Neither state may be presented as a rejected edit.
 */
public final class EditFailureException extends Exception {

    private final Phase phase;
    private final StateEffect stateEffect;
    private final StatusSnapshot status;

    EditFailureException(Phase phase, StateEffect stateEffect, StatusSnapshot status, @Nullable Throwable cause) {
        super("Snapshot edit failed during " + phase + " (" + stateEffect + ")", cause);
        this.phase = Objects.requireNonNull(phase);
        this.stateEffect = Objects.requireNonNull(stateEffect);
        this.status = Objects.requireNonNull(status);
    }

    public Phase phase() {
        return phase;
    }

    public StateEffect stateEffect() {
        return stateEffect;
    }

    /** The validator's rejection, when available; exceptions are never embedded in this value. */
    public StatusSnapshot status() {
        return status;
    }

    public enum Phase { COPY, STAGE, VALIDATION, PUBLICATION, REJECTION_CLEANUP, REPLACED_CLEANUP, CLOSE }

    public enum StateEffect { UNCHANGED, PUBLISHED, CLOSED }
}
