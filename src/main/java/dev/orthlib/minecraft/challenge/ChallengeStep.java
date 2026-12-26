package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.ChallengeRegistry;
import dev.orthlib.api.challenge.Cover;
import dev.orthlib.api.challenge.LoadRules;
import dev.orthlib.api.challenge.Reading;
import dev.orthlib.api.challenge.Stage;
import dev.orthlib.api.ticks.ParticipantKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import org.apache.logging.log4j.Logger;
import org.jspecify.annotations.Nullable;

/**
 * The step of every player, once a second on the server thread, with players spread over the ticks between. One step
 * asks the sources, then the answers, moves and saves the loads, applies the stages and tells the client.
 */
final class ChallengeStep {

    /** The length of a step. */
    static final int TICKS = 20;
    /** How long a source or an answer that failed is left alone for that player, in ticks. */
    static final int PAUSE_TICKS = 60 * 20;

    /** How long after a stage's sound a new rise to that stage stays silent, in ticks. */
    private static final int RISE_GAP = 100;

    private static final int EFFECT_TICKS = 100;
    private static final int EFFECT_RENEWED_AT = 40;
    /** Rounding must not keep a load from being full: ninety times a ninetieth is a little less than 1. */
    private static final double ROUNDING = 1e-9;

    /** What a step needs from the running game, apart from the player. */
    interface Game {

        boolean peaceful(EntityPlayerMP player);

        /** @param status null once the challenge no longer does anything to the player */
        void show(EntityPlayerMP player, ChallengeKey challenge, @Nullable ChallengeStatus status);

        void play(EntityPlayerMP player, Stage.Sound sound);
    }

    /** @param stages lowest threshold first */
    record Source(ChallengeKey challenge, ChallengeSource source, double recoveryPerSecond, List<Stage> stages) {

        Source {
            stages = stages.stream().sorted(Comparator.comparingDouble(Stage::threshold)).toList();
        }
    }

    record General(ChallengeKey challenge, Answer answer) {
    }

    record OfItem(ChallengeKey challenge, Item item, Set<BodyPlace> places, ItemAnswer answer) {
    }

    /** What is kept for a player between steps. Only the loads are saved. */
    private static final class PlayerState {

        final PlayerLoads loads;
        final int slot;
        final Map<ChallengeKey, ChallengeStatus> current = new HashMap<>();
        final Map<ChallengeKey, ChallengeStatus> shown = new HashMap<>();
        final Map<ChallengeKey, Integer> untilSound = new HashMap<>();
        /** When a stage's sound was last played, on this player's clock, for {@link #RISE_GAP} at most. */
        final Map<StageOf, Long> sounded = new HashMap<>();
        /** By registration, until when on this player's clock it is not asked. */
        final Map<Object, Long> paused = new IdentityHashMap<>();
        long clock;
        int untilHarm;

        PlayerState(PlayerLoads loads, int slot) {
            this.loads = loads;
            this.slot = slot;
        }
    }

    private record StageOf(ChallengeKey challenge, Stage stage) {
    }

    /** A stack of the player's as listed, and the slot it is in. */
    private record Carried(ItemStack stack, int group, Set<BodyPlace> places, List<ItemStack> slots, int slot) {

        /** The stack in the slot now, as an answer may have put another one there. */
        ItemStack now() {
            return slots.get(slot);
        }

        void put(ItemStack other) {
            slots.set(slot, other);
        }
    }

    private interface Question {
        @Nullable Cover ask(Need need);
    }

    /** One answer to be asked in this step. */
    private record Ask(ChallengeKey challenge, Object registration, String name, int group, Question question) {
    }

    /** The registrations in the order a step needs them, made again whenever one changed. */
    private static final class Table {

        final Map<ChallengeKey, List<ChallengeRegistry.Entry<Source>>> sources = new TreeMap<>();
        final Map<ParticipantKey, Source> sourcesByName = new HashMap<>();
        final Map<ChallengeKey, List<Ask>> general = new HashMap<>();
        final Map<Item, List<ChallengeRegistry.Entry<OfItem>>> items = new IdentityHashMap<>();
        final Map<Item, List<AnswerFile.Entry>> file = new IdentityHashMap<>();
        final List<AnswerFile.Entry> effects = new ArrayList<>();
        final List<AnswerFile.Entry> pooled = new ArrayList<>();
    }

    private final ChallengeRegistry<Source> sources;
    private final ChallengeRegistry<General> general;
    private final ChallengeRegistry<OfItem> items;
    private final Supplier<List<AnswerFile.Entry>> file;
    private final Supplier<Optional<Set<String>>> fileIds;
    private final Game game;
    private final Logger log;

    private final Map<UUID, PlayerState> states = new HashMap<>();
    private final Set<Object> logged = Collections.newSetFromMap(new WeakHashMap<>());
    private final Set<String> unknownEffects = new HashSet<>();
    private Table table = new Table();
    private List<?> tableOf = List.of();
    private long tick;
    private int nextSlot;

    ChallengeStep(ChallengeRegistry<Source> sources, ChallengeRegistry<General> general, ChallengeRegistry<OfItem> items,
            Supplier<List<AnswerFile.Entry>> file, Supplier<Optional<Set<String>>> fileIds, Game game, Logger log) {
        this.sources = sources;
        this.general = general;
        this.items = items;
        this.file = file;
        this.fileIds = fileIds;
        this.game = game;
        this.log = log;
    }

    /** Steps the players whose turn it is in this tick. */
    void tick(List<EntityPlayerMP> players) {
        tick++;
        if (sources.snapshot().isEmpty()) {
            if (!states.isEmpty()) stop(players);
            return;
        }
        for (EntityPlayerMP player : List.copyOf(players)) {
            if (Math.floorMod(tick - state(player).slot, TICKS) == 0) step(player);
        }
    }

    /** The last source is gone: nothing is left to show, and the loads stay saved as they are. */
    private void stop(List<EntityPlayerMP> players) {
        for (EntityPlayerMP player : players) {
            PlayerState state = states.get(player.getUniqueID());
            if (state != null) hide(player, state);
        }
        states.clear();
    }

    void forget(EntityPlayerMP player) {
        states.remove(player.getUniqueID());
    }

    void forgetAll() {
        states.clear();
    }

    /** A dead player's new body starts with every load at zero. */
    void reborn(EntityPlayerMP player) {
        if (!states.containsKey(player.getUniqueID()) && !PlayerLoads.isSaved(player.getEntityData())) return;
        PlayerState state = state(player);
        clear(state);
        state.loads.write(player.getEntityData());
    }

    Optional<ChallengeStatus> status(EntityPlayerMP player, ChallengeKey challenge) {
        PlayerState state = states.get(player.getUniqueID());
        return state == null ? Optional.empty() : Optional.ofNullable(state.current.get(challenge));
    }

    private PlayerState state(EntityPlayerMP player) {
        return states.computeIfAbsent(player.getUniqueID(), id -> {
            PlayerLoads loads = PlayerLoads.read(player.getEntityData());
            for (var problem : loads.problems()) {
                log.warn("Saved challenge loads of {}, at {}: {}. {}", player.getName(), problem.path(), problem.message(),
                    loads.saved() ? "That part starts anew" : "They are kept as they are, and this session's are not saved");
            }
            fileIds.get().ifPresent(loads::keepTimeLeft);
            return new PlayerState(loads, nextSlot++ % TICKS);
        });
    }

    private static void clear(PlayerState state) {
        state.loads.clear();
        state.current.clear();
        state.untilSound.clear();
        state.sounded.clear();
        state.untilHarm = 0;
    }

    private void hide(EntityPlayerMP player, PlayerState state) {
        for (ChallengeKey challenge : state.shown.keySet()) game.show(player, challenge, null);
        state.shown.clear();
    }

    void step(EntityPlayerMP player) {
        if (!player.isEntityAlive()) return;
        PlayerState state = state(player);
        if (player.isCreative() || player.isSpectator()) {
            clear(state);
            hide(player, state);
            state.loads.write(player.getEntityData());
            return;
        }
        Table table = table();
        state.clock += TICKS;
        long stepId = state.loads.nextStep();
        BlockPos position = new BlockPos(player);
        List<Ask> ofItems = null;
        var outcome = new Outcome();
        for (var challenge : table.sources.entrySet()) {
            ChallengeKey key = challenge.getKey();
            Reading reading = Reading.nothing();
            ParticipantKey owner = null;
            var strongest = LoadRules.strongest(readings(player, state, position, challenge.getValue()));
            var saved = state.loads.get(key);
            if (strongest.isPresent()) {
                reading = strongest.get().value();
                owner = strongest.get().name();
            } else if (saved != null) {
                owner = saved.source();
            }
            Source source = owner == null ? null : table.sourcesByName.get(owner);
            // No load and nothing here; or the load of an absent source, which is kept until that source returns.
            if (source == null || !source.challenge().equals(key)) {
                state.current.remove(key);
                continue;
            }
            double load = state.loads.load(key);
            double uncovered = 1;
            if (reading.hasLevel()) {
                if (ofItems == null) ofItems = ofItems(player, state, table);
                var asks = new ArrayList<>(table.general.getOrDefault(key, List.of()));
                for (Ask ask : ofItems) if (ask.challenge().equals(key)) asks.add(ask);
                Reading here = reading;
                uncovered = LoadRules.uncovered(reading, asks, (ask, reaching) -> cover(state, ask, new Need(player,
                    position, key, here.level(), here.rate() > 0, load, TICKS, stepId, reaching)));
            }
            double next = LoadRules.next(load, reading, uncovered, TICKS, source.recoveryPerSecond());
            if (next > 1 - ROUNDING) next = 1;
            else if (next < ROUNDING) next = 0;
            state.loads.set(key, next, owner);
            if (next > 0 || reading.hasLevel()) {
                state.current.put(key, new ChallengeStatus(next, (next - load) * 20 / TICKS, uncovered,
                    reading.hasLevel() ? OptionalDouble.of(reading.level()) : OptionalDouble.empty(), reading.isHold()));
            } else {
                state.current.remove(key);
            }
            outcome.add(key, source.stages(), load, next);
            refuseInstantEffects(key, source.stages(), next);
        }
        state.current.keySet().retainAll(table.sources.keySet());
        state.loads.write(player.getEntityData());
        show(player, state);
        apply(player, state, outcome);
    }

    private List<ChallengeRegistry.Entry<Reading>> readings(EntityPlayerMP player, PlayerState state, BlockPos position,
            List<ChallengeRegistry.Entry<Source>> entries) {
        var readings = new ArrayList<ChallengeRegistry.Entry<Reading>>(entries.size());
        for (var entry : entries) {
            Reading reading = guarded(state, entry, "source " + entry.name().key(),
                () -> entry.value().source().read(player, position));
            if (reading != null) readings.add(new ChallengeRegistry.Entry<>(entry.name(), reading));
        }
        return readings;
    }

    private Cover cover(PlayerState state, Ask ask, Need need) {
        Cover cover = guarded(state, ask.registration(), "answer " + ask.name(), () -> ask.question().ask(need));
        return cover == null ? Cover.none() : cover;
    }

    /** What another mod's code replies, or null where it failed or is paused. */
    private <T> @Nullable T guarded(PlayerState state, Object registration, String what, Supplier<@Nullable T> code) {
        Long until = state.paused.get(registration);
        if (until != null) {
            if (state.clock < until) return null;
            state.paused.remove(registration);
        }
        Throwable failure = null;
        T reply = null;
        try {
            reply = code.get();
        } catch (Exception | LinkageError thrown) {
            failure = thrown;
        }
        if (reply != null) return reply;
        state.paused.put(registration, state.clock + PAUSE_TICKS);
        if (logged.add(registration)) {
            log.error("The challenge {} {}. It counts as none, and is asked again after a minute. Later failures are not "
                + "logged", what, failure == null ? "replied null" : "failed", failure);
        }
        return null;
    }

    private Table table() {
        var from = List.of(sources.snapshot(), general.snapshot(), items.snapshot(), file.get());
        boolean same = tableOf.size() == from.size();
        for (int i = 0; same && i < from.size(); i++) same = tableOf.get(i) == from.get(i);
        if (same) return table;
        var next = new Table();
        for (var entry : sources.snapshot()) {
            next.sources.computeIfAbsent(entry.value().challenge(), key -> new ArrayList<>()).add(entry);
            next.sourcesByName.put(entry.name(), entry.value());
        }
        for (var entry : general.snapshot()) {
            next.general.computeIfAbsent(entry.value().challenge(), key -> new ArrayList<>()).add(new Ask(
                entry.value().challenge(), entry, entry.name().key(), -1, need -> entry.value().answer().cover(need)));
        }
        for (var entry : items.snapshot()) {
            next.items.computeIfAbsent(entry.value().item(), item -> new ArrayList<>()).add(entry);
        }
        for (var entry : file.get()) {
            if (entry.effect() != null) next.effects.add(entry);
            if (entry.paysAsOne()) next.pooled.add(entry);
            for (Item item : entry.items()) next.file.computeIfAbsent(item, key -> new ArrayList<>()).add(entry);
        }
        table = next;
        tableOf = from;
        return next;
    }

    /**
     * Every answer of the player's own to be asked in this step: the pack's effects, then those of items worn, held and
     * carried, by name within each.
     */
    private List<Ask> ofItems(EntityPlayerMP player, PlayerState state, Table table) {
        if (table.items.isEmpty() && table.file.isEmpty() && table.effects.isEmpty()) return List.of();
        var asks = new ArrayList<Ask>();
        for (var entry : table.effects) {
            if (player.getActivePotionEffect(Objects.requireNonNull(entry.effect())) == null) continue;
            asks.add(new Ask(entry.line().challenge(), entry, entry.line().id(), -1, need -> entry.line().cover()));
        }
        var stacksOf = new IdentityHashMap<AnswerFile.Entry, Integer>();
        var together = new IdentityHashMap<AnswerFile.Entry, List<Carried>>();
        for (Carried carried : carried(player)) {
            ItemStack stack = carried.stack();
            var replaced = new HashSet<ChallengeKey>();
            for (var entry : table.file.getOrDefault(stack.getItem(), List.of())) {
                if (!entry.matches(stack)) continue;
                ChallengeKey challenge = entry.line().challenge();
                replaced.add(challenge);
                if (Collections.disjoint(entry.line().where(), carried.places())) continue;
                if (entry.paysAsOne()) {
                    together.computeIfAbsent(entry, key -> new ArrayList<>()).add(carried);
                    continue;
                }
                if (!Boolean.TRUE.equals(guarded(state, entry, "answer " + entry.line().id(),
                        () -> entry.canHoldPrice(stack)))) continue;
                int index = stacksOf.merge(entry, 1, Integer::sum) - 1;
                asks.add(new Ask(challenge, entry, entry.line().id(), carried.group(), need -> {
                    ItemStack now = carried.now();
                    return !now.isEmpty() && entry.matches(now)
                        ? entry.cover(need, now, state.loads, index) : Cover.none();
                }));
            }
            for (var entry : table.items.getOrDefault(stack.getItem(), List.of())) {
                OfItem answer = entry.value();
                if (replaced.contains(answer.challenge())
                        || Collections.disjoint(answer.places(), carried.places())) continue;
                asks.add(new Ask(answer.challenge(), entry, entry.name().key(), carried.group(), need -> {
                    ItemStack now = carried.now();
                    return !now.isEmpty() && now.getItem() == answer.item()
                        ? answer.answer().cover(need, now) : Cover.none();
                }));
            }
        }
        // One ask for each, however many stacks there are; paid time covers on without any.
        for (var entry : table.pooled) {
            List<Carried> stacks = together.getOrDefault(entry, List.of());
            if (stacks.isEmpty() && state.loads.timeLeft(entry.line().id(), 0) == 0) continue;
            int group = stacks.isEmpty() ? CARRIED_GROUP : stacks.getFirst().group();
            asks.add(new Ask(entry.line().challenge(), entry, entry.line().id(), group, need -> {
                // Carried ones go first, so that the one worn or held is the last to be spent.
                var now = stacks.reversed().stream().filter(carried -> entry.matches(carried.now())).toList();
                return entry.cover(need, now.stream().map(Carried::now).toList(),
                    (container, at) -> now.get(at).put(container), state.loads);
            }));
        }
        asks.sort(Comparator.comparingInt(Ask::group).thenComparing(Ask::name));
        return asks;
    }

    private static final Set<BodyPlace> IN_HAND = Set.of(BodyPlace.HANDS, BodyPlace.INVENTORY);
    private static final Set<BodyPlace> IN_INVENTORY = Set.of(BodyPlace.INVENTORY);
    /** The last group asked: what is carried and neither worn nor held. */
    private static final int CARRIED_GROUP = 2;
    /** By the game's armour slots, from the feet up. */
    private static final List<Set<BodyPlace>> WORN =
        List.of(Set.of(BodyPlace.FEET), Set.of(BodyPlace.LEGS), Set.of(BodyPlace.CHEST), Set.of(BodyPlace.HEAD));

    /** The player's own stacks, each once, listed before anything is asked so that one that breaks upsets nothing. */
    private static List<Carried> carried(EntityPlayerMP player) {
        InventoryPlayer inventory = player.inventory;
        var carried = new ArrayList<Carried>();
        for (int slot = WORN.size() - 1; slot >= 0; slot--) {
            add(carried, inventory.armorInventory, slot, 0, WORN.get(slot));
        }
        ItemStack held = inventory.getCurrentItem();
        if (!held.isEmpty()) add(carried, inventory.mainInventory, inventory.currentItem, 1, IN_HAND);
        for (int slot = 0; slot < inventory.offHandInventory.size(); slot++) {
            add(carried, inventory.offHandInventory, slot, 1, IN_HAND);
        }
        for (int slot = 0; slot < inventory.mainInventory.size(); slot++) {
            if (inventory.mainInventory.get(slot) != held) {
                add(carried, inventory.mainInventory, slot, CARRIED_GROUP, IN_INVENTORY);
            }
        }
        return carried;
    }

    private static void add(List<Carried> carried, List<ItemStack> slots, int slot, int group, Set<BodyPlace> places) {
        ItemStack stack = slots.get(slot);
        if (!stack.isEmpty()) carried.add(new Carried(stack, group, places, slots, slot));
    }

    private void show(EntityPlayerMP player, PlayerState state) {
        for (var now : state.current.entrySet()) {
            ChallengeStatus before = state.shown.get(now.getKey());
            if (before != null && !now.getValue().looksDifferentFrom(before)) continue;
            game.show(player, now.getKey(), now.getValue());
            state.shown.put(now.getKey(), now.getValue());
        }
        state.shown.keySet().removeIf(challenge -> {
            if (state.current.containsKey(challenge)) return false;
            game.show(player, challenge, null);
            return true;
        });
    }

    /** What the stages of all of a player's challenges come to in one step. */
    private static final class Outcome {

        final Map<String, Integer> effects = new HashMap<>();
        final List<String> messages = new ArrayList<>();
        /** For each challenge the highest stage that applies and has a sound. */
        final Map<ChallengeKey, Stage> sounds = new HashMap<>();
        /** Those whose sound is of a stage reached in this step. */
        final Set<ChallengeKey> newSounds = new HashSet<>();
        /** Those that fell below a stage with a sound in this step. */
        final Set<ChallengeKey> pastSounds = new HashSet<>();
        Stage.@Nullable Damage damage;
        @Nullable ChallengeKey harmedBy;

        void add(ChallengeKey challenge, List<Stage> stages, double before, double now) {
            String message = null;
            for (Stage stage : stages) {
                if (!stage.appliesAt(now)) {
                    if (!stage.appliesAt(before)) break;
                    if (stage.sound().isPresent()) pastSounds.add(challenge);
                    continue;
                }
                for (var effect : stage.effects()) effects.merge(effect.name(), effect.level(), Math::max);
                if (stage.sound().isPresent()) {
                    sounds.put(challenge, stage);
                    if (!stage.appliesAt(before)) newSounds.add(challenge);
                }
                if (stage.message().isPresent() && !stage.appliesAt(before)) message = stage.message().get();
                var harm = stage.damage().orElse(null);
                if (harm != null && (damage == null || harm.perTick() > damage.perTick())) {
                    damage = harm;
                    harmedBy = challenge;
                }
            }
            if (message != null) messages.add(message);
        }
    }

    /** Logs the instant effects that {@link #keep} refuses, once for each stage. */
    private void refuseInstantEffects(ChallengeKey challenge, List<Stage> stages, double load) {
        for (Stage stage : stages) {
            if (!stage.appliesAt(load)) break;
            for (var effect : stage.effects()) {
                Potion potion = Potion.getPotionFromResourceLocation(effect.name());
                if (potion != null && potion.isInstant() && logged.add(stage)) {
                    log.warn("The stage of {} at {} names an instant effect, {}, which cannot be kept on a player. It is "
                        + "not given; harm belongs in the stage's damage", challenge.key(), stage.threshold(),
                        effect.name());
                }
            }
        }
    }

    private void apply(EntityPlayerMP player, PlayerState state, Outcome outcome) {
        for (String message : outcome.messages) player.sendStatusMessage(new TextComponentTranslation(message), true);
        outcome.effects.forEach((name, level) -> keep(player, name, level - 1));
        state.untilSound.keySet().retainAll(outcome.sounds.keySet());
        state.sounded.values().removeIf(at -> state.clock - at > RISE_GAP);
        outcome.sounds.forEach((challenge, stage) -> {
            Stage.Sound sound = stage.sound().orElseThrow();
            var played = new StageOf(challenge, stage);
            Long at = state.sounded.get(played);
            boolean reached = outcome.newSounds.contains(challenge);
            int gap = at == null ? 0 : RISE_GAP - (int) (state.clock - at);
            int left = Math.min(state.untilSound.getOrDefault(challenge, 0) - TICKS, Math.max(sound.everyTicks(), gap));
            // Recovering is no reason to warn: the lower stage's sound begins a period of its own.
            if (outcome.pastSounds.contains(challenge)) left = sound.everyTicks();
            if (reached && at != null) {
                // Back at a stage heard a moment ago: its period goes on, but the gap is kept.
                left = Math.max(sound.everyTicks(), RISE_GAP) - (int) (state.clock - at);
            } else if (left <= 0 || reached) {
                // The period of a lower stage's sound does not hold back that of a stage just reached.
                game.play(player, sound);
                left = sound.everyTicks();
                state.sounded.put(played, state.clock);
            }
            state.untilSound.put(challenge, left);
        });
        state.untilHarm = Math.max(0, state.untilHarm - TICKS);
        // A slower harm from before does not hold back a faster one.
        if (outcome.damage != null) state.untilHarm = Math.min(state.untilHarm, outcome.damage.everyTicks());
        // Harm comes last, as it may kill the player.
        if (outcome.damage != null && outcome.harmedBy != null && state.untilHarm == 0 && !game.peaceful(player)
                && player.attackEntityFrom(cause(outcome.harmedBy), (float) outcome.damage.health())) {
            state.untilHarm = outcome.damage.everyTicks();
        }
    }

    /** The death message is {@code death.attack.<namespace>.<path>}. Armour does not help, as with drowning. */
    static DamageSource cause(ChallengeKey challenge) {
        return new DamageSource(challenge.key().replace(':', '.')).setDamageBypassesArmor();
    }

    /**
     * Gives or renews an effect. An instant one is never given: held on a player it would act in every tick. In a
     * peaceful world the game's own two effects that only harm are held back as a stage's damage is.
     */
    private void keep(EntityPlayerMP player, String name, int amplifier) {
        Potion potion = Potion.getPotionFromResourceLocation(name);
        if (potion == null) {
            if (unknownEffects.add(name)) log.warn("A challenge stage names an unknown effect: {}", name);
            return;
        }
        if (potion.isInstant()) return;
        if ((potion == MobEffects.WITHER || potion == MobEffects.POISON) && game.peaceful(player)) return;
        PotionEffect present = player.getActivePotionEffect(potion);
        if (present != null && (present.getAmplifier() > amplifier
                || present.getAmplifier() == amplifier && present.getDuration() > EFFECT_RENEWED_AT)) return;
        player.addPotionEffect(new PotionEffect(potion, EFFECT_TICKS, amplifier, true, false));
    }
}
