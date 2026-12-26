package dev.orthlib.minecraft.challenge;

import dev.orthlib.api.challenge.Cover;

/**
 * A general answer to a challenge: a machine, a sealed room, anything about the player that is not one item. Registered
 * with {@link Challenges#answer}.
 *
 * <p><b>The promise.</b> The reply is the share of the exposure <em>reaching this answer</em> that it blocks for the
 * whole step, and any reply above none is already paid, for {@link Need#ticks()} ticks. So two halves block 75%, not
 * 100%. In detail:
 * <ul>
 * <li>It is called on the server thread only, at most once per player, challenge and step. Every call is real; there
 * is no preview and no refund.</li>
 * <li>{@link Cover#none()} costs nothing and changes nothing.</li>
 * <li>It changes only its own state. It loads no chunks and edits no loads.</li>
 * <li>One that serves several players may book the cost and charge it once in its own tick.</li>
 * <li>One that covers several challenges remembers the {@link Need#stepId()} it last paid for with that player, and
 * pays once.</li>
 * <li>An exception or a null reply counts as none. It is logged once, and the answer is asked again for that player
 * after a minute.</li>
 * </ul>
 */
@FunctionalInterface
public interface Answer {

    Cover cover(Need need);
}
