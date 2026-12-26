package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ChallengeStepTest {

    private static final double EXACT = 1e-9;

    private final StepFixture game = new StepFixture();
    private final TestPlayer player = TestPlayer.create();

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private double airAfter(int seconds) {
        game.seconds(seconds, player);
        return game.load(player, StepFixture.AIR);
    }

    @Test
    void withoutASourceNothingIsKept() {
        game.answer("test:any", StepFixture.AIR, need -> fail("asked without a source"));
        game.seconds(5, player);
        assertFalse(PlayerLoads.isSaved(player.getEntityData()));
        assertEquals(List.of(), game.shown);
    }

    @Test
    void playersAreSpreadOverTheTicksAndEachIsSteppedOnceASecond() {
        var asked = new ArrayList<UUID>();
        game.source("test:place", StepFixture.AIR, (who, position) -> {
            asked.add(who.getUniqueID());
            return Reading.nothing();
        });
        var players = new TestPlayer[20];
        for (int i = 0; i < players.length; i++) players[i] = TestPlayer.create();
        for (int tick = 1; tick <= 40; tick++) {
            game.step.tick(List.of(players));
            assertEquals(tick, asked.size());
        }
        assertEquals(20, Set.copyOf(asked.subList(20, 40)).size());
    }

    @Test
    void aNeedSaysWhatReachesTheAnswer() {
        game.thinAir();
        var needs = new ArrayList<Need>();
        game.answer("test:a", StepFixture.AIR, need -> {
            needs.add(need);
            return Cover.blocks(0.5);
        });
        game.answer("test:b", StepFixture.AIR, need -> {
            needs.add(need);
            return Cover.none();
        });
        game.seconds(2, player);
        assertEquals(4, needs.size());
        Need second = needs.get(3);
        assertSame(player, second.player());
        assertEquals(StepFixture.AIR, second.challenge());
        assertEquals(0.026, second.level());
        assertTrue(second.rising());
        assertEquals(0.5 / 90, second.load(), EXACT);
        assertEquals(20, second.ticks());
        assertEquals(0.5, second.uncovered());
        assertEquals(needs.get(2).stepId(), second.stepId());
        assertEquals(needs.get(0).stepId() + 1, second.stepId());
    }

    @Test
    void generalAnswersComeFirstThenWornHeldAndCarried() {
        game.thinAir();
        Item item = new Item();
        var asked = new ArrayList<String>();
        for (String name : List.of("test:b", "test:a")) {
            game.answerItem(name + "_carried", item, BodyPlace.INVENTORY, StepFixture.AIR, (need, stack) -> {
                asked.add(name + "_carried " + stack.getCount());
                return Cover.none();
            });
        }
        game.answerItem("test:held", item, BodyPlace.HANDS, StepFixture.AIR, (need, stack) -> {
            asked.add("held " + stack.getCount());
            return Cover.none();
        });
        game.answerItem("test:z_worn", item, BodyPlace.HEAD, StepFixture.AIR, (need, stack) -> {
            asked.add("worn " + stack.getCount());
            return Cover.none();
        });
        game.answer("test:zz_room", StepFixture.AIR, need -> {
            asked.add("room");
            return Cover.none();
        });
        player.wear(new ItemStack(item, 1));
        player.inventory.mainInventory.set(0, new ItemStack(item, 2));
        player.inventory.mainInventory.set(9, new ItemStack(item, 3));
        player.inventory.offHandInventory.set(0, new ItemStack(item, 4));
        game.seconds(1, player);
        assertEquals(List.of("room", "worn 1", "test:a_carried 2", "test:a_carried 4", "test:b_carried 2",
            "test:b_carried 4", "held 2", "held 4", "test:a_carried 3", "test:b_carried 3"), asked);
    }

    @Test
    void anAnswerThatThrowsCountsAsNoneIsLoggedOnceAndPausesForAMinute() {
        game.thinAir();
        var calls = new int[2];
        game.answer("test:broken", StepFixture.AIR, need -> {
            calls[0]++;
            throw new IllegalStateException("broken");
        });
        game.answer("test:half", StepFixture.AIR, need -> {
            calls[1]++;
            return Cover.blocks(0.5);
        });
        assertEquals(60 * 0.5 / 90, airAfter(60), EXACT);
        assertEquals(1, calls[0]);
        assertEquals(60, calls[1]);
        game.seconds(1, player);
        assertEquals(2, calls[0], "asked again after a minute");
        assertEquals(1, game.log.lines.size(), game.log.lines.toString());
        assertTrue(game.log.lines.getFirst().contains("test:broken"), game.log.lines.getFirst());
    }

    @Test
    void aNullReplyAndAMissingClassCountAsNoneToo() {
        game.thinAir();
        game.answer("test:null", StepFixture.AIR, need -> null);
        game.answer("test:unlinked", StepFixture.AIR, need -> {
            throw new NoClassDefFoundError("gone");
        });
        assertEquals(10.0 / 90, airAfter(10), EXACT);
        assertEquals(2, game.log.lines.size(), game.log.lines.toString());
    }

    @Test
    void aSourceThatFailsCountsAsNothingHere() {
        game.source("test:place", StepFixture.AIR, (who, position) -> {
            throw new IllegalStateException("broken");
        });
        assertEquals(0, airAfter(5));
        assertEquals(1, game.log.lines.size());
    }

    @Test
    void aStackThatBreaksWhilePayingStillCoversThatStep() {
        game.thinAir();
        Item mask = Items.IRON_HELMET;
        var asked = new int[1];
        ItemAnswer pay = (need, stack) -> {
            asked[0]++;
            stack.damageItem(need.ticks(), need.player());
            return Cover.full();
        };
        game.answerItem("test:mask", mask, BodyPlace.HEAD, StepFixture.AIR, pay);
        player.wear(new ItemStack(mask, 1, mask.getMaxDamage(new ItemStack(mask)) - 30));
        assertEquals(0, airAfter(2), "it broke in the second step");
        assertEquals(1, player.broken.size());
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        assertEquals(2, asked[0]);
    }

    @Test
    void aStackUsedUpByAnEarlierAnswerIsNotAsked() {
        game.thinAir();
        Item candle = new Item();
        game.answerItem("test:a", candle, BodyPlace.HANDS, StepFixture.AIR, (need, stack) -> {
            stack.shrink(1);
            return Cover.blocks(0.5);
        });
        game.answerItem("test:b", candle, BodyPlace.HANDS, StepFixture.AIR, (need, stack) -> fail("an empty stack"));
        player.inventory.mainInventory.set(0, new ItemStack(candle));
        assertEquals(0.5 / 90, airAfter(1), EXACT);
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void registeringAndClosingTakeEffectOnTheNextStep() {
        var here = game.source("test:place", StepFixture.AIR, (who, position) -> StepFixture.THIN);
        double before = airAfter(9);
        assertEquals(9.0 / 90, before, EXACT);
        here.close();
        assertEquals(before, airAfter(5), "a load whose source is gone is kept");
        assertNull(game.shown.getLast().status(), "but no longer shown");
        game.source("test:place", StepFixture.AIR, (who, position) -> Reading.nothing());
        assertEquals(0, airAfter(1), EXACT);
    }

    @Test
    void aLoadFallsAtTheSpeedAndWithTheStagesOfTheSourceThatWonLast() {
        var harmful = new boolean[] {true};
        game.source("test:first", StepFixture.AIR,
            (who, position) -> harmful[0] ? Reading.of(0.02, 0.5) : Reading.nothing(),
            Stage.at(0.85).effect("minecraft:weakness", 2));
        game.source("test:second", StepFixture.AIR, (who, position) -> Reading.nothing(),
            Stage.at(0.1).effect("minecraft:slowness", 1));
        assertEquals(1, airAfter(2));
        harmful[0] = false;
        player.effects.clear();
        assertEquals(0.9, airAfter(1), EXACT);
        assertEquals(1, player.effects.get(MobEffects.WEAKNESS).getAmplifier());
        assertNull(player.effects.get(MobEffects.SLOWNESS));
        assertEquals(0, airAfter(9));
    }

    @Test
    void holdKeepsTheLoadAndAsksNobody() {
        var reading = new Reading[] {StepFixture.THIN};
        game.source("test:place", StepFixture.AIR, (who, position) -> reading[0]);
        double load = airAfter(9);
        reading[0] = Reading.hold();
        game.answer("test:any", StepFixture.AIR, need -> fail("asked while held"));
        assertEquals(load, airAfter(9));
        var last = game.shown.getLast().status();
        assertNotNull(last);
        assertTrue(last.hold());
        assertEquals(OptionalDouble.empty(), last.level());
    }

    @Test
    void stagesWarnOnceAndHarmInTheirOwnTime() {
        game.source("test:place", StepFixture.AIR, (who, position) -> Reading.of(0.02, 0.25),
            Stage.at(1).damage(2, 80).message("test.harm"),
            Stage.at(0.5).message("test.low").sound("minecraft:entity.player.breath", 1, 1, 40)
                .effect("minecraft:weakness", 1).effect("test:unknown", 1));
        game.seconds(1, player);
        assertEquals(List.of(), player.messages);
        game.seconds(3, player);
        assertEquals(List.of("test.low", "test.harm"), player.messages);
        assertEquals(List.of(new TestPlayer.Hurt("orthlib.air", 2)), player.hurts);
        game.seconds(3, player);
        assertEquals(1, player.hurts.size());
        game.seconds(1, player);
        assertEquals(2, player.hurts.size());
        assertEquals(4, game.sounds.size(), "at 2, 4, 6 and 8 seconds");
        assertEquals(2, player.messages.size());
        assertEquals(0, player.effects.get(MobEffects.WEAKNESS).getAmplifier());
        assertEquals(1, game.log.lines.size(), "one line for the unknown effect");
    }

    @Test
    void theSoundOfAStageJustReachedDoesNotWaitForThatOfALowerOne() {
        game.source("test:place", StepFixture.AIR, (who, position) -> Reading.of(0.02, 0.25),
            Stage.at(0.25).sound("test:low", 1, 1, 6000), Stage.at(0.75).sound("test:high", 1, 1, 6000));
        game.seconds(2, player);
        assertEquals(List.of("test:low"), game.sounds.stream().map(Stage.Sound::name).toList());
        game.seconds(1, player);
        assertEquals(List.of("test:low", "test:high"), game.sounds.stream().map(Stage.Sound::name).toList());
        game.seconds(60, player);
        assertEquals(2, game.sounds.size(), "once, until the period ends");
    }

    @Test
    void recoveringPlaysNoSoundOfALowerStage() {
        var reading = new Reading[] {Reading.of(0.02, 0.25)};
        game.source("test:place", StepFixture.AIR, (who, position) -> reading[0],
            Stage.at(0.25).sound("test:low", 1, 1, 6000), Stage.at(0.75).sound("test:high", 1, 1, 40));
        game.seconds(4, player);
        assertEquals(List.of("test:low", "test:high"), game.sounds.stream().map(Stage.Sound::name).distinct().toList());
        reading[0] = Reading.nothing();
        int played = game.sounds.size();
        double load = airAfter(1);
        for (; load >= 0.75; load = airAfter(1)) played = game.sounds.size();
        assertTrue(load >= 0.25, "in the lower stage");
        reading[0] = Reading.hold();
        game.seconds(60, player);
        assertEquals(played, game.sounds.size(), "the lower stage's period starts anew");
    }

    /** The load falls and rises by a tenth in each step, and starts just at the stage. */
    private Reading[] atTheStage(int everyTicks) {
        var reading = new Reading[] {Reading.of(0.02, 0.5)};
        game.source("test:place", StepFixture.AIR, 0.1, (who, position) -> reading[0],
            Stage.at(0.5).sound("test:sound", 1, 1, everyTicks));
        game.seconds(1, player);
        assertEquals(1, game.sounds.size(), "a first rise is heard at once");
        return reading;
    }

    /** @param seconds from the last sound to the rise, 2 or more */
    private void leaveAndRise(Reading[] reading, int seconds) {
        reading[0] = Reading.nothing();
        game.seconds(1, player);
        reading[0] = Reading.hold();
        game.seconds(seconds - 2, player);
        reading[0] = Reading.of(0.02, 0.2);
        game.seconds(1, player);
        assertTrue(game.load(player, StepFixture.AIR) >= 0.5);
        reading[0] = Reading.hold();
    }

    @Test
    void aRiseSoonAfterTheSameStagesSoundIsSilent() {
        var reading = atTheStage(200);
        leaveAndRise(reading, 5);
        assertEquals(1, game.sounds.size(), "100 ticks after the sound");
        game.seconds(4, player);
        assertEquals(1, game.sounds.size());
        game.seconds(1, player);
        assertEquals(2, game.sounds.size(), "its period went on from its last sound");
    }

    @Test
    void aRiseAfterTheGapIsHeardAtOnce() {
        var reading = atTheStage(6000);
        leaveAndRise(reading, 6);
        assertEquals(2, game.sounds.size(), "120 ticks after the sound");
    }

    @Test
    void aSilentRiseWithAShortPeriodKeepsTheGap() {
        var reading = atTheStage(20);
        leaveAndRise(reading, 2);
        assertEquals(1, game.sounds.size());
        game.seconds(2, player);
        assertEquals(1, game.sounds.size());
        game.seconds(1, player);
        assertEquals(2, game.sounds.size(), "100 ticks after the last sound");
    }

    @Test
    void theFirstRiseAfterDeathIsHeardWithinTheGap() {
        atTheStage(6000);
        player.alive = false;
        TestPlayer body = player.loggedInAgain();
        game.step.reborn(body);
        game.seconds(1, body);
        assertEquals(2, game.sounds.size());
    }

    @Test
    void theFirstRiseAfterCreativeIsHeardWithinTheGap() {
        atTheStage(6000);
        player.creative = true;
        game.seconds(1, player);
        player.creative = false;
        game.seconds(1, player);
        assertEquals(2, game.sounds.size());
    }

    @Test
    void onlyTheLargerOfTwoHarmsApplies() {
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 1), Stage.at(1).damage(2, 80));
        game.source("test:heat", StepFixture.HEAT, (who, position) -> Reading.of(60, 1), Stage.at(1).damage(1, 20));
        game.seconds(4, player);
        assertEquals(4, player.hurts.size());
        assertEquals(Set.of(new TestPlayer.Hurt("orthlib.heat", 1)), new HashSet<>(player.hurts));
    }

    @Test
    void aHarmTheGameRefusedIsTriedAgainInTheNextStep() {
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 1), Stage.at(1).damage(2, 80));
        player.invulnerable = true;
        game.seconds(2, player);
        player.invulnerable = false;
        game.seconds(1, player);
        assertEquals(1, player.hurts.size());
    }

    @Test
    void peacefulWarnsButNeverHarms() {
        game.peaceful = true;
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 1),
            Stage.at(1).damage(2, 80).message("test.harm").effect("minecraft:weakness", 1));
        game.seconds(10, player);
        assertEquals(List.of(), player.hurts);
        assertEquals(List.of("test.harm"), player.messages);
        assertTrue(player.effects.containsKey(MobEffects.WEAKNESS));
    }

    @Test
    void peacefulHoldsBackTheEffectsThatOnlyHarm() {
        game.peaceful = true;
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 1),
            Stage.at(1).effect("minecraft:wither", 1).effect("minecraft:poison", 2).effect("minecraft:instant_damage", 1)
                .effect("minecraft:weakness", 1).effect("minecraft:slowness", 1));
        game.seconds(10, player);
        assertEquals(Set.of(MobEffects.WEAKNESS, MobEffects.SLOWNESS), player.effects.keySet());
        game.peaceful = false;
        game.seconds(1, player);
        assertEquals(Set.of(MobEffects.WEAKNESS, MobEffects.SLOWNESS, MobEffects.WITHER, MobEffects.POISON),
            player.effects.keySet());
    }

    @Test
    void instantEffectsAreNeverGivenAndLoggedOnceForEachStage() {
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 0.5),
            Stage.at(0.5).effect("minecraft:instant_damage", 1).effect("minecraft:instant_health", 1),
            Stage.at(1).effect("minecraft:instant_damage", 2).effect("minecraft:weakness", 1));
        game.seconds(1, player);
        assertEquals(1, game.log.lines.size(), game.log.lines.toString());
        game.seconds(9, player, TestPlayer.create());
        assertEquals(Set.of(MobEffects.WEAKNESS), player.effects.keySet());
        assertEquals(2, game.log.lines.size(), game.log.lines.toString());
        assertTrue(game.log.lines.getFirst().contains("minecraft:instant_damage"), game.log.lines.getFirst());
    }

    @Test
    void aFasterHarmDoesNotWaitOutTheSlowerOnesPeriod() {
        game.source("test:air", StepFixture.AIR, (who, position) -> Reading.of(0.02, 0.05),
            Stage.at(0.5).damage(1, 1200), Stage.at(1).damage(2, 80));
        var harmedAt = new ArrayList<Integer>();
        for (int second = 1; second <= 30; second++) {
            int before = player.hurts.size();
            game.seconds(1, player);
            if (player.hurts.size() > before) harmedAt.add(second);
        }
        assertEquals(3, harmedAt.size(), harmedAt.toString());
        int full = harmedAt.get(1);
        assertTrue(full > 20 && full <= 24, "within one new period of the full load: " + harmedAt);
        assertEquals(full + 4, harmedAt.get(2));
    }

    @Test
    void creativeAndSpectatorClearTheLoad() {
        game.thinAir();
        game.seconds(10, player);
        player.creative = true;
        assertEquals(0, airAfter(1));
        assertNull(game.shown.getLast().status());
        player.creative = false;
        assertEquals(1.0 / 90, airAfter(1), EXACT);
        player.spectator = true;
        assertEquals(0, airAfter(1));
    }

    @Test
    void deathClearsTheLoadsAndTheDeadAreNotStepped() {
        game.thinAir();
        double load = airAfter(10);
        player.alive = false;
        assertEquals(load, airAfter(10));
        TestPlayer body = player.loggedInAgain();
        game.step.reborn(body);
        assertEquals(0, game.load(body, StepFixture.AIR));
        game.seconds(1, body);
        assertEquals(1.0 / 90, game.load(body, StepFixture.AIR), EXACT);
    }

    @Test
    void theClientIsToldOnlyWhatThePlayerWouldSee() {
        game.source("test:place", StepFixture.AIR, (who, position) -> Reading.of(0.026, 0.001));
        game.seconds(1, player);
        assertEquals(1, game.shown.size());
        game.seconds(10, player);
        assertEquals(3, game.shown.size(), "twice in ten seconds, each half a percent");
        var status = game.shown.getLast().status();
        assertNotNull(status);
        assertEquals(0.001, status.changePerSecond(), EXACT);
        assertEquals(1, status.uncovered());
        assertEquals(OptionalDouble.of(0.026), status.level());
        game.answer("test:full", StepFixture.AIR, need -> Cover.full());
        game.seconds(1, player);
        assertEquals(4, game.shown.size());
        assertEquals(game.step.status(player, StepFixture.AIR).orElseThrow(), game.shown.getLast().status());
    }

    @Test
    void anEntryInThePackFileReplacesTheCodeAnswerOfThatItem() {
        game.thinAir();
        game.answerItem("test:helmet", Items.IRON_HELMET, BodyPlace.HEAD, StepFixture.AIR,
            (need, stack) -> fail("replaced"));
        game.file = List.of(entry(Items.IRON_HELMET, 0.5, 1, 1));
        player.wear(new ItemStack(Items.IRON_HELMET));
        assertEquals(0.5 / 90, airAfter(1), EXACT);
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void aSlowPeriodIsPaidWhenItStartsAndOutlastsALogin() {
        game.thinAir();
        game.file = List.of(entry(Items.IRON_HELMET, 1, 1, 200));
        ItemStack worn = new ItemStack(Items.IRON_HELMET);
        player.wear(worn);
        game.seconds(5, player);
        assertEquals(1, worn.getItemDamage());
        TestPlayer back = player.loggedInAgain();
        back.wear(worn);
        game.step = game.newStep();
        game.seconds(5, back);
        assertEquals(1, worn.getItemDamage());
        game.seconds(1, back);
        assertEquals(2, worn.getItemDamage());
    }

    @Test
    void twoMasksEachPayForTheirOwnPeriod() {
        game.thinAir();
        game.file = List.of(entry("both", Items.IRON_HELMET, BodyPlace.INVENTORY, 0.5, 1, 100));
        ItemStack first = new ItemStack(Items.IRON_HELMET);
        ItemStack second = new ItemStack(Items.IRON_HELMET);
        player.inventory.mainInventory.set(5, first);
        player.inventory.mainInventory.set(6, second);
        assertEquals(10 * 0.25 / 90, airAfter(10), EXACT);
        assertEquals(2, first.getItemDamage());
        assertEquals(2, second.getItemDamage());
    }

    @Test
    void anEntryForAnItemWithoutDurabilityCountsAsNone() {
        game.thinAir();
        game.file = List.of(entry(Items.STICK, 1, 1, 1));
        player.wear(new ItemStack(Items.STICK));
        assertEquals(5.0 / 90, airAfter(5), EXACT);
        assertEquals(1, game.log.lines.size());
    }

    private static AnswerFile.Entry entry(Item item, double share, int durability, int everyTicks) {
        return entry("entry", item, BodyPlace.HEAD, share, durability, everyTicks);
    }

    private static AnswerFile.Entry entry(String id, Item item, BodyPlace place, double share, int durability,
            int everyTicks) {
        return new AnswerFile.Entry(new AnswerFile.Line(id, new AnswerFile.OfItem("minecraft:any", AnswerFile.ANY),
            Set.of(place), StepFixture.AIR, Cover.blocks(share),
            new AnswerFile.Spend(AnswerFile.Kind.DURABILITY, durability, everyTicks, "")), item, null, null);
    }
}
