package dev.orthlib.api.challenge;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * The arithmetic of one step of one challenge: which source's reading counts, what stays uncovered after the answers,
 * and the load that follows.
 */
public final class LoadRules {

    private static final double TICKS_PER_SECOND = 20;

    private LoadRules() {
    }

    /**
     * The source that counts where several speak, ranked by what its reading does to the load, worst first: a level
     * with a rate above 0 (the higher rate wins), then hold, then a level at rate 0. So a harmful place beats another
     * source's hold, and a harmless level never makes a held load fall. Among equals the first name in name order
     * wins, so the order in which the readings are passed changes nothing. A source that says nothing here never wins.
     *
     * <p>When no source wins, the load falls at the recovery speed of the last source that won, which the game side
     * remembers with the saved load, and that source's stages keep applying until the load is 0.
     *
     * @param readings what each source says, under its own name; the names differ, as in a {@link ChallengeRegistry}
     * @return the winning source's entry, or empty if there is none or all say nothing here
     * @throws NullPointerException if the collection or an entry is null
     */
    public static Optional<ChallengeRegistry.Entry<Reading>> strongest(
            Collection<ChallengeRegistry.Entry<Reading>> readings) {
        ChallengeRegistry.Entry<Reading> strongest = null;
        for (var entry : readings) {
            Objects.requireNonNull(entry, "A source's reading");
            if (rank(entry.value()) > 0 && (strongest == null || beats(entry, strongest))) strongest = entry;
        }
        return Optional.ofNullable(strongest);
    }

    private static boolean beats(ChallengeRegistry.Entry<Reading> entry, ChallengeRegistry.Entry<Reading> other) {
        Reading reading = entry.value();
        int rank = rank(reading);
        int otherRank = rank(other.value());
        if (rank != otherRank) return rank > otherRank;
        if (rank == 3 && reading.rate() != other.value().rate()) return reading.rate() > other.value().rate();
        return entry.name().compareTo(other.name()) < 0;
    }

    private static int rank(Reading reading) {
        if (reading.hasLevel()) return reading.rate() > 0 ? 3 : 1;
        return reading.isHold() ? 2 : 0;
    }

    /**
     * Asks the answers in the order given and returns the share of the exposure that none of them blocked. It starts
     * at 1, and after each reply <b>uncovered = uncovered &times; (1 - share)</b>, so two halves leave 0.25 (they block
     * 75%), and the same covers leave the same share in any order, up to rounding. No answer is asked where the reading
     * has no level (nothing here, or hold), and none after the share has reached 0. Answers are asked at rate zero.
     *
     * @param reply called with an answer and the share still reaching it. It must return a cover: a caller that lets an
     *     answer fail turns the failure into {@link Cover#none()}
     * @return the uncovered share, 1 where no answer was asked
     * @throws NullPointerException if a reply is null
     */
    public static <A> double uncovered(Reading reading, List<? extends A> answers,
            BiFunction<? super A, Double, Cover> reply) {
        Objects.requireNonNull(reading);
        Objects.requireNonNull(answers);
        Objects.requireNonNull(reply);
        double uncovered = 1;
        if (!reading.hasLevel()) return uncovered;
        for (A answer : answers) {
            if (uncovered == 0) break;
            uncovered *= 1 - Objects.requireNonNull(reply.apply(answer, uncovered), "An answer's cover").share();
        }
        return uncovered;
    }

    /**
     * The load after a step. A held load stays. Otherwise, where there is a level and both its rate and the uncovered
     * share are above 0, the load grows by rate &times; uncovered &times; time; in every other case, nothing here
     * included, it falls by the recovery speed &times; time. The result stays from 0 to 1.
     *
     * @param load the load before the step, 0 to 1
     * @param uncovered the share still reaching the player, 0 to 1
     * @param ticks the length of the step, normally 20
     * @param recoveryPerSecond the share of a full load lost each second while the load falls, 0 or more
     * @throws IllegalArgumentException if a number is outside its range or is not finite
     */
    public static double next(double load, Reading reading, double uncovered, int ticks, double recoveryPerSecond) {
        if (!(load >= 0 && load <= 1) || !(uncovered >= 0 && uncovered <= 1) || ticks < 0
                || !(recoveryPerSecond >= 0 && Double.isFinite(recoveryPerSecond))) {
            throw new IllegalArgumentException("Outside the range of a step: load " + load + ", uncovered " + uncovered
                + ", ticks " + ticks + ", recovery " + recoveryPerSecond);
        }
        if (reading.isHold()) return load;
        double seconds = ticks / TICKS_PER_SECOND;
        if (reading.hasLevel() && reading.rate() > 0 && uncovered > 0) {
            return Math.min(1, load + reading.rate() * uncovered * seconds);
        }
        return Math.max(0, load - recoveryPerSecond * seconds);
    }
}
