/**
 * Environmental challenges, version 0.1, without Minecraft, Forge or loader types. <b>This API may still change.</b>
 *
 * <p>A challenge is a danger of a place, such as foul air or heat, that builds up in a player as a load from 0 (safe)
 * to 1 (being harmed). A mod that owns a place says how bad it is there and how fast it hurts (a
 * {@link dev.orthlib.api.challenge.Reading}); other mods answer by blocking a share of it (a
 * {@link dev.orthlib.api.challenge.Cover}). This package holds the names, the values, the order and the arithmetic.
 * The game side that asks, counts, saves and harms is {@code dev.orthlib.minecraft.challenge} in the root mod.
 *
 * <p><b>What an answer promises.</b> When OrthLib asks, an answer replies with the share, 0 to 1, of the exposure
 * reaching it that it blocks for this whole step. Any reply above none is already paid. It follows that:
 * <ul>
 * <li>The reply is a share of what <em>reaches this answer</em>, not of the total and not an amount of load. Shares
 * multiply: <b>two halves block 75%, not 100%</b>, because the second half blocks half of what the first let through.
 * Three halves block 87.5%. Only a full cover blocks everything.</li>
 * <li>Every call is real. OrthLib never calls to preview, and there is no refund.</li>
 * <li>Answers are asked only where there is a level, including one with rate zero. Nothing is asked, so nothing is
 * paid, when there is nothing here or the load is held.</li>
 * <li>The order of answers decides only who pays, never how much is covered. It may change in a minor version.</li>
 * </ul>
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.api.challenge;
