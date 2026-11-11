package dev.orthlib.api.ticks;

import dev.orthlib.api.world.BlockPosition;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * One participant and the roles it takes; absent roles are null. {@code W} is the owner's world type and
 * {@code S} its block state type, both opaque here.
 *
 * @param key orders participants and keys their streams
 * @param policy asked before a section's draws; any refusal denies the section
 * @param draws told every drawn position of an admitted section; any refusal suppresses that block's tick
 * @param workBudget positions {@code work} may draw in each admitted section, 1..4096 when work is present
 * @param work runs once for each admitted section, before the owner's draws
 */
public record RandomTickParticipant<W, S>(ParticipantKey key, @Nullable SectionPolicy<W> policy,
        @Nullable DrawHandler<W, S> draws, int workBudget, @Nullable SectionWork<W> work) {

    public static final int MAX_WORK_BUDGET = 4096;

    @FunctionalInterface
    public interface SectionPolicy<W> {
        boolean admit(W world, SectionPosition section);
    }

    @FunctionalInterface
    public interface DrawHandler<W, S> {
        /** {@code stream} is this participant's draw stream for the section, shared across its draws there. */
        boolean onDraw(W world, BlockPosition position, S state, TickStream stream);
    }

    @FunctionalInterface
    public interface SectionWork<W> {
        void work(W world, SectionPosition section, SectionDraws draws);
    }

    public RandomTickParticipant {
        Objects.requireNonNull(key);
        if (policy == null && draws == null && work == null) throw new IllegalArgumentException("A participant needs a role");
        if (work == null ? workBudget != 0 : workBudget < 1 || workBudget > MAX_WORK_BUDGET) {
            throw new IllegalArgumentException("Section work needs a budget of 1.." + MAX_WORK_BUDGET + ", and only work has one");
        }
    }

    public static <W, S> Builder<W, S> builder(ParticipantKey key) {
        return new Builder<>(key);
    }

    public static final class Builder<W, S> {
        private final ParticipantKey key;
        private @Nullable SectionPolicy<W> policy;
        private @Nullable DrawHandler<W, S> draws;
        private int workBudget;
        private @Nullable SectionWork<W> work;

        private Builder(ParticipantKey key) {
            this.key = Objects.requireNonNull(key);
        }

        public Builder<W, S> policy(SectionPolicy<W> value) {
            policy = Objects.requireNonNull(value);
            return this;
        }

        public Builder<W, S> draws(DrawHandler<W, S> value) {
            draws = Objects.requireNonNull(value);
            return this;
        }

        public Builder<W, S> work(int budget, SectionWork<W> value) {
            workBudget = budget;
            work = Objects.requireNonNull(value);
            return this;
        }

        public RandomTickParticipant<W, S> build() {
            return new RandomTickParticipant<>(key, policy, draws, workBudget, work);
        }
    }
}
