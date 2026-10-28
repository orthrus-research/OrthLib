package dev.orthlib.internal;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class RegistrationHandleTest {

    @Test
    void nestedAndRepeatedCloseReleaseOnlyOnce() throws Exception {
        var count = new AtomicInteger();
        AutoCloseable[] handle = new AutoCloseable[1];
        handle[0] = RegistrationHandle.once(this, () -> {
            count.incrementAndGet();
            try {
                handle[0].close();
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        handle[0].close();
        handle[0].close();
        assertEquals(1, count.get());
    }

    @Test
    void throwingReleaseIsNotRetried() {
        var count = new AtomicInteger();
        var handle = RegistrationHandle.once(this, () -> {
            count.incrementAndGet();
            throw new IllegalStateException("fixture");
        });
        assertThrows(IllegalStateException.class, handle::close);
        assertDoesNotThrow(handle::close);
        assertEquals(1, count.get());
    }

}
