/**
 * The game side of environmental challenges, version 0.1. <b>This API may still change.</b>
 *
 * <p>{@link dev.orthlib.minecraft.challenge.Challenges} is where other mods register. A mod that owns a place registers
 * a {@link dev.orthlib.minecraft.challenge.ChallengeSource}; a mod with a machine, a room or gear against a danger
 * registers an {@link dev.orthlib.minecraft.challenge.Answer} or an
 * {@link dev.orthlib.minecraft.challenge.ItemAnswer}. OrthLib steps every player of a server once a second, and counts,
 * saves and sends the loads. The names, values and arithmetic are {@code dev.orthlib.api.challenge}.
 *
 * <p>Everything here runs on a dedicated server; nothing refers to client classes.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.minecraft.challenge;
