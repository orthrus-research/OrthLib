package dev.orthlib.api.challenge;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A step on the way to harm, set by the mod that owns a place: it applies while the load is at or above its threshold.
 * A stage from {@link #at} does nothing yet; each of the other methods returns a copy that also does one more thing:
 *
 * <pre>{@code Stage.at(0.7).message("somemod.air.low").effect("minecraft:weakness", 1)
 * Stage.at(1).damage(2, 80)}</pre>
 *
 * <p>Several stages may apply at one load. Then every effect of theirs is given, but only the highest of them that
 * names a sound is heard, and only the one that harms fastest harms. The names of effects, sounds and messages are
 * plain text, so this type needs no game classes. The game side looks them up; one it does not know is logged and
 * skipped.
 */
public final class Stage {

    /** The shortest time between two sounds or two harms, in ticks: stages are applied once a second. */
    public static final int SHORTEST_PERIOD = 20;

    private static final int MAX_NAME_LENGTH = 256;
    private static final int MAX_EFFECT_LEVEL = 128;
    private static final Pattern NAME = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * A potion effect kept on the player while the stage applies. It ends within a few seconds after.
     *
     * <p>This record may gain components before OrthLib 1.0. Make one with {@link Stage#effect}, and read it by its methods
     * and not by a record pattern.
     *
     * @param name the effect's registry name, such as {@code minecraft:weakness}
     * @param level 1 for the first level (Weakness I), at most 128
     */
    public record Effect(String name, int level) {

        public Effect {
            requireName(name, "An effect");
            if (level < 1 || level > MAX_EFFECT_LEVEL) {
                throw new IllegalArgumentException("An effect's level is from 1 to " + MAX_EFFECT_LEVEL + ": " + level);
            }
        }
    }

    /**
     * Harm done when the stage is reached and again after each period while it applies. It is never done in a peaceful
     * world. Where several challenges harm a player at once, only the one with the most health per tick does.
     *
     * <p>This record may gain components before OrthLib 1.0. Make one with {@link Stage#damage}, and read it by its methods
     * and not by a record pattern.
     *
     * @param health in half hearts, above 0
     * @param everyTicks the period, at least {@link #SHORTEST_PERIOD}. It is counted in whole steps of a second
     */
    public record Damage(double health, int everyTicks) {

        public Damage {
            if (!(health > 0 && Double.isFinite(health))) {
                throw new IllegalArgumentException("Damage is above 0 and finite: " + health);
            }
            requirePeriod(everyTicks);
        }

        /** What two damages are compared by. */
        public double perTick() {
            return health / everyTicks;
        }
    }

    /**
     * A sound only the player hears, when the stage is reached and again after each period while it applies.
     *
     * <p>This record may gain components before OrthLib 1.0. Make one with {@link Stage#sound}, and read it by its methods
     * and not by a record pattern.
     *
     * @param name the sound event's name, such as {@code minecraft:entity.player.breath}. The client looks it up
     * @param volume above 0
     * @param pitch from 0.5 to 2
     * @param everyTicks the period, at least {@link #SHORTEST_PERIOD}. It is counted in whole steps of a second
     */
    public record Sound(String name, double volume, double pitch, int everyTicks) {

        public Sound {
            requireName(name, "A sound");
            if (!(volume > 0 && Double.isFinite(volume))) {
                throw new IllegalArgumentException("A sound's volume is above 0 and finite: " + volume);
            }
            if (!(pitch >= 0.5 && pitch <= 2)) {
                throw new IllegalArgumentException("A sound's pitch is from 0.5 to 2: " + pitch);
            }
            requirePeriod(everyTicks);
        }
    }

    private final double threshold;
    private final List<Effect> effects;
    private final Optional<Damage> damage;
    private final Optional<String> message;
    private final Optional<Sound> sound;

    private Stage(double threshold, List<Effect> effects, Optional<Damage> damage, Optional<String> message,
            Optional<Sound> sound) {
        this.threshold = threshold;
        this.effects = effects;
        this.damage = damage;
        this.message = message;
        this.sound = sound;
    }

    /**
     * A stage from the given load on.
     *
     * @param threshold the load, above 0 (safe) and at most 1 (being harmed)
     * @throws IllegalArgumentException if the threshold is not above 0 and at most 1, NaN included
     */
    public static Stage at(double threshold) {
        if (!(threshold > 0 && threshold <= 1)) {
            throw new IllegalArgumentException("A stage is at a load above 0 and at most 1: " + threshold);
        }
        return new Stage(threshold, List.of(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /**
     * This stage with one more {@link Effect}. Effects are for warnings such as weakness and slowness; harm belongs in
     * {@link #damage}. The game side never gives an instant effect, such as {@code minecraft:instant_damage}, and holds
     * back {@code minecraft:wither} and {@code minecraft:poison} in a peaceful world. It cannot recognise a harmful effect
     * of another mod: that one hurts in a peaceful world too, and beside the damage of other stages.
     */
    public Stage effect(String name, int level) {
        var next = new ArrayList<>(effects);
        next.add(new Effect(name, level));
        return new Stage(threshold, List.copyOf(next), damage, message, sound);
    }

    /** This stage with the given {@link Damage} in place of any it had. */
    public Stage damage(double health, int everyTicks) {
        return new Stage(threshold, effects, Optional.of(new Damage(health, everyTicks)), message, sound);
    }

    /**
     * This stage with a line above the hotbar, in place of any it had. It is shown once each time the load rises to the
     * stage. Where one step reaches several stages, the highest one's is shown.
     *
     * @param translationKey a key of the client's language file; text that is no key is shown as it is
     */
    public Stage message(String translationKey) {
        Objects.requireNonNull(translationKey);
        if (translationKey.isBlank() || translationKey.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("A message is a translation key of 1 to " + MAX_NAME_LENGTH + " characters");
        }
        return new Stage(threshold, effects, damage, Optional.of(translationKey), sound);
    }

    /** This stage with the given {@link Sound} in place of any it had. */
    public Stage sound(String name, double volume, double pitch, int everyTicks) {
        return new Stage(threshold, effects, damage, message, Optional.of(new Sound(name, volume, pitch, everyTicks)));
    }

    public double threshold() {
        return threshold;
    }

    public List<Effect> effects() {
        return effects;
    }

    public Optional<Damage> damage() {
        return damage;
    }

    public Optional<String> message() {
        return message;
    }

    public Optional<Sound> sound() {
        return sound;
    }

    /** Whether this stage applies at the given load. */
    public boolean appliesAt(double load) {
        return load >= threshold;
    }

    @Override
    public String toString() {
        return "stage at " + threshold;
    }

    private static void requireName(String name, String what) {
        Objects.requireNonNull(name);
        if (name.length() > MAX_NAME_LENGTH || !NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(what + "'s name is namespace:path in lowercase: " + name);
        }
    }

    private static void requirePeriod(int everyTicks) {
        if (everyTicks < SHORTEST_PERIOD) {
            throw new IllegalArgumentException("A period is at least " + SHORTEST_PERIOD + " ticks: " + everyTicks);
        }
    }
}
