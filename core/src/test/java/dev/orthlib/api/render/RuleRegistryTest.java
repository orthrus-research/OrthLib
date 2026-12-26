package dev.orthlib.api.render;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class RuleRegistryTest {

    private final Thread owner = Thread.currentThread();
    private final RuleRegistry<String> registry = new RuleRegistry<>(() -> {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Not the owner thread");
    });

    private static RenderKey key(String path) {
        return new RenderKey("test:" + path);
    }

    private DeclaredRule<String> declare(String path) {
        if (registry.declare(key(path), path) instanceof Admission.Admitted<DeclaredRule<String>>(var handle)) {
            return handle;
        }
        throw new AssertionError("Not admitted: " + path);
    }

    private static List<String> keys(RuleSnapshot<String> snapshot) {
        return snapshot.rules().stream().map(rule -> rule.key().key()).toList();
    }

    private static Throwable thrownOnAnotherThread(Runnable call) throws InterruptedException {
        var thrown = new AtomicReference<Throwable>();
        var thread = new Thread(() -> {
            try {
                call.run();
            } catch (Throwable failure) {
                thrown.set(failure);
            }
        });
        thread.start();
        thread.join();
        return thrown.get();
    }

    @Test
    void anAdmittedRuleIsListedInKeyOrderAndFoundByKey() {
        assertEquals(new RuleSnapshot<String>(0, List.of()), registry.snapshot());
        var b = declare("b");
        var a = declare("a");
        var c = declare("c");
        var snapshot = registry.snapshot();
        assertEquals(List.of("test:a", "test:b", "test:c"), keys(snapshot));
        assertSame(a, snapshot.get(key("a")));
        assertSame(b, snapshot.get(key("b")));
        assertSame(c, snapshot.get(key("c")));
        assertNull(snapshot.get(key("d")));
        assertEquals("b", b.rule());
        assertTrue(b.isLive());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.rules().clear());
    }

    @Test
    void eachDeclarationAndRetirementMovesTheGenerationAndHeldSnapshotsStayWhole() {
        var rule = declare("a");
        var held = registry.snapshot();
        assertEquals(1, held.generation());
        rule.close();
        assertEquals(2, registry.snapshot().generation());
        assertFalse(rule.isLive());
        assertNull(registry.snapshot().get(key("a")));
        assertSame(rule, held.get(key("a")));
        var retired = registry.snapshot();
        rule.close();
        assertSame(retired, registry.snapshot(), "Closing again does nothing");
    }

    @Test
    void aKeyDeclaredAgainGetsANewHandleAndTheOldOneStaysRetired() {
        var first = declare("a");
        first.close();
        var second = declare("a");
        assertNotSame(first, second);
        first.close();
        assertTrue(second.isLive());
        assertFalse(first.isLive());
        assertEquals(3, registry.snapshot().generation());
    }

    @Test
    void aDuplicateKeyOrANullThrowsAndChangesNothing() {
        declare("a");
        var before = registry.snapshot();
        assertThrows(IllegalArgumentException.class, () -> registry.declare(key("a"), "other"));
        assertThrows(NullPointerException.class, () -> registry.declare(null, "x"));
        assertThrows(NullPointerException.class, () -> registry.declare(key("b"), null));
        assertThrows(NullPointerException.class, () -> before.get(null));
        assertThrows(NullPointerException.class, () -> new RuleRegistry<String>(null));
        assertSame(before, registry.snapshot());
    }

    @Test
    void anotherThreadIsRefusedBeforeAnythingChanges() throws Exception {
        var rule = declare("a");
        var before = registry.snapshot();
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(() -> registry.declare(key("b"), "b")));
        assertInstanceOf(IllegalStateException.class, thrownOnAnotherThread(rule::close));
        assertTrue(rule.isLive());
        assertSame(before, registry.snapshot());
    }

    @Test
    void theLimitAnswersExhaustedAndRetiredRulesDoNotCount() {
        assertEquals(256, registry.maxRules());
        var rules = new ArrayList<DeclaredRule<String>>();
        for (int i = 0; i < 256; i++) rules.add(declare("r" + i));
        var full = registry.snapshot();
        assertEquals(new Admission.Exhausted<>(256), registry.declare(key("extra"), "x"));
        assertSame(full, registry.snapshot());
        assertThrows(IllegalArgumentException.class, () -> registry.declare(key("r0"), "x"));
        rules.getFirst().close();
        assertTrue(declare("extra").isLive());
    }

    @Test
    void readersSeeWholeSnapshotsWhileTheOwnerDeclares() throws Exception {
        var done = new AtomicBoolean();
        var failure = new AtomicReference<Throwable>();
        var readers = new ArrayList<Thread>();
        var reading = new CountDownLatch(4);
        for (int i = 0; i < 4; i++) {
            var reader = new Thread(() -> {
                try {
                    var seen = registry.snapshot();
                    reading.countDown();
                    while (!done.get()) {
                        var snapshot = registry.snapshot();
                        assertTrue(snapshot.generation() >= seen.generation());
                        // A provider remeshes only when the generation moves: one generation is one snapshot.
                        if (snapshot.generation() == seen.generation()) assertSame(seen, snapshot);
                        seen = snapshot;
                        for (var rule : snapshot.rules()) assertSame(rule, snapshot.get(rule.key()));
                    }
                } catch (Throwable thrown) {
                    failure.set(thrown);
                }
            });
            reader.start();
            readers.add(reader);
        }
        reading.await();
        for (int round = 0; round < 20; round++) {
            var rules = new ArrayList<DeclaredRule<String>>();
            for (int i = 0; i < 64; i++) rules.add(declare("r" + i));
            rules.forEach(DeclaredRule::close);
        }
        done.set(true);
        for (var reader : readers) reader.join();
        assertNull(failure.get());
    }

    @Test
    void aSnapshotOutOfKeyOrderIsRefused() {
        var a = declare("a");
        var b = declare("b");
        assertThrows(IllegalArgumentException.class, () -> new RuleSnapshot<>(1, List.of(b, a)));
        assertThrows(IllegalArgumentException.class, () -> new RuleSnapshot<>(1, List.of(a, a)));
        assertThrows(IllegalArgumentException.class, () -> new RuleSnapshot<String>(-1, List.of()));
    }
}
