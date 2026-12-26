/**
 * Tile entity updates sent together, version 0.1. <b>This API may still change.</b>
 *
 * <p>A tile entity implements {@link dev.orthlib.minecraft.updates.ChunkUpdating}, keeps its own queue of updates, and
 * calls {@link dev.orthlib.minecraft.updates.ChunkUpdates#mark} when it has something new. OrthLib sends each player one
 * packet per world tick with the updates of every chunk they have, in place of one packet for each tile entity.
 * {@code docs/chunk-updates.md} is the guide.
 *
 * <p>Everything here runs on a dedicated server; client classes are only touched when a client handles a packet.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.minecraft.updates;
