package dev.orthlib.api.challenge;

/**
 * The challenges OrthLib names, so that a mod that owns a place and a mod that answers agree without knowing each
 * other. A key's unit never changes.
 */
public final class StandardChallenges {

    /**
     * {@code orthlib:air}: the oxygen available, as a share of surface air, 0 to 1. Lower is worse. It means oxygen,
     * not toxins: something that supplies air answers it, a filter mask does not.
     */
    public static final ChallengeKey AIR = new ChallengeKey("orthlib:air");

    /** {@code orthlib:heat}: the temperature in degrees Celsius. Higher is worse. */
    public static final ChallengeKey HEAT = new ChallengeKey("orthlib:heat");

    private StandardChallenges() {
    }
}
