package dev.orthlib.api.mesh;

import java.util.List;

/**
 * A turn of a quad's texture by moving its existing UVs around its four
 * corners, with an optional mirror. It changes no position, so the quad keeps
 * the same sprite region and only the picture on it turns.
 *
 * <p>Applied by {@link MeshQuad#turnedUvs(UvTurn)}: first, when {@code mirrored},
 * each U is reflected within the quad's own U range, the least and greatest U
 * trading places exactly. Then each of the {@code quarterTurns} steps gives every
 * vertex the UV of the vertex after it in the quad's order. A quad is wound
 * counterclockwise as seen from outside, so each step turns the picture a
 * quarter turn clockwise as seen from outside, as the game's own face rotation
 * does for a face's UVs.
 *
 * <p>The two steps commute, so turns compose by adding quarter turns and
 * combining mirrors.
 *
 * @param quarterTurns clockwise quarter turns of the picture, 0 to 3
 * @param mirrored whether U is reflected first
 */
public record UvTurn(int quarterTurns, boolean mirrored) {
    private static final List<UvTurn> ALL = List.of(
            new UvTurn(0, false), new UvTurn(1, false), new UvTurn(2, false), new UvTurn(3, false),
            new UvTurn(0, true), new UvTurn(1, true), new UvTurn(2, true), new UvTurn(3, true));

    public UvTurn {
        if (quarterTurns < 0 || quarterTurns > 3) throw new IllegalArgumentException("Quarter turns must be 0 to 3");
    }

    /** The turn that changes nothing. */
    public static UvTurn none() { return ALL.getFirst(); }

    /** Returns the turn for any count of quarter turns, taken modulo four; a negative count turns counterclockwise. */
    public static UvTurn of(int quarterTurns, boolean mirrored) {
        return ALL.get(Math.floorMod(quarterTurns, 4) + (mirrored ? 4 : 0));
    }

    /** All eight turns, {@link #none()} first. */
    public static List<UvTurn> all() { return ALL; }

    /** Returns this turn first and {@code after} second. */
    public UvTurn then(UvTurn after) {
        return of(quarterTurns + after.quarterTurns, mirrored != after.mirrored);
    }

    /** Returns the turn that undoes this one. */
    public UvTurn inverse() { return of(-quarterTurns, mirrored); }
}
