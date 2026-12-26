package dev.orthlib.api.challenge;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StageTest {

    @Test
    void aBareStageDoesNothing() {
        Stage stage = Stage.at(0.5);
        assertEquals(List.of(), stage.effects());
        assertEquals(Optional.empty(), stage.damage());
        assertEquals(Optional.empty(), stage.message());
        assertEquals(Optional.empty(), stage.sound());
    }

    @Test
    void eachMethodAddsToACopy() {
        Stage bare = Stage.at(0.5);
        Stage full = bare.effect("minecraft:weakness", 1).effect("minecraft:slowness", 2).damage(2, 80)
            .message("somemod.low").sound("minecraft:entity.player.breath", 0.5, 1, 60);
        assertEquals(0.5, full.threshold());
        assertEquals(List.of(new Stage.Effect("minecraft:weakness", 1), new Stage.Effect("minecraft:slowness", 2)),
            full.effects());
        assertEquals(Optional.of(new Stage.Damage(2, 80)), full.damage());
        assertEquals(Optional.of("somemod.low"), full.message());
        assertEquals(Optional.of(new Stage.Sound("minecraft:entity.player.breath", 0.5, 1, 60)), full.sound());
        assertEquals(List.of(), bare.effects());
        assertEquals(Optional.empty(), bare.damage());
        assertThrows(UnsupportedOperationException.class, () -> full.effects().clear());
    }

    @Test
    void damagesCompareByHealthPerTick() {
        assertEquals(0.025, new Stage.Damage(2, 80).perTick());
        assertTrue(new Stage.Damage(1, 20).perTick() > new Stage.Damage(2, 80).perTick());
    }

    @Test
    void whatCannotApplyIsRefused() {
        Stage stage = Stage.at(1);
        for (String bad : List.of("", "weakness", "Minecraft:weakness", "minecraft:", "a:b c")) {
            assertThrows(IllegalArgumentException.class, () -> stage.effect(bad, 1), bad);
            assertThrows(IllegalArgumentException.class, () -> stage.sound(bad, 1, 1, 20), bad);
        }
        for (int bad : new int[] {0, -1, 129}) {
            assertThrows(IllegalArgumentException.class, () -> stage.effect("minecraft:weakness", bad));
        }
        for (double bad : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> stage.damage(bad, 20));
            assertThrows(IllegalArgumentException.class, () -> stage.sound("a:b", bad, 1, 20));
        }
        for (double bad : new double[] {0.49, 2.01, Double.NaN}) {
            assertThrows(IllegalArgumentException.class, () -> stage.sound("a:b", 1, bad, 20));
        }
        assertThrows(IllegalArgumentException.class, () -> stage.damage(1, 19));
        assertThrows(IllegalArgumentException.class, () -> stage.sound("a:b", 1, 1, 19));
        assertThrows(IllegalArgumentException.class, () -> stage.message(" "));
    }
}
