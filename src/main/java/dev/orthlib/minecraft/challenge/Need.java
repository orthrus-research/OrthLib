package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;

/** What OrthLib asks of an answer: one player, one challenge, one step. Only OrthLib makes these. */
public final class Need {

    private final EntityPlayerMP player;
    private final BlockPos position;
    private final ChallengeKey challenge;
    private final double level;
    private final boolean rising;
    private final double load;
    private final int ticks;
    private final long stepId;
    private final double uncovered;

    Need(EntityPlayerMP player, BlockPos position, ChallengeKey challenge, double level, boolean rising, double load,
            int ticks, long stepId, double uncovered) {
        this.player = player;
        this.position = position;
        this.challenge = challenge;
        this.level = level;
        this.rising = rising;
        this.load = load;
        this.ticks = ticks;
        this.stepId = stepId;
        this.uncovered = uncovered;
    }

    public EntityPlayerMP player() {
        return player;
    }

    /** The block the player's feet are in. */
    public BlockPos position() {
        return position;
    }

    public ChallengeKey challenge() {
        return challenge;
    }

    /** How bad it is here, in the challenge's unit. */
    public double level() {
        return level;
    }

    /** Whether the load would grow if nothing covered it. False where the level is unpleasant but not harmful. */
    public boolean rising() {
        return rising;
    }

    /** The player's load before this step, 0 (safe) to 1 (being harmed). */
    public double load() {
        return load;
    }

    /** The length of this step, normally 20. A cover is paid for this many ticks. */
    public int ticks() {
        return ticks;
    }

    /**
     * The same for all of this player's challenges in this step. Ids go on from the last one saved or from the clock in
     * seconds, whichever is larger, so a restart or a crash does not normally give one out again. It can repeat after the
     * clock is set back, or on a login within the same second while a saved form is kept unread. So compare ids for
     * equality only: not equal means a new step. Two players may have equal ids.
     */
    public long stepId() {
        return stepId;
    }

    /** The share of the exposure that still reaches this answer, above 0 and at most 1. */
    public double uncovered() {
        return uncovered;
    }
}
