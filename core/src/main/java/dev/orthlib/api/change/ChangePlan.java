package dev.orthlib.api.change;

import java.util.ArrayList;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** One-shot, owner-thread execution of bounded, prepared settings edits. */
public final class ChangePlan {
    public static final int MAX_CHANGES = 256;
    public enum Outcome { APPLIED, REJECTED, ROLLED_BACK, ROLLBACK_INCOMPLETE }
    public enum Phase { GUARD, PREFLIGHT, APPLY, ROLLBACK }
    /** Local diagnostic only; exceptions are not a serialized status or UI payload. */
    public record Failure(Phase phase, int index, RuntimeException cause) {
        public Failure { Objects.requireNonNull(phase); Objects.requireNonNull(cause); }
    }
    public record Result(Outcome outcome, int entered, int completed, List<Failure> failures) {
        public Result { Objects.requireNonNull(outcome); failures = List.copyOf(failures); }
    }

    private final Runnable requireThread;
    private final List<BooleanSupplier> guards;
    private final List<PreparedChange> changes;
    private boolean consumed;

    public ChangePlan(Runnable requireThread, List<BooleanSupplier> guards, List<PreparedChange> changes) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
        if (guards.size() > MAX_CHANGES || changes.size() > MAX_CHANGES)
            throw new IllegalArgumentException("Plan exceeds 256 guards or changes");
        this.guards = List.copyOf(guards);
        this.changes = List.copyOf(changes);
        var identities = new IdentityHashMap<PreparedChange, Boolean>();
        for (PreparedChange change : this.changes) {
            if (identities.put(change, Boolean.TRUE) != null)
                throw new IllegalArgumentException("A prepared change may occur only once per plan");
        }
    }

    public Result execute() {
        requireThread.run();
        if (consumed) throw new IllegalStateException("Plan already consumed");
        consumed = true;
        for (int i = 0; i < guards.size(); i++) {
            try {
                if (!guards.get(i).getAsBoolean()) return rejected();
            } catch (RuntimeException failure) {
                return rejected(new Failure(Phase.GUARD, i, failure));
            }
        }
        for (int i = 0; i < changes.size(); i++) {
            try {
                if (!changes.get(i).isCurrent()) return rejected();
            } catch (RuntimeException failure) {
                return rejected(new Failure(Phase.PREFLIGHT, i, failure));
            }
        }
        for (int i = 0; i < changes.size(); i++) {
            try {
                changes.get(i).apply();
            } catch (RuntimeException failure) {
                List<Failure> failures = new ArrayList<>();
                failures.add(new Failure(Phase.APPLY, i, failure));
                for (int rollback = i; rollback >= 0; rollback--) {
                    try { changes.get(rollback).rollback(); }
                    catch (RuntimeException recovery) {
                        failures.add(new Failure(Phase.ROLLBACK, rollback, recovery));
                    }
                }
                return new Result(failures.size() == 1 ? Outcome.ROLLED_BACK : Outcome.ROLLBACK_INCOMPLETE,
                        i + 1, i, failures);
            }
        }
        return new Result(Outcome.APPLIED, changes.size(), changes.size(), List.of());
    }

    private static Result rejected(Failure... failures) {
        return new Result(Outcome.REJECTED, 0, 0, List.of(failures));
    }
}
