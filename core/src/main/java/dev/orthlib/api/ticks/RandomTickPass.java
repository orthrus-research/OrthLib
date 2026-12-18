package dev.orthlib.api.ticks;

import dev.orthlib.api.world.BlockPosition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One owner world's random-tick pass for one world tick, opened by the owner's adapter with a registry
 * snapshot. The owner calls {@link #section} for each section it would tick, before its draws, and
 * {@link #draw} for each position it draws there. Confined to the owner thread, which the host asserts.
 */
public final class RandomTickPass<W, S> {

    /** Per-participant counts for one pass. */
    public record Statistics(ParticipantKey key, long sectionsAsked, long sectionsDenied, long draws,
            long drawsSuppressed, long workDraws) {}

    private final W world;
    private final PassIdentity identity;
    private final Runnable requireThread;
    private final List<RandomTickParticipant<W, S>> participants;
    private final long[][] counts;
    private final TickStream[] drawStreams;
    private @Nullable SectionPosition drawSection;

    private RandomTickPass(W world, PassIdentity identity, Runnable requireThread, List<RandomTickParticipant<W, S>> participants) {
        this.world = world;
        this.identity = identity;
        this.requireThread = requireThread;
        this.participants = participants;
        this.counts = new long[participants.size()][5];
        this.drawStreams = new TickStream[participants.size()];
    }

    public static <W, S> RandomTickPass<W, S> open(RandomTickRegistry<W, S> registry, W world, PassIdentity identity,
            Runnable requireThread) {
        Objects.requireNonNull(world);
        Objects.requireNonNull(identity);
        Objects.requireNonNull(requireThread).run();
        return new RandomTickPass<>(world, identity, requireThread, registry.snapshot());
    }

    public PassIdentity identity() {
        return identity;
    }

    /** False when no participant was registered as the pass opened; the owner may then skip its calls. */
    public boolean active() {
        return !participants.isEmpty();
    }

    /**
     * Asks every policy; if all admit, runs every participant's section work and returns true. A denied
     * section must get no owner draws.
     */
    public boolean section(SectionPosition section) {
        requireThread.run();
        Objects.requireNonNull(section);
        drawSection = null;
        boolean admitted = true;
        for (int i = 0; i < participants.size(); i++) {
            var policy = participants.get(i).policy();
            if (policy == null) continue;
            counts[i][0]++;
            if (!policy.admit(world, section)) {
                counts[i][1]++;
                admitted = false;
            }
        }
        if (!admitted) return false;
        for (int i = 0; i < participants.size(); i++) {
            var participant = participants.get(i);
            var work = participant.work();
            if (work == null) continue;
            var draws = new SectionDraws(section,
                TickStream.of(identity, section, participant.key(), TickStream.WORK_SALT), participant.workBudget());
            work.work(world, section, draws);
            counts[i][4] += participant.workBudget() - draws.remaining();
        }
        drawSection = section;
        Arrays.fill(drawStreams, null);
        return true;
    }

    /** Tells every position participant of a draw in the last admitted section; false suppresses the block's tick. */
    public boolean draw(BlockPosition position, S state) {
        requireThread.run();
        var section = drawSection;
        if (section == null) throw new IllegalStateException("A draw needs an admitted section");
        if (!section.contains(position)) throw new IllegalArgumentException("Draw outside the admitted section");
        boolean tick = true;
        for (int i = 0; i < participants.size(); i++) {
            var participant = participants.get(i);
            var handler = participant.draws();
            if (handler == null) continue;
            counts[i][2]++;
            var stream = drawStreams[i];
            if (stream == null) {
                stream = TickStream.of(identity, section, participant.key(), TickStream.DRAW_SALT);
                drawStreams[i] = stream;
            }
            if (!handler.onDraw(world, position, state, stream)) {
                counts[i][3]++;
                tick = false;
            }
        }
        return tick;
    }

    public List<Statistics> statistics() {
        var result = new ArrayList<Statistics>(participants.size());
        for (int i = 0; i < participants.size(); i++) {
            long[] c = counts[i];
            result.add(new Statistics(participants.get(i).key(), c[0], c[1], c[2], c[3], c[4]));
        }
        return List.copyOf(result);
    }
}
