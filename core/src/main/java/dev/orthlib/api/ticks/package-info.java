/**
 * Random-tick participation without Minecraft types. An owner (vanilla's world, or a cubic owner such
 * as Cubature) runs its random-tick pass and reports each section it would tick and each position it
 * draws; participants registered here may deny a section, suppress a drawn block's tick, or do budgeted
 * work of their own in an admitted section. The owner keeps its sections, their order and its draws.
 * Each participant draws from its own {@link dev.orthlib.api.ticks.TickStream}, a pure function of the
 * pass, the section and the participant, never from the owner's random numbers. Section policy only
 * allows or denies; it never scales the owner's draw count.
 */
package dev.orthlib.api.ticks;
