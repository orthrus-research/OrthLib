/**
 * The render interface's client entry over the pure {@link dev.orthlib.api.render} contract:
 * {@link dev.orthlib.client.render.RenderInterface}, the provider's {@link dev.orthlib.client.render.ProviderHandle}
 * and {@link dev.orthlib.client.render.ProviderScope}s, the frame view and emissive sources the provider draws, and
 * the client-tick and world-unload retirement of contributions. Which layer is current depends on the calling thread
 * and the provider scopes open on it; outside them, the absence answers make the game draw a declared layer's
 * geometry in its fallback layer, and contributions are never drawn. No render pass, framebuffer, program, GL call or
 * consumer policy is here. Client side only.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.client.render;
