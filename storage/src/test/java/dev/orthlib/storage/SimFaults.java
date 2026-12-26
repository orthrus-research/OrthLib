package dev.orthlib.storage;

/**
 * The power-loss simulation's bridge to the engine's planted bugs (dev.orthlib.storage.powerloss), which are
 * package-private. Test sources only: a control run plants one, and the simulation must report violations.
 */
public final class SimFaults {
    private SimFaults() {
    }

    /** Plants {@link PlantedBug#FREE_BEFORE_DURABLE}: a commit reuses space its durable root still names. */
    public static StorageConfig.Builder freeBeforeDurable(StorageConfig.Builder b) {
        return b.plantBug(PlantedBug.FREE_BEFORE_DURABLE);
    }

    /** What {@link #onPrepared} runs: {@code done} of the round's {@code of} files have written their root. */
    public interface Prepared {
        void prepared(int done, int of);
    }

    /**
     * Runs {@code hook} after each file of a round has written its records and root, before any of the round's
     * forces: where the simulation stops a round, or makes its force fail.
     */
    public static StorageConfig.Builder onPrepared(StorageConfig.Builder b, Prepared hook) {
        return b.prepareHookForTests(hook::prepared);
    }

    /**
     * Compacts as early as the format allows (section 6.4.8): a session's note compacts once a second range is in
     * force, and every writer open with a range compacts.
     */
    public static StorageConfig.Builder compactEarly(StorageConfig.Builder b) {
        return b.maxRangesForTests(1).compactAtForTests(0);
    }

    /**
     * Plants the engine bug a control run names: {@code free-before-durable}, {@code decide-per-file}
     * ({@link PlantedBug#DECIDE_PER_FILE}), {@code decide-from-cache} ({@link PlantedBug#DECIDE_FROM_CACHE}),
     * {@code skip-range} ({@link PlantedBug#IGNORE_RANGES}) or {@code drop-range-from-cache}
     * ({@link PlantedBug#DROP_RANGE_FROM_CACHE}). Any other name plants nothing.
     */
    public static StorageConfig.Builder plant(StorageConfig.Builder b, String fault) {
        return switch (fault) {
            case "free-before-durable" -> b.plantBug(PlantedBug.FREE_BEFORE_DURABLE);
            case "decide-per-file" -> b.plantBug(PlantedBug.DECIDE_PER_FILE);
            case "decide-from-cache" -> b.plantBug(PlantedBug.DECIDE_FROM_CACHE);
            case "skip-range" -> b.plantBug(PlantedBug.IGNORE_RANGES);
            case "drop-range-from-cache" -> b.plantBug(PlantedBug.DROP_RANGE_FROM_CACHE);
            default -> b;
        };
    }
}
