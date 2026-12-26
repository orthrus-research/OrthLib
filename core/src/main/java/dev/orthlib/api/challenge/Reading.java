package dev.orthlib.api.challenge;

/**
 * What a source says about one challenge at one place: nothing here, hold, or a level and a rate.
 * <ul>
 * <li>{@link #nothing()}: the load falls, and no answer is asked.</li>
 * <li>{@link #hold()}: the load stays as it is, and no answer is asked.</li>
 * <li>{@link #of}: it is this bad here, in the challenge's unit, and hurts this fast. Answers are asked, even at rate
 * zero, which is a place that is unpleasant and not harmful.</li>
 * </ul>
 */
public final class Reading {

    private static final Reading NOTHING = new Reading(false, false, 0, 0);
    private static final Reading HOLD = new Reading(true, false, 0, 0);

    private final boolean hold;
    private final boolean measured;
    private final double level;
    private final double rate;

    private Reading(boolean hold, boolean measured, double level, double rate) {
        this.hold = hold;
        this.measured = measured;
        this.level = level;
        this.rate = rate;
    }

    /** Nothing here. */
    public static Reading nothing() {
        return NOTHING;
    }

    /** The load is frozen. */
    public static Reading hold() {
        return HOLD;
    }

    /**
     * A level and a rate.
     *
     * @param level how bad it is here, in the challenge's unit
     * @param rate the share of a full load gained each second with no cover, 0 or more
     * @throws IllegalArgumentException if a number is not finite, or the rate is below 0
     */
    public static Reading of(double level, double rate) {
        if (!Double.isFinite(level) || !Double.isFinite(rate) || rate < 0) {
            throw new IllegalArgumentException("Expected a finite level and a finite rate of 0 or more: level " + level
                + ", rate " + rate);
        }
        return new Reading(false, true, level, rate);
    }

    /** Whether the load is held. */
    public boolean isHold() {
        return hold;
    }

    /** Whether there is a level and a rate, so that answers are asked. */
    public boolean hasLevel() {
        return measured;
    }

    /** @throws IllegalStateException if there is no level */
    public double level() {
        requireLevel();
        return level;
    }

    /** @throws IllegalStateException if there is no level */
    public double rate() {
        requireLevel();
        return rate;
    }

    private void requireLevel() {
        if (!measured) throw new IllegalStateException("A reading without a level: " + this);
    }

    @Override
    public String toString() {
        if (measured) return "level " + level + " at rate " + rate;
        return hold ? "hold" : "nothing here";
    }
}
