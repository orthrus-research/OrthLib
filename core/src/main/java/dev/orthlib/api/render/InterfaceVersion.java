package dev.orthlib.api.render;

/**
 * A version of the render interface, separate from OrthLib's own version. Minor versions only add (a type, a method
 * with a default, a capability); a major version may change what exists. A provider states the version it was built
 * against, written out, not read from OrthLib, and OrthLib refuses a provider of another major version. Consumers
 * choose behavior by {@link RenderCapability}, never by a version, and a consumer newer than the provider gets the
 * absence answers for what the provider lacks.
 */
public record InterfaceVersion(int major, int minor) {

    /** @throws IllegalArgumentException if a component is negative */
    public InterfaceVersion {
        if (major < 0 || minor < 0) {
            throw new IllegalArgumentException("Interface version components are non-negative: " + major + "." + minor);
        }
    }

    /** {@code major.minor}, as in {@code 1.0}. */
    @Override
    public String toString() {
        return major + "." + minor;
    }
}
