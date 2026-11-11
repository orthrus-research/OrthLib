package dev.orthlib.api.ticks;

/**
 * Which pass this is: the world's seed, its dimension and its total world tick. Streams derive from it,
 * so the same pass in the same world draws the same participant positions on any owner.
 */
public record PassIdentity(long worldSeed, int dimension, long worldTick) {}
