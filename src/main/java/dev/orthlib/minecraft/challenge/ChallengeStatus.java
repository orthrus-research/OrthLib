package dev.orthlib.minecraft.challenge;

import java.util.OptionalDouble;

/**
 * What one challenge does to one player now. These five values are also all that a client is told.
 *
 * <p>Only OrthLib makes these. The record may gain components before OrthLib 1.0, so read it by its methods and use
 * neither its constructor nor a record pattern.
 *
 * @param load 0 (safe) to 1 (being harmed)
 * @param changePerSecond by how much the load moved in the last step, as a share of a full load per second; negative
 *     while it falls
 * @param uncovered the share of the exposure that no answer blocked; 1 where none was asked
 * @param level how bad it is here, in the challenge's unit; empty where there is nothing here or the load is held
 * @param hold whether the load is held
 */
public record ChallengeStatus(double load, double changePerSecond, double uncovered, OptionalDouble level,
        boolean hold) {

    private static final double LOAD_STEP = 0.005;
    private static final double UNCOVERED_STEP = 0.01;
    private static final double RELATIVE_STEP = 0.01;

    /** Whether a player could see the difference. Reaching or leaving 0 and 1 always counts. */
    boolean looksDifferentFrom(ChallengeStatus other) {
        return hold != other.hold || level.isPresent() != other.level.isPresent()
            || moved(load, other.load, LOAD_STEP) || atEnd(load) != atEnd(other.load)
            || moved(uncovered, other.uncovered, UNCOVERED_STEP) || (uncovered == 0) != (other.uncovered == 0)
            || movedRelative(changePerSecond, other.changePerSecond)
            || movedRelative(level.orElse(0), other.level.orElse(0));
    }

    private static boolean atEnd(double share) {
        return share == 0 || share == 1;
    }

    private static boolean moved(double now, double before, double step) {
        return Math.abs(now - before) >= step;
    }

    private static boolean movedRelative(double now, double before) {
        return Math.abs(now - before) > RELATIVE_STEP * Math.max(Math.abs(now), Math.abs(before));
    }
}
