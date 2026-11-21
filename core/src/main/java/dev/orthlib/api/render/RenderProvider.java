package dev.orthlib.api.render;

/**
 * A renderer that draws what is declared: it meshes and draws declared layers, draws emissive contributions and
 * computes their glow, as its capabilities state. It owns every pass, framebuffer, program and GL call; OrthLib and
 * consumers make none. Exactly one provider is registered, and it stays registered.
 *
 * <p>Methods added in a later minor version are default methods that give the absence answer, so a provider built
 * against an earlier version keeps working.
 */
public interface RenderProvider {

    /**
     * The provider's name, the interface version it was built against and its capabilities. Read when it registers
     * and whenever a consumer asks; it does not change.
     */
    ProviderInfo info();
}
