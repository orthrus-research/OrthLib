package dev.orthlib.minecraft.challenge;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.ticks.ParticipantKey;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PlayerLoadsTest {

    private static final ChallengeKey OTHER = new ChallengeKey("gone:cold");
    private static final ParticipantKey PLACE = new ParticipantKey("test:place");

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Far past the clock, so that ids go on from here. */
    private static final long STEP = 9_000_000_000L;

    private static NBTTagCompound data(String form) throws Exception {
        var persisted = new NBTTagCompound();
        persisted.setTag(PlayerLoads.TAG, JsonToNBT.getTagFromJson(form));
        var data = new NBTTagCompound();
        data.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
        return data;
    }

    private static NBTTagCompound form(NBTTagCompound data) {
        return data.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG).getCompoundTag(PlayerLoads.TAG);
    }

    @Test
    void theSavedFormIsThis() throws Exception {
        var data = data("{version:1,step:9000000000L}");
        var loads = PlayerLoads.read(data);
        assertEquals(STEP + 1, loads.nextStep());
        loads.set(StepFixture.AIR, 0.25, PLACE);
        loads.setTimeLeft("somemod:mask any orthlib:air head", 1, 80);
        loads.write(data);
        assertEquals(JsonToNBT.getTagFromJson("""
            {version:1,step:9000000001L,loads:{"orthlib:air":{load:0.25d,source:"test:place"}},
             timeLeft:{"somemod:mask any orthlib:air head":[I;0,80]}}"""), form(data));

        var again = PlayerLoads.read(data);
        assertEquals(new PlayerLoads.Load(0.25, PLACE), again.get(StepFixture.AIR));
        assertEquals(80, again.timeLeft("somemod:mask any orthlib:air head", 1));
        assertEquals(STEP + 2, again.nextStep());
        assertEquals(List.of(), again.problems());
    }

    @Test
    void loadsAndTheirRecoveryOutlastALogin() {
        var game = new StepFixture();
        var harmful = new boolean[] {true};
        game.source("test:place", StepFixture.AIR,
            (who, position) -> harmful[0] ? StepFixture.THIN : Reading.nothing());
        TestPlayer player = TestPlayer.create();
        game.seconds(45, player);
        long step = form(player.getEntityData()).getLong("step");
        TestPlayer back = player.loggedInAgain();
        game.step = game.newStep();
        harmful[0] = false;
        game.seconds(1, back);
        assertEquals(0.4, game.load(back, StepFixture.AIR), 1e-9);
        assertTrue(form(back.getEntityData()).getLong("step") > step);
    }

    @Test
    void stepIdsLostInACrashAreNotGivenOutAgain() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        // Saved a minute ago; the sixty ids since then went with the crash.
        var saved = data("{version:1,step:" + (now - 60) + "L}");
        assertTrue(PlayerLoads.read(saved).nextStep() > now);
        // A clock set back does not lead back either.
        assertEquals(STEP + 1, PlayerLoads.read(data("{version:1,step:9000000000L}")).nextStep());
    }

    @Test
    void aPlayerOnlyEverInCreativeSavesAWholeForm() {
        var game = new StepFixture();
        game.thinAir();
        TestPlayer player = TestPlayer.create();
        player.creative = true;
        game.seconds(3, player);
        assertTrue(form(player.getEntityData()).hasKey("step"));
        game.step = game.newStep();
        game.seconds(3, player.loggedInAgain());
        assertEquals(List.of(), game.log.lines);
    }

    @Test
    void paidTimeOfEntriesThePackFileNoLongerHasIsDroppedAtLogin() throws Exception {
        var data = data("{version:1,step:5L,timeLeft:{kept:[I;5],gone:[I;0,7],damaged:\"x\"}}");
        var game = new StepFixture();
        game.thinAir();
        game.fileIds = Optional.of(Set.of("kept", "new"));
        TestPlayer player = TestPlayer.withData(data, UUID.randomUUID());
        game.seconds(1, player);
        assertEquals(JsonToNBT.getTagFromJson("{kept:[I;5]}"), form(player.getEntityData()).getTag("timeLeft"));
        var loads = PlayerLoads.read(player.getEntityData());
        assertEquals(5, loads.timeLeft("kept", 0));
        assertEquals(0, loads.timeLeft("gone", 1));

        game.fileIds = Optional.of(Set.of());
        TestPlayer back = player.loggedInAgain();
        game.step = game.newStep();
        game.seconds(1, back);
        assertFalse(form(back.getEntityData()).hasKey("timeLeft"));
    }

    @Test
    void paidTimeIsKeptWhileThePackFileHasAnError() throws Exception {
        var data = data("{version:1,step:5L,timeLeft:{kept:[I;5],gone:[I;0,7]}}");
        var game = new StepFixture();
        game.thinAir();
        TestPlayer player = TestPlayer.withData(data, UUID.randomUUID());
        game.seconds(1, player);
        assertEquals(form(data).getTag("timeLeft"), form(player.getEntityData()).getTag("timeLeft"));
    }

    @Test
    void whatThisVersionDoesNotKnowIsKept() throws Exception {
        var data = data("""
            {version:1,step:5L,extra:{a:1},loads:{"gone:cold":{load:0.5d,source:"gone:place",more:7},
             "orthlib:air":{load:0.5d,source:"test:place",note:"x"}}}""");
        var game = new StepFixture();
        game.source("test:place", StepFixture.AIR, (who, position) -> StepFixture.THIN);
        TestPlayer player = TestPlayer.withData(data, UUID.randomUUID());
        game.seconds(3, player);
        NBTTagCompound saved = form(player.getEntityData());
        NBTTagCompound before = form(data);
        assertEquals(before.getTag("extra"), saved.getTag("extra"));
        assertEquals(before.getCompoundTag("loads").getTag("gone:cold"), saved.getCompoundTag("loads").getTag("gone:cold"));
        assertEquals("x", saved.getCompoundTag("loads").getCompoundTag("orthlib:air").getString("note"));
        assertEquals(0.5, PlayerLoads.read(player.getEntityData()).load(OTHER));
        assertEquals(0.5 + 3.0 / 90, game.load(player, StepFixture.AIR), 1e-9);
    }

    @Test
    void aDamagedEntryCostsOnlyItself() throws Exception {
        for (String broken : List.of("{load:2d,source:\"test:place\"}", "{load:-1d,source:\"test:place\"}",
                "{load:0.5f,source:\"test:place\"}", "{load:0.5d}", "{load:0.5d,source:\"no name\"}", "\"text\"")) {
            var data = data("{version:1,step:5L,loads:{\"orthlib:air\":" + broken
                + ",\"orthlib:heat\":{load:0.5d,source:\"test:place\"}}}");
            var loads = PlayerLoads.read(data);
            assertEquals(1, loads.problems().size(), broken);
            assertEquals(0, loads.load(StepFixture.AIR), broken);
            assertEquals(0.5, loads.load(StepFixture.HEAT), broken);
            loads.write(data);
            assertEquals(List.of(), PlayerLoads.read(data).problems(), "reported once: " + broken);
            assertFalse(form(data).getCompoundTag("loads").hasKey("orthlib:air"), broken);
            assertEquals(0.5, PlayerLoads.read(data).load(StepFixture.HEAT), broken);
            loads.set(StepFixture.AIR, 0.1, PLACE);
            loads.write(data);
            assertEquals(0.1, PlayerLoads.read(data).load(StepFixture.AIR), broken);
        }
        var data = data("{version:1,step:5L,loads:\"text\"}");
        assertEquals(1, PlayerLoads.read(data).problems().size());
        assertEquals(List.of(), PlayerLoads.read(data).problems());
    }

    @Test
    void aDamagedSaveStartsAnewWithStepIdsNeverUsedBefore() throws Exception {
        long now = System.currentTimeMillis() / 1000;
        for (String broken : List.of("{}", "{version:\"1\",step:5L}", "{version:0,step:5L}")) {
            var data = data(broken);
            var loads = PlayerLoads.read(data);
            assertEquals(1, loads.problems().size(), broken);
            assertTrue(loads.nextStep() > now, broken);
            loads.set(StepFixture.AIR, 0.1, PLACE);
            loads.write(data);
            assertEquals(List.of(), PlayerLoads.read(data).problems(), broken);
            assertEquals(0.1, PlayerLoads.read(data).load(StepFixture.AIR), broken);
        }
        var data = data("{}");
        data.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG).setTag(PlayerLoads.TAG, new NBTTagString("text"));
        assertEquals(1, PlayerLoads.read(data).problems().size());

        var step = data("{version:1,step:-3L,loads:{\"orthlib:air\":{load:0.5d,source:\"test:place\"}}}");
        assertTrue(PlayerLoads.read(step).nextStep() > now);
        assertEquals(0.5, PlayerLoads.read(step).load(StepFixture.AIR));
    }

    @Test
    void aLaterVersionIsLeftAlone() throws Exception {
        for (String version : List.of("2", "2b", "2s", "2L", "2f", "2d")) {
            staysAsItIs(data("{version:" + version + ",step:5L,loads:[1,2]}"), "version " + version);
        }
        staysAsItIs(tooManyNodes("{version:2}"), "a later version with too many nodes");
        staysAsItIs(tooDeep("{version:2}"), "a later version that is too deep");
        staysAsItIs(tooDeep("{version:2s}"), "a later version as a short that is too deep");
    }

    @Test
    void aFormPastTheLimitsIsLeftAlone() throws Exception {
        String form = "{version:1,step:5L,loads:{\"orthlib:air\":{load:0.5d,source:\"test:place\"}}}";
        staysAsItIs(tooManyNodes(form), "too many nodes");
        staysAsItIs(tooDeep(form), "too deep");
    }

    private static NBTTagCompound tooManyNodes(String form) throws Exception {
        var data = data(form);
        // Lists within the limit of each, together past the limit of nodes.
        for (int i = 0; i < 10; i++) {
            var list = new NBTTagList();
            for (int j = 0; j < 10_000; j++) list.appendTag(new NBTTagInt(j));
            form(data).setTag("list" + i, list);
        }
        return data;
    }

    private static NBTTagCompound tooDeep(String form) throws Exception {
        var data = data(form);
        NBTTagCompound inner = form(data);
        for (int depth = 0; depth < 200; depth++) {
            var next = new NBTTagCompound();
            inner.setTag("deeper", next);
            inner = next;
        }
        return data;
    }

    private static void staysAsItIs(NBTTagCompound data, String what) {
        var game = new StepFixture();
        game.thinAir();
        game.fileIds = Optional.of(Set.of());
        TestPlayer player = TestPlayer.withData(data, UUID.randomUUID());
        assertEquals(90, game.secondsToHarm(player, 100), "the loads still work in this session: " + what);
        player.creative = true;
        game.seconds(1, player);
        game.step.reborn(player);
        assertEquals(form(data), form(player.getEntityData()), what);
        assertEquals(1, game.log.lines.size(), game.log.lines.toString());
        assertTrue(game.log.lines.getFirst().contains("kept as they are"), game.log.lines.getFirst());
    }

    @Test
    void clearingRemovesEveryLoad() throws Exception {
        var data = data("{version:1,step:9000000000L,extra:1,loads:{\"gone:cold\":{load:0.5d,source:\"gone:place\"}},"
            + "timeLeft:{a:[I;5]}}");
        var loads = PlayerLoads.read(data);
        loads.clear();
        loads.write(data);
        assertEquals(JsonToNBT.getTagFromJson("{version:1,step:9000000000L,extra:1}"), form(data));
    }
}
