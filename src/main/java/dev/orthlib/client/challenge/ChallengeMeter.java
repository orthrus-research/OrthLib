package dev.orthlib.client.challenge;

import dev.orthlib.api.challenge.ChallengeKey;
import dev.orthlib.api.challenge.StandardChallenges;
import dev.orthlib.client.challenge.ChallengeLooks.InUse;
import dev.orthlib.client.challenge.ChallengeLooks.Looks;
import dev.orthlib.minecraft.challenge.ChallengeStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the plain meter shows for the values received, without drawing it: a tick mark where the player is fully covered,
 * an arrow while the load moves, the bar, and a shape that tells the challenges apart. No shape or text says what would
 * help, since a game may have nothing that does.
 *
 * @param filled how much of the bar's {@value #BAR} pixels is filled; all of it only at a full load
 */
record ChallengeMeter(int filled, Trend trend, boolean covered, boolean nearHarm) {

    /** As wide as the hunger bar. */
    static final int WIDTH = 81;
    static final int HEIGHT = 9;
    /** From one row to the next, as for the game's own. */
    static final int ROW = 10;
    /** The inside of the bar. */
    static final int BAR = 52;

    static final int BAR_LEFT = 18;
    static final int ARROW_LEFT = 11;
    static final int MARK_LEFT = 1;
    static final int SHAPE_LEFT = 73;

    private static final double NEAR_HARM = 0.9;

    enum Trend { RISING, FALLING, STEADY }

    /** Plain shapes, a character for each pixel. */
    static final String[] TICK = {
        "       ",
        "      #",
        "     ##",
        "#   ## ",
        "## ##  ",
        " ###   ",
        "  #    "};
    static final String[] UP = {
        "  #  ",
        " ### ",
        "#####",
        "  #  ",
        "  #  "};
    static final String[] DOWN = {
        "  #  ",
        "  #  ",
        "#####",
        " ### ",
        "  #  "};
    private static final String[] RING = {
        "  ###  ",
        " ##### ",
        "##   ##",
        "##   ##",
        "##   ##",
        " ##### ",
        "  ###  "};
    private static final String[] TRIANGLE = {
        "   #   ",
        "   #   ",
        "  ###  ",
        "  ###  ",
        " ##### ",
        " ##### ",
        "#######"};
    private static final String[] DIAMOND = {
        "   #   ",
        "  ###  ",
        " ##### ",
        "#######",
        " ##### ",
        "  ###  ",
        "   #   "};

    static ChallengeMeter of(ChallengeStatus status) {
        double load = Math.clamp(status.load(), 0, 1);
        int filled = load >= 1 ? BAR : load <= 0 ? 0 : Math.clamp((int) (load * BAR), 1, BAR - 1);
        double change = status.changePerSecond();
        Trend trend = change > 0 ? Trend.RISING : change < 0 ? Trend.FALLING : Trend.STEADY;
        // Without a level nothing was asked, so nothing covers.
        return new ChallengeMeter(filled, trend, status.level().isPresent() && status.uncovered() <= 0, load >= NEAR_HARM);
    }

    /** Whether there is anything to show: a load, or a place that has the challenge. */
    static boolean isShown(ChallengeStatus status) {
        return status.load() > 0 || status.level().isPresent() || status.hold();
    }

    /** One meter's place: its top edge, counted up from the bottom of the screen. */
    record Row(ChallengeStatus status, InUse look, int up) {
    }

    /**
     * The meters to draw, one above the other in the order of the challenges.
     *
     * @param up the first free height beside the hunger bar
     */
    static List<Row> rows(Map<ChallengeKey, ChallengeStatus> received, Looks looks, int up) {
        var rows = new ArrayList<Row>();
        received.forEach((challenge, status) -> {
            if (!isShown(status)) return;
            InUse look = looks.of(challenge);
            if (look.look.hasMeter()) rows.add(new Row(status, look, up + rows.size() * ROW));
        });
        return rows;
    }

    static int color(ChallengeKey challenge) {
        if (challenge.equals(StandardChallenges.AIR)) return 0x8FD3FF;
        if (challenge.equals(StandardChallenges.HEAT)) return 0xFF8A2A;
        return 0xC9A0FF;
    }

    static String[] shape(ChallengeKey challenge) {
        if (challenge.equals(StandardChallenges.AIR)) return RING;
        if (challenge.equals(StandardChallenges.HEAT)) return TRIANGLE;
        return DIAMOND;
    }
}
