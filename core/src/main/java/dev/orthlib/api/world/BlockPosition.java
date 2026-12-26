package dev.orthlib.api.world;

/** Full signed integer cell identity. No axis is truncated or packed into another axis. */
public record BlockPosition(int x, int y, int z) {}
