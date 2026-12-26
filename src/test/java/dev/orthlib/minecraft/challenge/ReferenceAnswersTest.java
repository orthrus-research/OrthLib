package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.document.DocumentLoader;
import dev.orthlib.api.validation.DecodeResult;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagInt;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The four answers the design was measured by: what each costs in a minute, and when its player is harmed. */
class ReferenceAnswersTest {

    private static final ChallengeKey AIR = StepFixture.AIR;
    private static final ChallengeKey HEAT = StepFixture.HEAT;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Pays one energy a tick from the stack, or nothing when it has too little left. */
    private static Cover payEnergy(ItemStack stack, int ticks) {
        int energy = energy(stack);
        if (energy < ticks) return Cover.none();
        stack.setTagInfo("energy", new NBTTagInt(energy - ticks));
        return Cover.full();
    }

    private static int energy(ItemStack stack) {
        return stack.hasTagCompound() ? stack.getTagCompound().getInteger("energy") : 0;
    }

    private static ItemStack charged(Item item, int energy) {
        ItemStack stack = new ItemStack(item);
        stack.setTagInfo("energy", new NBTTagInt(energy));
        return stack;
    }

    @Test
    void withoutAnAnswerThinAirHarmsAfterNinetySeconds() {
        var game = new StepFixture();
        game.thinAir();
        assertEquals(90, game.secondsToHarm(TestPlayer.create(), 200));
    }

    @Test
    void aPoweredHelmetCostsTwelveHundredAMinuteAndProtectsWhileCharged() {
        var game = new StepFixture();
        game.thinAir();
        Item helmet = new Item();
        game.answerItem("gear:helmet", helmet, BodyPlace.HEAD, AIR, (need, stack) -> payEnergy(stack, need.ticks()));
        TestPlayer player = TestPlayer.create();
        ItemStack worn = charged(helmet, 12_000);
        player.wear(worn);

        game.seconds(60, player);
        assertEquals(12_000 - 1_200, energy(worn));
        game.seconds(9 * 60, player);
        assertEquals(0, energy(worn));
        assertEquals(0, game.load(player, AIR));
        assertEquals(90, game.secondsToHarm(player, 200), "after it ran empty");
    }

    @Test
    void aHalfMaskFromThePackFileCostsTwelveHundredAMinuteAndDoublesTheTime() throws Exception {
        var game = new StepFixture();
        game.thinAir();
        Item mask = new Item().setMaxStackSize(1).setMaxDamage(10_000);
        game.file = List.of(new AnswerFile.Entry(line("""
            { "version": 1, "answers": [ { "item": "examplemod:air_mask", "meta": "any", "where": ["head"],
              "challenge": "orthlib:air", "share": 0.5, "spend": { "durability": 1, "everyTicks": 1 } } ] }"""), mask, null, null));
        TestPlayer player = TestPlayer.create();
        ItemStack worn = new ItemStack(mask);
        player.wear(worn);

        game.seconds(60, player);
        assertEquals(1_200, worn.getItemDamage());
        assertEquals(120, game.secondsToHarm(player, 400), "after the first minute");
        assertEquals(3_600, worn.getItemDamage());
    }

    private static AnswerFile.Line line(String json) throws Exception {
        var read = AnswerFile.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        return assertInstanceOf(DecodeResult.Success.class, read).value() instanceof DocumentLoader.Loaded<?> loaded
            && loaded.value() instanceof List<?> lines ? (AnswerFile.Line) lines.getFirst() : fail();
    }

    /** Books what it covered, and pays for it once in its own tick, however many players are inside. */
    private static final class Room implements Answer {

        final Set<UUID> inside;
        int energy = 100_000;
        int bookedTicks;

        Room(Set<UUID> inside) {
            this.inside = inside;
        }

        @Override
        public Cover cover(Need need) {
            if (!inside.contains(need.player().getUniqueID()) || energy < need.ticks()) return Cover.none();
            bookedTicks = Math.max(bookedTicks, need.ticks());
            return Cover.full();
        }

        void tick() {
            if (bookedTicks == 0) return;
            energy--;
            bookedTicks--;
        }
    }

    @Test
    void aRoomChargesOnceForTwoPlayersAndDoesNotReachAThirdOutside() {
        var game = new StepFixture();
        game.thinAir();
        TestPlayer first = TestPlayer.create();
        TestPlayer second = TestPlayer.create();
        TestPlayer outside = TestPlayer.create();
        var room = new Room(Set.of(first.getUniqueID(), second.getUniqueID()));
        game.answer("room:air", AIR, room);

        int harmedAt = -1;
        int start = room.energy;
        for (int second20 = 1; second20 <= 600; second20++) {
            for (int tick = 0; tick < 20; tick++) {
                game.step.tick(List.of(first, second, outside));
                room.tick();
            }
            if (harmedAt < 0 && !outside.hurts.isEmpty()) harmedAt = second20;
            if (second20 == 60) assertEquals(1_200, start - room.energy, 20, "one minute, to within a step");
        }
        assertEquals(12_000, start - room.energy, 20);
        assertEquals(90, harmedAt);
        assertEquals(List.of(), first.hurts);
        assertEquals(List.of(), second.hurts);
    }

    @Test
    void aSuitCoveringAirAndHeatPaysOncePerStep() {
        var game = new StepFixture();
        game.thinAir();
        game.source("place:heat", HEAT, (player, position) -> Reading.of(60, 1.0 / 60), Stage.at(1).damage(2, 80));
        Item suit = new Item();
        Map<UUID, Long> paid = new HashMap<>();
        ItemAnswer once = (need, stack) -> {
            if (paid.getOrDefault(need.player().getUniqueID(), -1L) == need.stepId()) return Cover.full();
            Cover cover = payEnergy(stack, need.ticks());
            if (cover.share() > 0) paid.put(need.player().getUniqueID(), need.stepId());
            return cover;
        };
        game.answerItem("gear:suit_air", suit, BodyPlace.CHEST, AIR, once);
        game.answerItem("gear:suit_heat", suit, BodyPlace.CHEST, HEAT, once);
        TestPlayer player = TestPlayer.create();
        ItemStack worn = charged(suit, 100_000);
        player.inventory.armorInventory.set(2, worn);

        game.seconds(60, player);
        assertEquals(100_000 - 1_200, energy(worn));
        assertEquals(-1, game.secondsToHarm(player, 600));
    }
}
