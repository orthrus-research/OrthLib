package dev.orthlib.api.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.ticks.ParticipantKey;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ChallengeRegistryTest {

    private final ChallengeRegistry<String> registry = new ChallengeRegistry<>();

    private static ParticipantKey name(String path) {
        return new ParticipantKey("test:" + path);
    }

    private List<String> values() {
        return registry.snapshot().stream().map(ChallengeRegistry.Entry::value).toList();
    }

    @Test
    void entriesAreOrderedByNameWhateverTheRegistrationOrder() {
        registry.register(name("c"), "c");
        registry.register(name("a"), "a");
        registry.register(name("b"), "b");
        assertEquals(List.of("a", "b", "c"), values());
    }

    @Test
    void aDuplicateNameIsRefusedAndChangesNothing() {
        registry.register(name("a"), "a");
        assertThrows(IllegalArgumentException.class, () -> registry.register(name("a"), "other"));
        assertEquals(List.of("a"), values());
    }

    @Test
    void aClosedHandleNeverRemovesALaterEntryOfTheSameName() {
        // The same value both times: the two entries are equal, and only identity tells them apart.
        var first = registry.register(name("a"), "mask");
        first.close();
        registry.register(name("a"), "mask");
        first.close();
        assertEquals(List.of("mask"), values());
    }

    @Test
    void registrationAndRemovalDuringAStepTakeEffectOnTheNext() {
        var b = registry.register(name("b"), "b");
        registry.register(name("c"), "c");
        var step = registry.snapshot();
        var seen = new ArrayList<String>();
        for (var entry : step) {
            if (seen.isEmpty()) {
                b.close();
                registry.register(name("a"), "a");
            }
            seen.add(entry.value());
        }
        assertEquals(List.of("b", "c"), seen);
        assertEquals(List.of("a", "c"), values());
    }

    @Test
    void registrationFromManyThreadsLosesNothing() {
        IntStream.range(0, 200).parallel().forEach(i -> registry.register(name("e" + i), "e" + i));
        assertEquals(200, values().size());
        assertEquals(values().stream().sorted().toList(), values());
    }

    @Test
    void challengeKeysAreNamespacedAndOrdered() {
        assertEquals("orthlib:air", StandardChallenges.AIR.key());
        assertEquals("orthlib:heat", StandardChallenges.HEAT.key());
        assertTrue(StandardChallenges.AIR.compareTo(StandardChallenges.HEAT) < 0);
        for (String bad : new String[] {"air", "Mod:air", "mod:", ":air", "mod:" + "a".repeat(125)}) {
            assertThrows(IllegalArgumentException.class, () -> new ChallengeKey(bad), bad);
        }
    }

    @Test
    void theVersionIsZeroPointOne() {
        assertEquals("0.1", ChallengeVersion.current().toString());
    }
}
