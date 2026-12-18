package dev.orthlib.api.ticks;

import dev.orthlib.api.world.BlockPosition;

/** A participant's budgeted positions in one admitted section, drawn from its work stream. */
public final class SectionDraws {

    private final SectionPosition section;
    private final TickStream stream;
    private int remaining;

    SectionDraws(SectionPosition section, TickStream stream, int budget) {
        this.section = section;
        this.stream = stream;
        this.remaining = budget;
    }

    public SectionPosition section() {
        return section;
    }

    public int remaining() {
        return remaining;
    }

    /** The next position, uniform over the section's 4,096 blocks. */
    public BlockPosition next() {
        if (remaining == 0) throw new IllegalStateException("Section work budget exhausted");
        remaining--;
        int local = stream.nextInt(4096);
        return section.block(local & 15, local >> 8, local >> 4 & 15);
    }

    /** The work stream itself, for decisions that are not positions. Draws from it do not count against the budget. */
    public TickStream stream() {
        return stream;
    }
}
