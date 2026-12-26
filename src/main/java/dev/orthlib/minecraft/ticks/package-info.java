/**
 * Random-tick participation for Minecraft server worlds over the pure {@link dev.orthlib.api.ticks} contract.
 * OrthLib's own adapter drives vanilla worlds with one Mixin in {@code WorldServer.updateBlocks}, because
 * neither Cleanroom nor Forge exposes random ticks. A cubic owner's worlds are driven through that owner's
 * own listener API by a separate OrthLib adapter.
 */
package dev.orthlib.minecraft.ticks;
