package dev.orthlib.api.challenge;

/**
 * An answer's reply: the share, 0 to 1, of the exposure <em>reaching this answer</em> that it blocks for the whole
 * step. It is not a share of the total and not an amount of load, so two answers that each block half block 75%
 * together. Any reply above none is already paid; none costs nothing and changes nothing.
 */
public final class Cover {

    private static final Cover NONE = new Cover(0);
    private static final Cover FULL = new Cover(1);

    private final double share;

    private Cover(double share) {
        this.share = share;
    }

    /** Blocks nothing. */
    public static Cover none() {
        return NONE;
    }

    /** Blocks everything that reaches the answer. */
    public static Cover full() {
        return FULL;
    }

    /**
     * Blocks this share of what reaches the answer.
     *
     * @throws IllegalArgumentException if the share is not from 0 to 1, NaN included
     */
    public static Cover blocks(double share) {
        // Written so that NaN, which fails every comparison, is refused.
        if (!(share >= 0 && share <= 1)) {
            throw new IllegalArgumentException("A cover blocks a share from 0 to 1: " + share);
        }
        return new Cover(share);
    }

    /** The share blocked, 0 to 1. */
    public double share() {
        return share;
    }

    @Override
    public String toString() {
        return "blocks " + share;
    }
}
