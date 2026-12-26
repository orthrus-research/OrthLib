package dev.orthlib.api.editing;

import dev.orthlib.api.diagnostics.StatusSnapshot;
import dev.orthlib.api.editing.EditFailureException.Phase;
import dev.orthlib.api.editing.EditFailureException.StateEffect;
import dev.orthlib.api.ownership.GuardedOwner;
import dev.orthlib.api.ownership.ObservedHandle;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Synchronous, thread-confined editor. Consumers supply immutable snapshot copies, independent
 * resources and full validation. The session owns each resource after the stager returns it.
 * A rejected candidate never advances the published revision. No native behavior is inferred.
 */
public final class SnapshotEditSession<S, R extends AutoCloseable> implements AutoCloseable {

    private final GuardedOwner owner;
    private final Runnable requireThread;
    private final SnapshotPolicy<S> copies;
    private final Stager<S, R> stager;
    private final Validator<S, R> validator;
    private final S baseline;
    private State<S, R> current;
    private boolean operating;
    private boolean closed;

    private SnapshotEditSession(GuardedOwner owner, Runnable requireThread, SnapshotPolicy<S> copies,
        Stager<S, R> stager, Validator<S, R> validator, S baseline, S snapshot, R resource
    ) {
        this.owner = owner;
        this.requireThread = requireThread;
        this.copies = copies;
        this.stager = stager;
        this.validator = validator;
        this.baseline = baseline;
        this.current = new State<>(snapshot, resource);
    }

    /**
     * Validates the initial publication. An invalid initial state yields no session. The baseline
     * retains data only, never a second resource. Failed partial construction before a stager
     * returns remains that stager's responsibility.
     */
    public static <S, R extends AutoCloseable> SnapshotEditSession<S, R> open(String ownerKey, S initial,
        SnapshotPolicy<S> copies, Stager<S, R> stager, Validator<S, R> validator, Runnable requireThread
    ) throws EditFailureException {
        Objects.requireNonNull(requireThread).run();
        Objects.requireNonNull(initial);
        Objects.requireNonNull(copies);
        Objects.requireNonNull(stager);
        Objects.requireNonNull(validator);
        GuardedOwner owner = new GuardedOwner(ownerKey, requireThread);
        Phase phase = Phase.COPY;
        R staged = null;
        boolean transferred = false;
        Throwable failure = null;
        StatusSnapshot status = StatusSnapshot.EMPTY;
        try {
            S baseline = Objects.requireNonNull(copies.copy(initial));
            S snapshot = Objects.requireNonNull(copies.copy(baseline));
            phase = Phase.STAGE;
            staged = Objects.requireNonNull(stager.stage(snapshot));
            phase = Phase.VALIDATION;
            Validation validation = Objects.requireNonNull(validator.validate(snapshot, staged));
            if (!validation.accepted()) {
                status = validation.status();
                throw new EditFailureException(phase, StateEffect.UNCHANGED, status, null);
            }
            var session = new SnapshotEditSession<>(owner, requireThread, copies, stager, validator,
                baseline, snapshot, staged);
            transferred = true;
            return session;
        } catch (Exception error) {
            EditFailureException reported = wrap(error, phase, StateEffect.UNCHANGED, status);
            failure = reported;
            throw reported;
        } catch (Error error) {
            failure = error;
            throw error;
        } finally {
            if (staged != null && !transferred) {
                release(staged, Phase.REJECTION_CLEANUP, StateEffect.UNCHANGED, status, failure);
            }
        }
    }

    /** Passive access to data whose immutability is guaranteed by the consumer's copy policy. */
    public S snapshot() {
        requireThread.run();
        return current.snapshot();
    }

    public S baseline() {
        requireThread.run();
        return baseline;
    }

    public ObservedHandle observe() {
        requireThread.run();
        return owner.observe();
    }

    public boolean isClosed() {
        requireThread.run();
        return closed;
    }

    public EditResult reset(ObservedHandle observation) throws EditFailureException {
        return propose(observation, baseline);
    }

    /**
     * Full validation happens before publication and revision advancement. A replacement's old
     * resource is detached before close; cleanup failure reports PUBLISHED without rolling back.
     */
    public EditResult propose(ObservedHandle observation, S proposal) throws EditFailureException {
        requireThread.run();
        requireIdle();
        requireOpen();
        Objects.requireNonNull(proposal);
        GuardedOwner.Match match = owner.match(observation);
        if (match != GuardedOwner.Match.CURRENT) {
            return rejected(staleStatus(match));
        }
        operating = true;
        Phase phase = Phase.COPY;
        R staged = null;
        State<S, R> next = null;
        Throwable failure = null;
        StatusSnapshot status = StatusSnapshot.EMPTY;
        try {
            S snapshot = Objects.requireNonNull(copies.copy(proposal));
            phase = Phase.STAGE;
            R offered = Objects.requireNonNull(stager.stage(snapshot));
            if (offered == current.resource()) {
                // The only retained resource is current; the baseline owns immutable data only.
                // Do not close an alias that the stager was never entitled to transfer.
                throw new IllegalArgumentException("Stager returned the current borrowed resource");
            }
            staged = offered;
            phase = Phase.VALIDATION;
            Validation validation = Objects.requireNonNull(validator.validate(snapshot, staged));
            if (!validation.accepted()) {
                status = validation.status();
                return rejected(status);
            }
            phase = Phase.PUBLICATION;
            next = new State<>(snapshot, staged);
            State<S, R> publication = next;
            R previous = Objects.requireNonNull(current.resource());
            GuardedOwner.ActionOutcome outcome = owner.execute(observation, () -> true, () -> current = publication);
            if (outcome != GuardedOwner.ActionOutcome.APPLIED) {
                status = StatusSnapshot.of("orthlib:editing/stale_observation");
                return rejected(status);
            }
            phase = Phase.REPLACED_CLEANUP;
            release(previous, phase, StateEffect.PUBLISHED, StatusSnapshot.EMPTY, null);
            return new EditResult(Disposition.ACCEPTED, owner.observe(), StatusSnapshot.EMPTY);
        } catch (Exception error) {
            StateEffect effect = next != null && current == next ? StateEffect.PUBLISHED : StateEffect.UNCHANGED;
            EditFailureException reported = wrap(error, phase, effect, status);
            failure = reported;
            throw reported;
        } catch (Error error) {
            failure = error;
            throw error;
        } finally {
            try {
                if (staged != null && staged != current.resource()) {
                    release(staged, Phase.REJECTION_CLEANUP, StateEffect.UNCHANGED, status, failure);
                }
            } finally {
                operating = false;
            }
        }
    }

    /**
     * Synchronous borrowing only. The callback must not close, retain, or transfer the resource,
     * or mutate the published snapshot. It may not edit or close this session while borrowing.
     * This freshness check does not replace consumer authorization or native validity checks.
     */
    public GuardedOwner.Match useCurrent(ObservedHandle observation, Consumer<? super R> reader) {
        requireThread.run();
        Objects.requireNonNull(reader);
        GuardedOwner.Match match = owner.match(observation);
        if (match != GuardedOwner.Match.CURRENT) return match;
        requireIdle();
        operating = true;
        try {
            reader.accept(Objects.requireNonNull(current.resource()));
            return GuardedOwner.Match.CURRENT;
        } finally {
            operating = false;
        }
    }

    @Override
    public void close() throws EditFailureException {
        requireThread.run();
        if (closed) return;
        requireIdle();
        operating = true;
        try {
            State<S, R> detached = new State<>(current.snapshot(), null);
            R previous = Objects.requireNonNull(current.resource());
            owner.close();
            current = detached;
            closed = true;
            release(previous, Phase.CLOSE, StateEffect.CLOSED, StatusSnapshot.EMPTY, null);
        } finally {
            operating = false;
        }
    }

    private EditResult rejected(StatusSnapshot status) {
        return new EditResult(Disposition.REJECTED, owner.observe(), status);
    }

    private static StatusSnapshot staleStatus(GuardedOwner.Match match) {
        return StatusSnapshot.of(switch (match) {
            case STALE_OWNER -> "orthlib:editing/stale_owner";
            case STALE_REVISION -> "orthlib:editing/stale_revision";
            case CLOSED -> "orthlib:editing/closed";
            case CURRENT -> throw new IllegalArgumentException("Current observation is not rejected");
        });
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Edit session is closed");
    }

    private void requireIdle() {
        if (operating) throw new IllegalStateException("Reentrant edit operation");
    }

    private static EditFailureException wrap(Exception error, Phase phase, StateEffect effect, StatusSnapshot status) {
        if (error instanceof EditFailureException edit && edit.phase() == phase && edit.stateEffect() == effect &&
            edit.status().equals(status)) {
            return edit;
        }
        return new EditFailureException(phase, effect, status, error);
    }

    /** Release is attempted once. Fatal errors keep their type and cannot become ordinary rejection. */
    private static void release(AutoCloseable resource, Phase phase, StateEffect effect, StatusSnapshot status,
        @Nullable Throwable primary
    ) throws EditFailureException {
        try {
            resource.close();
        } catch (Exception cleanup) {
            if (primary != null) {
                if (primary != cleanup) primary.addSuppressed(cleanup);
            } else {
                throw new EditFailureException(phase, effect, status, cleanup);
            }
        } catch (Error cleanup) {
            if (primary instanceof Error) {
                if (primary != cleanup) primary.addSuppressed(cleanup);
            } else {
                if (primary != null && primary != cleanup) cleanup.addSuppressed(primary);
                throw cleanup;
            }
        }
    }

    /** Must return stable immutable data, with no aliases to mutable caller-owned state. */
    @FunctionalInterface
    public interface SnapshotPolicy<S> {

        S copy(S source) throws Exception;
    }

    /** Returns a fresh, exclusively transferred resource; handles partial construction itself. */
    @FunctionalInterface
    public interface Stager<S, R extends AutoCloseable> {

        R stage(S candidate) throws Exception;
    }

    /** Validates the complete candidate using only its isolated staging resource. */
    @FunctionalInterface
    public interface Validator<S, R extends AutoCloseable> {

        Validation validate(S candidate, R staged) throws Exception;
    }

    public record Validation(boolean accepted, StatusSnapshot status) {

        public Validation {
            Objects.requireNonNull(status);
            if (accepted != status.isEmpty()) {
                throw new IllegalArgumentException("Accepted validation is empty; rejection requires a status");
            }
        }

        public static Validation accept() {
            return new Validation(true, StatusSnapshot.EMPTY);
        }

        public static Validation reject(StatusSnapshot status) {
            return new Validation(false, status);
        }
    }

    public record EditResult(Disposition disposition, ObservedHandle observation, StatusSnapshot status) {

        public EditResult {
            Objects.requireNonNull(disposition);
            Objects.requireNonNull(observation);
            Objects.requireNonNull(status);
            if ((disposition == Disposition.ACCEPTED) != status.isEmpty()) {
                throw new IllegalArgumentException("Accepted result is empty; rejection requires a status");
            }
        }
    }

    public enum Disposition { ACCEPTED, REJECTED }

    private record State<S, R>(S snapshot, @Nullable R resource) { }
}
