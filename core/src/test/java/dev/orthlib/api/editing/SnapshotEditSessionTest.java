package dev.orthlib.api.editing;

import dev.orthlib.api.diagnostics.StatusSnapshot;
import dev.orthlib.api.editing.EditFailureException.Phase;
import dev.orthlib.api.editing.EditFailureException.StateEffect;
import dev.orthlib.api.ownership.GuardedOwner;
import dev.orthlib.api.ownership.ObservedHandle;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class SnapshotEditSessionTest {

    private static final StatusSnapshot INVALID = StatusSnapshot.of("test:invalid_layout");

    @Test
    void policyOwnsImmutableDataAndRejectedEditKeepsExactPublicationAndRevision() throws Exception {
        var fixture = new Fixture();
        var source = new ArrayList<>(List.of("baseline"));
        var session = fixture.open(new Model(source));
        var initial = session.snapshot();
        var observed = session.observe();
        source.add("caller mutation");
        assertEquals(List.of("baseline"), session.baseline().parts());
        assertEquals(List.of("baseline"), initial.parts());
        assertThrows(UnsupportedOperationException.class, () -> initial.parts().add("edit"));
        var result = session.propose(observed, model("invalid"));
        assertEquals(SnapshotEditSession.Disposition.REJECTED, result.disposition());
        assertEquals(INVALID, result.status());
        assertEquals(observed, result.observation());
        assertEquals(observed, session.observe());
        assertSame(initial, session.snapshot());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        assertEquals(1, fixture.resources.get(1).closeCalls);
        assertEquals(1, fixture.live);
        assertEquals(2, fixture.maximumLive);
        session.close();
        assertEquals(0, fixture.live);
    }

    @Test
    void acceptancePublishesBeforeOldReleaseAndResetStagesTheFixedBaseline() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var initial = session.observe();
        fixture.resources.get(0).onClose = () -> {
            assertEquals(List.of("replacement"), session.snapshot().parts());
            assertEquals(initial.revision() + 1, session.observe().revision());
        };
        var accepted = session.propose(initial, model("replacement"));
        assertEquals(SnapshotEditSession.Disposition.ACCEPTED, accepted.disposition());
        assertTrue(accepted.status().isEmpty());
        assertEquals(1, fixture.resources.get(0).closeCalls);
        assertEquals(List.of("baseline"), session.baseline().parts());
        var reset = session.reset(accepted.observation());
        assertEquals(SnapshotEditSession.Disposition.ACCEPTED, reset.disposition());
        assertEquals(List.of("baseline"), session.snapshot().parts());
        assertEquals(3, fixture.resources.size());
        assertEquals(1, fixture.resources.get(1).closeCalls);
        assertEquals(0, fixture.resources.get(2).closeCalls);
        assertEquals(2, fixture.maximumLive);
        session.close();
    }

    @Test
    void staleObservationPerformsNoCopyStageValidationOrBorrow() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var old = session.observe();
        session.propose(old, model("next"));
        int copies = fixture.copies;
        int validations = fixture.validations;
        int resources = fixture.resources.size();
        assertEquals(SnapshotEditSession.Disposition.REJECTED, session.propose(old, model("later")).disposition());
        var replacement = new GuardedOwner("test:editor", () -> { });
        assertEquals("orthlib:editing/stale_owner", session.reset(replacement.observe()).status().code());
        assertEquals(GuardedOwner.Match.STALE_REVISION, session.useCurrent(old, resource -> fail("borrow")));
        assertEquals(copies, fixture.copies);
        assertEquals(validations, fixture.validations);
        assertEquals(resources, fixture.resources.size());
        session.close();
        assertEquals(GuardedOwner.Match.CLOSED, session.useCurrent(old, resource -> fail("borrow")));
    }

    @Test
    void oldReleaseFailureReportsPublishedAndDoesNotRetryOldRelease() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var old = session.observe();
        var cause = new IOException("old release");
        fixture.resources.get(0).closeFailure = cause;
        var failure = assertThrows(EditFailureException.class, () -> session.propose(old, model("replacement")));
        assertEquals(Phase.REPLACED_CLEANUP, failure.phase());
        assertEquals(StateEffect.PUBLISHED, failure.stateEffect());
        assertSame(cause, failure.getCause());
        assertEquals(List.of("replacement"), session.snapshot().parts());
        assertEquals(old.revision() + 1, session.observe().revision());
        assertEquals(1, fixture.resources.get(0).closeCalls);
        session.reset(session.observe());
        session.close();
        assertEquals(1, fixture.resources.get(0).closeCalls);
        assertEquals(1, fixture.resources.get(1).closeCalls);
    }

    @Test
    void rejectedCleanupFailureReportsUnchangedWithValidationReason() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var cause = new IOException("rejected staging release");
        fixture.onStage = resource -> resource.closeFailure = cause;
        var failure = assertThrows(EditFailureException.class, () -> session.propose(observed, model("invalid")));
        assertEquals(Phase.REJECTION_CLEANUP, failure.phase());
        assertEquals(StateEffect.UNCHANGED, failure.stateEffect());
        assertEquals(INVALID, failure.status());
        assertSame(cause, failure.getCause());
        assertEquals(observed, session.observe());
        assertEquals(List.of("baseline"), session.snapshot().parts());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        assertEquals(1, fixture.resources.get(1).closeCalls);
        session.close();
    }

    @Test
    void validationExceptionPreservesPrimaryAndSuppressedCleanupWithoutChangingLiveState() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var primary = new IOException("validation failed");
        var cleanup = new IOException("staging release failed");
        fixture.validationFailure = primary;
        fixture.onStage = resource -> resource.closeFailure = cleanup;
        var failure = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.VALIDATION, failure.phase());
        assertEquals(StateEffect.UNCHANGED, failure.stateEffect());
        assertSame(primary, failure.getCause());
        assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());
        assertEquals(observed, session.observe());
        assertEquals(1, fixture.resources.get(1).closeCalls);
        fixture.validationFailure = null;
        fixture.onStage = resource -> { };
        session.propose(observed, model("valid after failure"));
        session.close();
    }

    @Test
    void copyAndStageExceptionsLeavePriorResourceAndBaselineUntouched() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var cause = new IOException("copy failed");
        fixture.copyFailure = cause;
        var copy = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.COPY, copy.phase());
        assertSame(cause, copy.getCause());
        assertEquals(1, fixture.resources.size());
        fixture.copyFailure = null;
        fixture.stageFailure = cause;
        var stage = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.STAGE, stage.phase());
        assertEquals(StateEffect.UNCHANGED, stage.stateEffect());
        assertSame(cause, stage.getCause());
        assertEquals(observed, session.observe());
        assertEquals(1, fixture.resources.size());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        assertEquals(List.of("baseline"), session.baseline().parts());
        session.close();
    }

    @Test
    void invalidInitialStateCleansStagingAndDoesNotReturnASession() {
        var fixture = new Fixture();
        var failure = assertThrows(EditFailureException.class, () -> fixture.open(model("invalid")));
        assertEquals(Phase.VALIDATION, failure.phase());
        assertEquals(StateEffect.UNCHANGED, failure.stateEffect());
        assertEquals(INVALID, failure.status());
        assertEquals(1, fixture.resources.get(0).closeCalls);
        assertEquals(0, fixture.live);
    }

    @Test
    void callerCleansConstructionThatThrowsBeforeReturningItsResource() {
        var fixture = new Fixture();
        var failure = new IOException("partial construction");
        assertSame(failure, assertThrows(EditFailureException.class, () -> SnapshotEditSession.open("test:partial",
            model("baseline"), fixture::copy, value -> {
                Resource partial = fixture.stage(value);
                partial.close(); // Ownership was never transferred to the session.
                throw failure;
            }, fixture::validate, fixture::requireThread)).getCause());
        assertEquals(1, fixture.resources.get(0).closeCalls);
        assertEquals(0, fixture.live);
    }

    @Test
    void currentResourceAliasIsRejectedWithoutClosingOrChangingIt() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        fixture.alias = fixture.resources.get(0);
        var failure = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.STAGE, failure.phase());
        assertEquals(StateEffect.UNCHANGED, failure.stateEffect());
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
        assertEquals(observed, session.observe());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        assertEquals(1, fixture.resources.size());
        assertEquals(List.of("baseline"), session.snapshot().parts());
        fixture.alias = null;
        session.close();
    }

    @Test
    void closeDetachesBeforeCleanupAndIsOneShotIncludingReentrantClose() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        fixture.resources.get(0).onClose = () -> {
            assertTrue(session.isClosed());
            assertEquals(GuardedOwner.Match.CLOSED, session.useCurrent(observed, resource -> fail("borrow")));
            session.close();
        };
        var cause = new IOException("close failed");
        fixture.resources.get(0).closeFailure = cause;
        var failure = assertThrows(EditFailureException.class, session::close);
        assertEquals(Phase.CLOSE, failure.phase());
        assertEquals(StateEffect.CLOSED, failure.stateEffect());
        assertSame(cause, failure.getCause());
        session.close();
        assertTrue(session.isClosed());
        assertEquals(1, fixture.resources.get(0).closeCalls);
        assertThrows(IllegalStateException.class, session::observe);
        assertThrows(IllegalStateException.class, () -> session.reset(observed));
        assertEquals(List.of("baseline"), session.snapshot().parts());
    }

    @Test
    void borrowedResourceCannotReenterEditOrCloseAndBorrowFailureRestoresSession() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var failure = new AssertionError("reader failed");
        assertSame(failure, assertThrows(AssertionError.class, () -> session.useCurrent(observed, resource -> {
            assertSame(fixture.resources.get(0), resource);
            assertThrows(IllegalStateException.class, session::close);
            assertThrows(IllegalStateException.class, () -> session.propose(observed, model("replacement")));
            assertEquals(observed, session.observe());
            throw failure;
        })));
        assertEquals(observed, session.observe());
        session.reset(observed);
        session.close();
    }

    @Test
    void reentrantStageAndValidatorCallsDoNotMutateOrLeakTheCurrentSession() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        fixture.onStage = resource -> session.reset(observed);
        var stage = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.STAGE, stage.phase());
        assertInstanceOf(IllegalStateException.class, stage.getCause());
        // A stage callback throwing before transfer must clean its own partial resource.
        assertEquals(1, fixture.resources.get(1).closeCalls);
        fixture.onStage = resource -> { };
        fixture.onValidate = resource -> session.close();
        var validation = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(Phase.VALIDATION, validation.phase());
        assertInstanceOf(IllegalStateException.class, validation.getCause());
        assertEquals(1, fixture.resources.get(2).closeCalls);
        assertEquals(observed, session.observe());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        fixture.onValidate = resource -> { };
        session.close();
    }

    @Test
    void fatalValidationAndFatalCleanupAreNotConvertedToOrdinaryRejection() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var fatal = new AssertionError("validator fatal");
        var cleanup = new IOException("cleanup ordinary");
        fixture.validationFailure = fatal;
        fixture.onStage = resource -> resource.closeFailure = cleanup;
        assertSame(fatal, assertThrows(AssertionError.class, () -> session.propose(observed, model("replacement"))));
        assertArrayEquals(new Throwable[] { cleanup }, fatal.getSuppressed());
        assertEquals(observed, session.observe());
        var cleanupFatal = new AssertionError("cleanup fatal");
        fixture.validationFailure = new IOException("ordinary validation");
        fixture.onStage = resource -> resource.closeFailure = cleanupFatal;
        assertSame(cleanupFatal, assertThrows(AssertionError.class, () -> session.propose(observed, model("replacement"))));
        assertEquals(1, cleanupFatal.getSuppressed().length);
        assertInstanceOf(EditFailureException.class, cleanupFatal.getSuppressed()[0]);
        assertEquals(observed, session.observe());
        fixture.validationFailure = null;
        fixture.onStage = resource -> { };
        session.reset(observed);
        session.close();
    }

    @Test
    void nestedOperationalExceptionCannotMisreportThisSessionsPublication() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        var other = new Fixture();
        var otherSession = other.open(model("other"));
        other.resources.get(0).closeFailure = new IOException("other old release");
        var foreign = assertThrows(EditFailureException.class,
            () -> otherSession.propose(otherSession.observe(), model("other replacement")));
        assertEquals(StateEffect.PUBLISHED, foreign.stateEffect());
        fixture.validationFailure = foreign;
        var local = assertThrows(EditFailureException.class, () -> session.propose(observed, model("replacement")));
        assertEquals(StateEffect.UNCHANGED, local.stateEffect());
        assertEquals(Phase.VALIDATION, local.phase());
        assertSame(foreign, local.getCause());
        assertEquals(observed, session.observe());
        session.close();
        otherSession.close();
    }

    @Test
    void threadAssertionRunsBeforeCopyStageValidationBorrowOrRelease() throws Exception {
        var fixture = new Fixture();
        var session = fixture.open(model("baseline"));
        var observed = session.observe();
        int copies = fixture.copies;
        int validations = fixture.validations;
        fixture.allowed = false;
        assertThrows(IllegalStateException.class, () -> session.propose(observed, model("replacement")));
        assertThrows(IllegalStateException.class, () -> session.reset(observed));
        assertThrows(IllegalStateException.class, session::close);
        assertThrows(IllegalStateException.class, session::snapshot);
        assertThrows(IllegalStateException.class, session::baseline);
        assertThrows(IllegalStateException.class, session::observe);
        assertThrows(IllegalStateException.class, session::isClosed);
        assertThrows(IllegalStateException.class, () -> session.useCurrent(observed, resource -> fail("borrow")));
        assertEquals(copies, fixture.copies);
        assertEquals(validations, fixture.validations);
        assertEquals(1, fixture.resources.size());
        assertEquals(0, fixture.resources.get(0).closeCalls);
        fixture.allowed = true;
        assertEquals(observed, session.observe());
        session.close();
        fixture.allowed = false;
        assertThrows(IllegalStateException.class, session::close);
    }

    @Test
    void validationAndResultCannotConfuseAcceptedAndRejectedStatuses() {
        assertThrows(IllegalArgumentException.class, () -> SnapshotEditSession.Validation.reject(StatusSnapshot.EMPTY));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotEditSession.Validation(true, INVALID));
        ObservedHandle observed = new GuardedOwner("test:owner", () -> { }).observe();
        assertThrows(IllegalArgumentException.class, () -> new SnapshotEditSession.EditResult(
            SnapshotEditSession.Disposition.ACCEPTED, observed, INVALID));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotEditSession.EditResult(
            SnapshotEditSession.Disposition.REJECTED, observed, StatusSnapshot.EMPTY));
    }

    private static Model model(String part) {
        return new Model(List.of(part));
    }

    private record Model(List<String> parts) { }

    @FunctionalInterface
    private interface Action<T> {
        void run(T value) throws Exception;
    }

    @FunctionalInterface
    private interface Release {
        void run() throws Exception;
    }

    // close() rethrows whatever failure a test injects, interruption included.
    @SuppressWarnings("try")
    private static final class Resource implements AutoCloseable {
        private final Fixture fixture;
        private int closeCalls;
        private Release onClose = () -> { };
        private Throwable closeFailure;

        private Resource(Fixture fixture) {
            this.fixture = fixture;
            fixture.live++;
            fixture.maximumLive = Math.max(fixture.maximumLive, fixture.live);
        }

        @Override
        public void close() throws Exception {
            closeCalls++;
            if (closeCalls == 1) fixture.live--;
            onClose.run();
            throwIfPresent(closeFailure);
        }
    }

    private static final class Fixture {
        private final List<Resource> resources = new ArrayList<>();
        private int live;
        private int maximumLive;
        private int copies;
        private int validations;
        private boolean allowed = true;
        private Throwable copyFailure;
        private Throwable stageFailure;
        private Throwable validationFailure;
        private Resource alias;
        private Action<Resource> onStage = resource -> { };
        private Action<Resource> onValidate = resource -> { };

        private SnapshotEditSession<Model, Resource> open(Model initial) throws EditFailureException {
            return SnapshotEditSession.open("test:editor", initial, this::copy, this::stage, this::validate, this::requireThread);
        }

        private void requireThread() {
            if (!allowed) throw new IllegalStateException("wrong thread");
        }

        private Model copy(Model source) throws Exception {
            copies++;
            throwIfPresent(copyFailure);
            return new Model(List.copyOf(source.parts()));
        }

        private Resource stage(Model source) throws Exception {
            throwIfPresent(stageFailure);
            if (alias != null) return alias;
            var resource = new Resource(this);
            resources.add(resource);
            try {
                onStage.run(resource);
                return resource;
            } catch (Exception | Error failure) {
                // The session cannot clean a resource whose stager did not return it.
                resource.close();
                throw failure;
            }
        }

        private SnapshotEditSession.Validation validate(Model source, Resource staged) throws Exception {
            validations++;
            onValidate.run(staged);
            throwIfPresent(validationFailure);
            return source.parts().contains("invalid") ? SnapshotEditSession.Validation.reject(INVALID) :
                SnapshotEditSession.Validation.accept();
        }
    }

    private static void throwIfPresent(Throwable failure) throws Exception {
        if (failure instanceof Error error) throw error;
        if (failure instanceof Exception exception) throw exception;
    }
}
