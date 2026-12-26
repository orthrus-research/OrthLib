package dev.orthlib.client.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.StandardChallenges;

/** How strong the plain edges are, without drawing them. They follow the load, which moves once a second at most. */
final class ScreenEdges {

    /** At the corners at a full load. Something of the world stays visible even there. */
    static final double STRONGEST = 0.9;

    /** Up to here, as a share of the way from the middle to an edge, nothing is drawn. */
    static final double CLEAR = 0.55;

    private ScreenEdges() {
    }

    static ChallengeLook.Edges plain(ChallengeKey challenge) {
        return new ChallengeLook.Edges(challenge.equals(StandardChallenges.HEAT) ? 0xB01000 : 0x000000, 0.4);
    }

    /**
     * From 0 where the edges begin to 1 at a full load, faster near harm.
     *
     * @param wanted what the player set, 0 to 1
     */
    static double strength(double load, double from, double wanted) {
        double grown = Math.clamp((load - from) / (1 - from), 0, 1);
        return grown * (0.4 + 0.6 * grown) * Math.clamp(wanted, 0, 1);
    }

    /**
     * The opacity at a point of the screen, at full strength.
     *
     * @param across from -1 at the left edge to 1 at the right one
     * @param down from -1 at the top to 1 at the bottom
     */
    static double opacity(double across, double down) {
        double out = Math.pow(Math.pow(Math.abs(across), 4) + Math.pow(Math.abs(down), 4), 0.25);
        double share = Math.clamp((out - CLEAR) / (1.1 - CLEAR), 0, 1);
        return STRONGEST * share * share * (3 - 2 * share);
    }
}
