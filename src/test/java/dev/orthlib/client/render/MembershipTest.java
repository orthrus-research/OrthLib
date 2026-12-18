package dev.orthlib.client.render;

import static dev.orthlib.client.render.RenderFixture.declare;
import static dev.orthlib.client.render.RenderFixture.plain;
import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.render.GameLayer;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A layer's membership as the provider calls it: on any thread, contained, and callable after the lease closes. */
class MembershipTest {

    private RenderFixture fixture;

    @BeforeEach
    void setUp() {
        fixture = new RenderFixture();
    }

    @AfterEach
    void cleanUp() {
        fixture.close();
    }

    @Test
    void theConsumersAnswerPassesThrough() {
        var calls = new AtomicInteger();
        var layer = declare(plain("lamps", GameLayer.CUTOUT), state -> calls.incrementAndGet() % 2 == 1);
        assertTrue(layer.membership().test(null));
        assertFalse(layer.membership().test(null));
        assertEquals(2, calls.get());
    }

    @Test
    void aThrowingMembershipAnswersFalseAndIsReportedOnceAcrossThreads() throws Exception {
        var layer = declare(plain("ores", GameLayer.CUTOUT), state -> {
            throw new IllegalStateException("Unknown variant");
        });
        var start = new CountDownLatch(1);
        var meshers = new ArrayList<Thread>();
        var answeredTrue = new AtomicInteger();
        for (int i = 0; i < 4; i++) {
            var mesher = new Thread(() -> {
                try {
                    start.await();
                    for (int j = 0; j < 1000; j++) if (layer.membership().test(null)) answeredTrue.incrementAndGet();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            mesher.start();
            meshers.add(mesher);
        }
        start.countDown();
        for (var mesher : meshers) mesher.join();
        assertEquals(0, answeredTrue.get());
        assertEquals(1, fixture.failures.size(), "Reported once per layer");
        assertTrue(fixture.failures.getFirst().contains("test:ores"), fixture.failures.getFirst());
        assertTrue(layer.isLive(), "A meshing thread does not retire a layer");
    }

    @Test
    void membershipStaysCallableAfterTheLeaseCloses() {
        var layer = declare(plain("lamps", GameLayer.CUTOUT), state -> true);
        var membership = layer.membership();
        layer.close();
        assertTrue(membership.test(null), "Closing does not wait for, or break, calls on other threads");
    }

    @Test
    void anErrorIsNotCaught() {
        var layer = declare(plain("broken", GameLayer.CUTOUT), state -> {
            throw new AssertionError("Fatal");
        });
        assertThrows(AssertionError.class, () -> layer.membership().test(null));
        assertTrue(fixture.failures.isEmpty());
    }
}
