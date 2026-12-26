package dev.orthlib.verification.challenge;

import com.google.gson.GsonBuilder;
import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.minecraft.challenge.BodyPlace;
import dev.orthlib.minecraft.challenge.Challenges;
import dev.orthlib.minecraft.challenge.ItemAnswer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

/**
 * The scenario, in the server's own ticks and real time: the four reference answers side by side, then logout, death,
 * a change of dimension, creative, spectator and peaceful, with a crowd in the background whose steps are timed.
 */
public final class ChallengeScenario {

    private static final String AIR = StandardChallenges.AIR.key();
    private static final String ABSENT = "absentmod:cold";
    private static final double SLOW = 1.0 / 90;
    private static final int CROWD = 40;
    private static final int WARM_UP_TICKS = 600;
    private static final int GIVE_UP_TICKS = 6_000;
    private static final double LIMIT_MS = 0.05;

    private final MinecraftServer server;
    private final Path output;
    private final Map<UUID, ProbePlayer> players = new HashMap<>();
    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final Map<String, Object> measured = new LinkedHashMap<>();
    private final Map<UUID, Long> suitPaid = new HashMap<>();
    private boolean passed = true;
    private boolean done;
    private int tick = -1;

    private final ProbePlayer bare = player("Bare", SLOW);
    private final ProbePlayer helmet = player("Helmet", SLOW);
    private final ProbePlayer mask = player("Mask", SLOW);
    private final ProbePlayer roomOne = player("RoomOne", SLOW);
    private final ProbePlayer roomTwo = player("RoomTwo", SLOW);
    private final ProbePlayer suit = player("Suit", SLOW);
    private final ProbePlayer filter = player("Filter", SLOW);
    private final ProbePlayer cell = player("Cell", SLOW);
    private final ProbePlayer tank = player("Tank", SLOW);
    private final ProbePlayer leaver = player("Leaver", SLOW);
    private final ProbePlayer traveller = player("Traveller", SLOW);
    private final ProbePlayer frail = player("Frail", 0.1);
    private final ProbePlayer creative = player("Creative", SLOW);
    private final ProbePlayer spectator = player("Spectator", SLOW);
    private final ProbePlayer without = add(new ProbePlayer("NoOrthLib", Reading.of(80, SLOW), false));

    private int roomEnergy = 100_000;
    private int roomBooked;
    private int roomFirstTick = -1;
    private long stepBegan;
    private int stepsInTick;
    private final List<long[]> timings = new ArrayList<>();
    private double loadBefore;
    private int stepsBefore;
    private long stepIdBefore;
    private int diedAt = -1;
    private int peacefulAt = -1;
    private int harmsBefore;

    ChallengeScenario(MinecraftServer server, Path output) {
        this.server = server;
        this.output = output;
        for (int i = 0; i < CROWD; i++) player("Crowd" + i, 1.0 / 2_000);
        Challenges.source("probe:thin_air", StandardChallenges.AIR, 1.0 / 30,
            List.of(Stage.at(0.5).effect("minecraft:weakness", 1), Stage.at(1).damage(2, 80)), (who, where) -> {
                ProbePlayer player = players.get(who.getUniqueID());
                if (player == null) return Reading.nothing();
                player.steps++;
                stepsInTick++;
                atStep(player);
                return player.air;
            });
        Challenges.source("probe:heat", StandardChallenges.HEAT, 1.0 / 30, List.of(Stage.at(1).damage(2, 80)),
            (who, where) -> players.containsKey(who.getUniqueID()) ? players.get(who.getUniqueID()).heat : Reading.nothing());
        Challenges.answerItem("probe:helmet", ChallengeProbeMod.HELMET, BodyPlace.HEAD, StandardChallenges.AIR,
            (need, stack) -> pay(stack, need.ticks()));
        ItemAnswer once = (need, stack) -> {
            if (suitPaid.getOrDefault(need.player().getUniqueID(), -1L) == need.stepId()) return Cover.full();
            Cover cover = pay(stack, need.ticks());
            if (cover.share() > 0) suitPaid.put(need.player().getUniqueID(), need.stepId());
            return cover;
        };
        Challenges.answerItem("probe:suit_air", ChallengeProbeMod.SUIT, BodyPlace.CHEST, StandardChallenges.AIR, once);
        Challenges.answerItem("probe:suit_heat", ChallengeProbeMod.SUIT, BodyPlace.CHEST, StandardChallenges.HEAT, once);
        Challenges.answer("probe:room", StandardChallenges.AIR, need -> {
            UUID who = need.player().getUniqueID();
            boolean inside = who.equals(roomOne.profile.getId()) || who.equals(roomTwo.profile.getId());
            if (!inside || roomEnergy < need.ticks()) return Cover.none();
            if (roomFirstTick < 0) roomFirstTick = tick;
            roomBooked = Math.max(roomBooked, need.ticks());
            return Cover.full();
        });
    }

    private ProbePlayer player(String name, double airPerSecond) {
        return add(new ProbePlayer(name, Reading.of(80, airPerSecond), true));
    }

    private ProbePlayer add(ProbePlayer player) {
        players.put(player.profile.getId(), player);
        return player;
    }

    private static Cover pay(ItemStack stack, int ticks) {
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

    /** Before the player's 61st step, sixty steps have been paid for: one minute. */
    private void atStep(ProbePlayer player) {
        if (player.steps != 61) return;
        if (player == helmet) equal("helmet: energy for a minute", 1_200, 1_200 - energy(worn(player, 3)));
        if (player == mask) equal("mask: durability for a minute", 1_200, worn(player, 3).getItemDamage());
        if (player == suit) equal("suit: energy for a minute of two challenges", 1_200, 100_000 - energy(worn(player, 2)));
        if (player == filter) equal("filter: items left after two periods", 2, filter.body.inventory.mainInventory.get(9).getCount());
        if (player == cell) equal("cell: Forge Energy for a minute", 1_200, 100_000 - stored(worn(player, 2)));
        if (player == tank) equal("tank: fluid for a minute", 1_200, 2_000 - water(worn(player, 1)));
    }

    private static ItemStack worn(ProbePlayer player, int slot) {
        return player.body.inventory.armorInventory.get(slot);
    }

    private static int stored(ItemStack stack) {
        return stack.getCapability(CapabilityEnergy.ENERGY, null).getEnergyStored();
    }

    private static int water(ItemStack stack) {
        FluidStack there = FluidUtil.getFluidContained(stack);
        return there == null ? 0 : there.amount;
    }

    private void check(String what, boolean holds, Object seen) {
        checks.put(what, Map.of("passed", holds, "seen", String.valueOf(seen)));
        passed &= holds;
    }

    private void equal(String what, int expected, int seen) {
        check(what, expected == seen, seen + " of " + expected);
    }

    private void near(String what, double expected, double seen) {
        check(what, Math.abs(expected - seen) < 1e-6, seen + " of " + expected);
    }

    @SubscribeEvent
    public void onlyChallengesHarm(LivingAttackEvent event) {
        if (players.containsKey(event.getEntity().getUniqueID()) && !event.getSource().damageType.startsWith("orthlib.")) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void harmed(LivingDamageEvent event) {
        ProbePlayer player = players.get(event.getEntity().getUniqueID());
        if (player == null) return;
        if (player.harmedAtStep == 0) player.harmedAtStep = player.steps;
        player.harms++;
        player.lastHarmTick = tick;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beforeStep(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        stepsInTick = 0;
        stepBegan = System.nanoTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void afterStep(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done) return;
        long took = System.nanoTime() - stepBegan;
        if (tick >= WARM_UP_TICKS && stepsInTick > 0) timings.add(new long[] {took, stepsInTick});
        try {
            tick++;
            play();
            for (ProbePlayer player : players.values()) {
                if (player.body == null) continue;
                player.receive();
                if (!player.body.isEntityAlive()) continue;
                // What the network handler does for a real client: effects run out and timers go on.
                player.body.onUpdateEntity();
                // The frail player dies of the first harm; the others live through all of it. Food heals neither.
                player.body.setHealth(player == frail ? 1 : player.body.getMaxHealth());
            }
            if (roomBooked > 0) {
                roomEnergy--;
                roomBooked--;
            }
            if (tick > GIVE_UP_TICKS) throw new IllegalStateException("The scenario did not end");
        } catch (Exception | LinkageError failure) {
            failure.printStackTrace();
            check("the scenario ran", false, failure);
            finish();
        }
    }

    private void play() throws ReflectiveOperationException, IOException {
        switch (tick) {
            case 0 -> begin();
            case 200 -> {
                loadBefore = traveller.savedLoad(AIR);
                stepsBefore = traveller.steps;
                // Without a portal, which the game's own teleporter would look for.
                server.getPlayerList().transferPlayerToDimension(traveller.body, -1,
                    (world, body, yaw) -> body.setLocationAndAngles(0.5, 200, 0.5, yaw, 0));
                check("creative: a load to clear", creative.savedLoad(AIR) > 0.05, creative.savedLoad(AIR));
                creative.body.setGameType(GameType.CREATIVE);
                spectator.body.setGameType(GameType.SPECTATOR);
            }
            case 225 -> {
                for (ProbePlayer spared : List.of(creative, spectator)) {
                    near(spared.name + ": load", 0, spared.savedLoad(AIR));
                    check(spared.name + ": no status", Challenges.status(spared.body, StandardChallenges.AIR).isEmpty(), "");
                    check(spared.name + ": client told", !spared.told.getLast().present(), spared.told.getLast());
                    spared.body.setGameType(GameType.SURVIVAL);
                    spared.steps = 0;
                }
            }
            case 270 -> {
                equal("dimension change: in the Nether", -1, traveller.body.dimension);
                check("dimension change: went on stepping", traveller.steps - stepsBefore >= 3, traveller.steps - stepsBefore);
                near("dimension change: load goes on", loadBefore + (traveller.steps - stepsBefore) * SLOW,
                    traveller.savedLoad(AIR));
                near("creative: starts anew afterwards", creative.steps * SLOW, creative.savedLoad(AIR));
                near("spectator: starts anew afterwards", spectator.steps * SLOW, spectator.savedLoad(AIR));
            }
            case 300 -> logOut();
            case 310 -> logInAgain();
            case 370 -> {
                check("logout: stepped after the return", leaver.steps - stepsBefore >= 2, leaver.steps - stepsBefore);
                near("logout: load goes on", loadBefore + (leaver.steps - stepsBefore) * SLOW, leaver.savedLoad(AIR));
                near("logout: absent mod's load kept", 0.25, leaver.savedLoad(ABSENT));
                check("logout: step ids go on", leaver.saved().getLong("step") > stepIdBefore, "");
            }
            default -> { }
        }
        death();
        if (roomFirstTick >= 0 && tick == roomFirstTick + 1_200) {
            int spent = 100_000 - roomEnergy;
            check("room: energy for a minute, two players inside", Math.abs(spent - 1_200) <= 20, spent + " of 1200");
        }
        if (mask.harmedAtStep > 0 && mask.steps >= 185 && peacefulAt < 0) endOfReferences();
        if (peacefulAt >= 0) peaceful(tick - peacefulAt);
    }

    private void begin() throws ReflectiveOperationException {
        server.getEntityWorld().getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        server.setDifficultyForAllWorlds(EnumDifficulty.NORMAL);
        for (ProbePlayer player : players.values()) {
            player.logIn(server);
            player.body.setGameType(GameType.SURVIVAL);
        }
        var armour = helmet.body.inventory.armorInventory;
        armour.set(3, charged(ChallengeProbeMod.HELMET, 1_200));
        mask.body.inventory.armorInventory.set(3, new ItemStack(ChallengeProbeMod.MASK));
        suit.body.inventory.armorInventory.set(2, charged(ChallengeProbeMod.SUIT, 100_000));
        suit.heat = Reading.of(60, 1.0 / 60);
        filter.body.inventory.mainInventory.set(9, new ItemStack(ChallengeProbeMod.FILTER, 4));
        cell.body.inventory.armorInventory.set(2, new ItemStack(ChallengeProbeMod.CELL));
        var filled = new ItemStack(ChallengeProbeMod.TANK);
        filled.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null)
            .fill(new FluidStack(FluidRegistry.WATER, 2_000), true);
        tank.body.inventory.armorInventory.set(1, filled);
        for (ProbePlayer keeper : List.of(leaver, frail)) keeper.persisted().setTag("orthlib:challenges", absentLoad());
        frail.body.setHealth(1);
        var things = List.of(Items.APPLE, Items.IRON_INGOT, Items.STICK, Items.BREAD, Items.COAL, Items.IRON_PICKAXE);
        for (ProbePlayer player : players.values()) {
            if (!player.name.startsWith("Crowd")) continue;
            player.heat = Reading.of(60, 1.0 / 2_000);
            for (int i = 0; i < 36; i++) {
                player.body.inventory.mainInventory.set(i, new ItemStack(things.get(i % things.size())));
            }
            player.body.inventory.armorInventory.set(3, new ItemStack(ChallengeProbeMod.MASK));
            player.body.inventory.armorInventory.set(2, charged(ChallengeProbeMod.SUIT, 1_000_000));
        }
    }

    private static NBTTagCompound absentLoad() {
        var entry = new NBTTagCompound();
        entry.setDouble("load", 0.25);
        entry.setString("source", "absentmod:place");
        var loads = new NBTTagCompound();
        loads.setTag(ABSENT, entry);
        var root = new NBTTagCompound();
        root.setInteger("version", 1);
        root.setLong("step", 1_000);
        root.setTag("loads", loads);
        return root;
    }

    private void logOut() throws IOException {
        loadBefore = leaver.savedLoad(AIR);
        stepsBefore = leaver.steps;
        stepIdBefore = leaver.saved().getLong("step");
        leaver.logOut(server);
        leaver.body = null;
        check("logout: gone from the list",
            server.getPlayerList().getPlayerByUUID(leaver.profile.getId()) == null, "");
        Path file = server.getEntityWorld().getSaveHandler().getWorldDirectory().toPath()
            .resolve("playerdata").resolve(leaver.profile.getId() + ".dat");
        try (var in = Files.newInputStream(file)) {
            var onDisk = CompressedStreamTools.readCompressed(in).getCompoundTag("ForgeData")
                .getCompoundTag("PlayerPersisted").getCompoundTag("orthlib:challenges");
            measured.put("savedForm", onDisk.toString());
            near("logout: load on disk", loadBefore,
                onDisk.getCompoundTag("loads").getCompoundTag(AIR).getDouble("load"));
            check("logout: load is above zero", loadBefore > 0.1, loadBefore);
        }
    }

    private void logInAgain() throws ReflectiveOperationException {
        leaver.logIn(server);
        near("logout: load read back", loadBefore, leaver.savedLoad(AIR));
        check("logout: no status before the first step",
            Challenges.status(leaver.body, StandardChallenges.AIR).isEmpty(), "");
    }

    private void death() {
        if (diedAt < 0 && tick > 0 && !frail.body.isEntityAlive()) {
            diedAt = tick;
            equal("death: by the challenge, in the step its load was full", 10, frail.harmedAtStep);
            stepIdBefore(frail);
        } else if (diedAt >= 0 && tick == diedAt + 25) {
            frail.respawn(server);
            near("death: load", 0, frail.savedLoad(AIR));
            near("death: absent mod's load", 0, frail.savedLoad(ABSENT));
            frail.steps = 0;
        } else if (diedAt >= 0 && tick == diedAt + 70) {
            check("death: the new body is stepped", frail.steps >= 2, frail.steps);
            near("death: starts anew", frail.steps * 0.1, frail.savedLoad(AIR));
            check("death: step ids go on", frail.saved().getLong("step") > deathStepId, "");
            frail.air = Reading.nothing();
        }
    }

    private long deathStepId;

    private void stepIdBefore(ProbePlayer player) {
        deathStepId = player.saved().getLong("step");
    }

    private void endOfReferences() {
        equal("no answer: first harm, in seconds", 90, bare.harmedAtStep);
        equal("helmet: first harm, in seconds, empty after 60", 150, helmet.harmedAtStep);
        equal("mask: first harm, in seconds", 180, mask.harmedAtStep);
        equal("room: harm inside", 0, roomOne.harms + roomTwo.harms);
        equal("suit: harm", 0, suit.harms);
        equal("filter, cell and tank: harm", 0, filter.harms + cell.harms + tank.harms);
        equal("no OrthLib on the client: packets", 0, without.told.size());
        equal("no OrthLib on the client: first harm, in seconds", 90, without.harmedAtStep);
        // One packet when it starts; nothing changes after that.
        equal("packets to a fully covered player", 1, roomOne.told.size());
        check("packets while the load rises: at most one a step", bare.told.size() <= bare.steps,
            bare.told.size() + " in " + bare.steps + " steps");
        near("the client's last load", 1, bare.told.getLast().load());
        server.setDifficultyForAllWorlds(EnumDifficulty.PEACEFUL);
        peacefulAt = tick;
        harmsBefore = bare.harms;
    }

    private void peaceful(int since) {
        if (since == 160) {
            equal("peaceful: harm in eight seconds", 0, bare.harms - harmsBefore);
            check("peaceful: weakness stays", bare.body.isPotionActive(MobEffects.WEAKNESS), "");
            near("peaceful: load stays", 1, bare.savedLoad(AIR));
            server.setDifficultyForAllWorlds(EnumDifficulty.NORMAL);
        } else if (since == 200) {
            check("after peaceful: harm again", bare.harms > harmsBefore, bare.harms - harmsBefore);
            finish();
        }
    }

    private void finish() {
        done = true;
        time();
        var result = new LinkedHashMap<String, Object>();
        result.put("schema", 1);
        result.put("passed", passed);
        result.put("ticks", tick);
        result.put("checks", checks);
        result.put("measured", measured);
        try {
            Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(result) + "\n");
        } catch (IOException failure) {
            failure.printStackTrace();
        }
        server.initiateShutdown();
    }

    /** The whole of the tick's end is charged to the step, so other listeners only make it look slower. */
    private void time() {
        if (timings.isEmpty()) {
            check("time: measured", false, "nothing");
            return;
        }
        long steps = timings.stream().mapToLong(row -> row[1]).sum();
        double total = timings.stream().mapToLong(row -> row[0]).sum() / 1e6;
        double[] each = timings.stream().mapToDouble(row -> row[0] / 1e6 / row[1]).sorted().toArray();
        measured.put("steps", steps);
        measured.put("meanMsPerStep", total / steps);
        measured.put("medianMsPerStep", each[each.length / 2]);
        measured.put("p99MsPerStep", each[(int) (each.length * 0.99)]);
        measured.put("maxMsPerStep", Arrays.stream(each).max().orElse(0));
        measured.put("players", players.size());
        check("time: mean per player and step, in ms", total / steps < LIMIT_MS, total / steps + ", limit " + LIMIT_MS);
        check("time: median, in ms", each[each.length / 2] < LIMIT_MS, each[each.length / 2]);
    }
}
