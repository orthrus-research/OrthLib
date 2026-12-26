package dev.orthlib.api.ticks;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class RandomTickRegistryTest {

    private static RandomTickParticipant<String, String> participant(String name) {
        return RandomTickParticipant.<String, String>builder(new ParticipantKey("orthlib_test:" + name)).policy((w, s) -> true).build();
    }

    private static List<String> keys(RandomTickRegistry<String, String> registry) {
        return registry.snapshot().stream().map(p -> p.key().key()).toList();
    }

    @Test
    void participantsAreOrderedByKeyWhateverTheRegistrationOrder() {
        var registry = new RandomTickRegistry<String, String>();
        registry.register(participant("m"));
        registry.register(participant("z"));
        registry.register(participant("a"));
        assertEquals(List.of("orthlib_test:a", "orthlib_test:m", "orthlib_test:z"), keys(registry));
    }

    @Test
    void aKeyRegistersOnce() {
        var registry = new RandomTickRegistry<String, String>();
        registry.register(participant("a"));
        assertThrows(IllegalArgumentException.class, () -> registry.register(participant("a")));
    }

    @Test
    void aLeaseRemovesExactlyItsParticipantOnce() {
        var registry = new RandomTickRegistry<String, String>();
        var first = registry.register(participant("a"));
        first.close();
        var second = registry.register(participant("a"));
        first.close();
        assertEquals(List.of("orthlib_test:a"), keys(registry), "A stale lease must not remove the key's new participant");
        second.close();
        assertTrue(registry.isEmpty());
    }

    @Test
    void anOpenPassKeepsItsSnapshot() {
        var registry = new RandomTickRegistry<String, String>();
        var lease = registry.register(participant("a"));
        var snapshot = registry.snapshot();
        lease.close();
        assertEquals(1, snapshot.size());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.add(participant("b")));
        assertTrue(registry.snapshot().isEmpty());
    }
}
