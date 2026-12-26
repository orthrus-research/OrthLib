package dev.orthlib.api.challenge;

/**
 * The version of the challenge API, separate from OrthLib's own. It is 0.1 and <b>may still change</b>. From 1.0,
 * minor versions within a major version only add.
 */
public record ChallengeVersion(int major, int minor) {

    /** @throws IllegalArgumentException if a component is negative */
    public ChallengeVersion {
        if (major < 0 || minor < 0) {
            throw new IllegalArgumentException("Challenge version components are non-negative: " + major + "." + minor);
        }
    }

    /** The version this OrthLib implements: 0.1. A method, so that no caller has a copy compiled into it. */
    public static ChallengeVersion current() {
        return new ChallengeVersion(0, 1);
    }

    /** {@code major.minor}, as in {@code 0.1}. */
    @Override
    public String toString() {
        return major + "." + minor;
    }
}
