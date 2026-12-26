/**
 * What a player sees of environmental challenges: a plain meter for each beside the hunger bar and the edges of the
 * screen, drawn from the values the server sends, and {@link dev.orthlib.client.challenge.ChallengeLooks}, where a mod
 * gives a challenge a look of its own. Nothing here decides anything about a load. Client side only: Forge registers
 * the handlers on the physical client, from their annotations, so nothing common links this package.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.client.challenge;
