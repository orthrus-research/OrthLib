package dev.orthlib.api.render;

/**
 * What a provider can do. A final class of constants rather than an enum: a minor version of the interface may add
 * capabilities, and code compiled against an earlier one must keep working, so nothing can switch exhaustively over
 * them. Consumers ask {@code supports} for the capability they need and treat one they do not know as absent.
 * Capabilities compare by identity.
 */
public final class RenderCapability {

    /** Meshes and draws declared layers. */
    public static final RenderCapability DECLARED_LAYERS = new RenderCapability("DECLARED_LAYERS");
    /** Draws emissive contributions. */
    public static final RenderCapability EMISSIVE_CONTRIBUTIONS = new RenderCapability("EMISSIVE_CONTRIBUTIONS");
    /** Computes the glow of emissive geometry by bloom kind. */
    public static final RenderCapability BLOOM = new RenderCapability("BLOOM");
    /** Joins connected textures by declared rules and block appearance. Added in interface version 1.2. */
    public static final RenderCapability CONNECTED_TEXTURES = new RenderCapability("CONNECTED_TEXTURES");

    private final String name;

    private RenderCapability(String name) {
        this.name = name;
    }

    /** The capability's name, for diagnostics. */
    public String name() {
        return name;
    }

    @Override
    public String toString() {
        return name;
    }
}
