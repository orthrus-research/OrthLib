package dev.orthlib.api.ticks;

/**
 * A participant's own random numbers for one section of one pass: SplitMix64 seeded by the pass identity,
 * the section, the participant's key and a role salt. It never reads the owner's random numbers, so the
 * owner may change its draws, and other participants may come and go, without moving these values.
 * Confined to the owner thread like the pass that hands it out.
 */
public final class TickStream {

    /** Salt for the stream a position participant sees across its draws in one section. */
    public static final long DRAW_SALT = 0x6472617773747265L;
    /** Salt for the stream behind a participant's section work. */
    public static final long WORK_SALT = 0x776f726b73747265L;

    private long state;

    private TickStream(long seed) {
        this.state = seed;
    }

    public static TickStream of(PassIdentity pass, SectionPosition section, ParticipantKey key, long salt) {
        long seed = mix(pass.worldSeed());
        seed = mix(seed ^ pass.dimension());
        seed = mix(seed ^ pass.worldTick());
        seed = mix(seed ^ section.x());
        seed = mix(seed ^ section.y());
        seed = mix(seed ^ section.z());
        seed = mix(seed ^ key.fingerprint());
        return new TickStream(mix(seed ^ salt));
    }

    public long nextLong() {
        state += 0x9e3779b97f4a7c15L;
        return mix(state);
    }

    /** Uniform in [0, bound) without modulo bias. */
    public int nextInt(int bound) {
        if (bound <= 0) throw new IllegalArgumentException("Bound must be positive");
        int bits;
        int value;
        do {
            bits = (int) (nextLong() >>> 33);
            value = bits % bound;
        } while (bits - value + (bound - 1) < 0);
        return value;
    }

    /** Uniform in [0, 1). */
    public double nextDouble() {
        return (nextLong() >>> 11) * 0x1.0p-53;
    }

    /** True with the given probability; 0 is never and 1 is always. */
    public boolean chance(double probability) {
        if (!(probability >= 0 && probability <= 1)) throw new IllegalArgumentException("Probability outside 0..1");
        return nextDouble() < probability;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
