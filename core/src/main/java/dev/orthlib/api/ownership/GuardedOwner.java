package dev.orthlib.api.ownership;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Thread-confined owner with explicit freshness checks. The host must invalidate observations for
 * relevant external changes and provide its own permission/context check on every action.
 */
public final class GuardedOwner implements AutoCloseable {

    private final OwnerIdentity identity;
    private final Runnable requireThread;
    private long revision;
    private boolean closed;
    private boolean executing;

    public GuardedOwner(String key, Runnable requireThread) {
        this(new OwnerIdentity(key, UUID.randomUUID()), 0, requireThread);
    }

    GuardedOwner(OwnerIdentity identity, long revision, Runnable requireThread) {
        this.requireThread = Objects.requireNonNull(requireThread);
        requireThread.run();
        this.identity = Objects.requireNonNull(identity);
        if (revision < 0) {
            throw new IllegalArgumentException("Negative owner revision");
        }
        this.revision = revision;
    }

    public ObservedHandle observe() {
        requireThread.run();
        requireOpen();
        return new ObservedHandle(identity, revision);
    }

    public Match match(ObservedHandle observation) {
        requireThread.run();
        return matchCurrent(Objects.requireNonNull(observation));
    }

    /** Advance before an external ownership change. Overflow leaves state unchanged. */
    public ObservedHandle invalidate() {
        requireThread.run();
        requireIdle();
        requireOpen();
        revision = Math.incrementExact(revision);
        return new ObservedHandle(identity, revision);
    }

    /**
     * A rejected entry invokes no mutation. On admission the revision advances before mutation,
     * including when mutation throws. This is not an atomic transaction or a success marker.
     * The context check and mutation must not reenter owner mutation methods.
     */
    public ActionOutcome execute(ObservedHandle observation, BooleanSupplier contextCheck, Runnable mutation) {
        requireThread.run();
        requireIdle();
        Objects.requireNonNull(observation);
        Objects.requireNonNull(contextCheck);
        Objects.requireNonNull(mutation);
        Match match = matchCurrent(observation);
        if (match != Match.CURRENT) {
            return outcome(match);
        }
        executing = true;
        try {
            if (!contextCheck.getAsBoolean()) {
                return ActionOutcome.DENIED;
            }
            match = matchCurrent(observation);
            if (match != Match.CURRENT) {
                return outcome(match);
            }
            revision = Math.incrementExact(revision);
            mutation.run();
            return ActionOutcome.APPLIED;
        } finally {
            executing = false;
        }
    }

    @Override
    public void close() {
        requireThread.run();
        requireIdle();
        closed = true;
    }

    private Match matchCurrent(ObservedHandle observation) {
        if (closed) return Match.CLOSED;
        if (!identity.equals(observation.owner())) return Match.STALE_OWNER;
        return revision == observation.revision() ? Match.CURRENT : Match.STALE_REVISION;
    }

    private static ActionOutcome outcome(Match match) {
        return switch (match) {
            case STALE_OWNER -> ActionOutcome.STALE_OWNER;
            case STALE_REVISION -> ActionOutcome.STALE_REVISION;
            case CLOSED -> ActionOutcome.CLOSED;
            case CURRENT -> throw new IllegalArgumentException("Current observation is not rejected");
        };
    }

    private void requireOpen() {
        if (closed) throw new IllegalStateException("Owner is closed");
    }

    private void requireIdle() {
        if (executing) throw new IllegalStateException("Reentrant ownership mutation");
    }

    public enum Match { CURRENT, STALE_OWNER, STALE_REVISION, CLOSED }

    public enum ActionOutcome { APPLIED, STALE_OWNER, STALE_REVISION, CLOSED, DENIED }
}
