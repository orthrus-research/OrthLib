/**
 * What a block says about how it is drawn, on the common side: what it shows on a face, such as a cover or a facade,
 * when that differs from its stored state ({@code BlockAppearance}), and which layers it draws in at one position
 * ({@code LayersByPosition}). No client classes or members, so a block that implements them loads on a dedicated
 * server. Added in render interface 1.2.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.minecraft.appearance;
