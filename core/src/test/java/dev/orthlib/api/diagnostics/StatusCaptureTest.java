package dev.orthlib.api.diagnostics;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class StatusCaptureTest {

    private static final StatusSnapshot FIRST = StatusSnapshot.of("test:first");
    private static final StatusSnapshot SECOND = StatusSnapshot.of("test:second");
    private static final StatusSnapshot FALLBACK = StatusSnapshot.of("test:unknown");

    @Test
    void firstFailureWinsAndEachAttemptStartsEmpty() {
        var capture = new StatusCapture(() -> { });
        assertFalse(capture.record(FIRST));
        assertEquals(FIRST, capture.capture(() -> {
            assertEquals(StatusSnapshot.EMPTY, capture.current());
            assertFalse(capture.record(StatusSnapshot.EMPTY));
            assertTrue(capture.record(FIRST));
            assertFalse(capture.record(SECOND));
            return false;
        }, FALLBACK));
        assertEquals(StatusSnapshot.EMPTY, capture.current());
        assertEquals(FALLBACK, capture.capture(() -> false, FALLBACK));
        assertEquals(StatusSnapshot.EMPTY, capture.capture(() -> { capture.record(FIRST); return true; }, FALLBACK));
    }

    @Test
    void nestedResultIsIsolatedUnlessExplicitlyRecordedInParent() {
        var capture = new StatusCapture(() -> { });
        assertEquals(FIRST, capture.capture(() -> {
            capture.record(FIRST);
            assertEquals(SECOND, capture.capture(() -> { capture.record(SECOND); return false; }, FALLBACK));
            assertEquals(FIRST, capture.current());
            return false;
        }, FALLBACK));
        assertEquals(FALLBACK, capture.capture(() -> {
            assertEquals(SECOND, capture.capture(() -> { capture.record(SECOND); return false; }, FALLBACK));
            return false;
        }, FALLBACK));
        assertEquals(SECOND, capture.capture(() -> {
            capture.record(capture.capture(() -> { capture.record(SECOND); return false; }, FALLBACK));
            return false;
        }, FALLBACK));
    }

    @Test
    void exceptionAndFatalErrorRestoreOuterCaptureAndDoNotEscapeAsStatus() {
        var capture = new StatusCapture(() -> { });
        var ordinary = new IllegalStateException("ordinary");
        var fatal = new AssertionError("fatal");
        assertEquals(FIRST, capture.capture(() -> {
            capture.record(FIRST);
            assertSame(ordinary, assertThrows(IllegalStateException.class,
                () -> capture.capture(() -> { capture.record(SECOND); throw ordinary; }, FALLBACK)));
            assertEquals(FIRST, capture.current());
            assertSame(fatal, assertThrows(AssertionError.class,
                () -> capture.capture(() -> { capture.record(SECOND); throw fatal; }, FALLBACK)));
            assertEquals(FIRST, capture.current());
            return false;
        }, FALLBACK));
        assertEquals(StatusSnapshot.EMPTY, capture.current());
        assertEquals(FALLBACK, capture.capture(() -> false, FALLBACK));
    }

    @Test
    void passiveReadsNeverRunOrRetainAnOperation() {
        var capture = new StatusCapture(() -> { });
        var calls = new AtomicInteger();
        assertEquals(FIRST, capture.capture(() -> { calls.incrementAndGet(); capture.record(FIRST); return false; }, FALLBACK));
        for (int i = 0; i < 100; i++) assertEquals(StatusSnapshot.EMPTY, capture.current());
        assertEquals(1, calls.get());
    }

    @Test
    void nestingLimitRejectsBeforeAdditionalCallbackAndRestoresEntireStack() {
        var capture = new StatusCapture(() -> { });
        var calls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> nest(capture, calls));
        assertEquals(StatusCapture.MAX_DEPTH, calls.get());
        assertEquals(StatusSnapshot.EMPTY, capture.current());
        assertEquals(FALLBACK, capture.capture(() -> false, FALLBACK));
    }

    private static boolean nest(StatusCapture capture, AtomicInteger calls) {
        capture.capture(() -> { calls.incrementAndGet(); return nest(capture, calls); }, FALLBACK);
        return false;
    }

    @Test
    void threadAndFallbackChecksPrecedeCallbacksAndCaptureChanges() {
        var allowed = new AtomicBoolean(true);
        var capture = new StatusCapture(() -> { if (!allowed.get()) throw new IllegalStateException("wrong thread"); });
        assertThrows(IllegalArgumentException.class,
            () -> capture.capture(() -> fail("operation"), StatusSnapshot.EMPTY));
        allowed.set(false);
        assertThrows(IllegalStateException.class, capture::current);
        assertThrows(IllegalStateException.class, () -> capture.record(FIRST));
        assertThrows(IllegalStateException.class, () -> capture.capture(() -> fail("operation"), FALLBACK));
        allowed.set(true);
        assertEquals(FALLBACK, capture.capture(() -> false, FALLBACK));
    }
}
