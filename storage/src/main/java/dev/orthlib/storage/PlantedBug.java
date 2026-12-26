package dev.orthlib.storage;

/**
 * Deliberate faults the power-loss model checker must find, for the protocol logic that no I/O fault can express (the
 * faults that can, such as a force that does nothing, live in the test double instead). Test-only: set through a
 * package-private hook of {@link StorageConfig}, never from outside this package. {@link #NONE} in every real use.
 */
enum PlantedBug {
    NONE,
    /** A commit reuses space its durable root still names, before its own root is durable (section 5.3). */
    FREE_BEFORE_DURABLE,
    /** Recovery skips the epoch check, so a stale record of a rejected attempt passes on a retried sequence. */
    SKIP_EPOCH_CHECK,
    /** The scan counts creation roots (N = 0) as files that reached the round (section 6.4.1). */
    COUNT_CREATION_ROOT,
    /** W passes a committed round before its files are rewritten and forced (section 6.4.7, rule 4). */
    DECIDE_FROM_CACHE,
    /** An {@code Error} during publish, after the commit point, aborts the round (rule 1). */
    ABORT_AFTER_COMMIT_POINT,
    /** An unclean open rolls back without checking the other roots (rule 5). */
    ROLLBACK_WITHOUT_PROOF,
    /** An abort zeroes the round's new roots instead of writing a durable range (rule 2). */
    ZERO_INSTEAD_OF_RANGE,
    /** Lazy recovery ignores the aborted ranges. */
    IGNORE_RANGES,
    /** A round publishes the files whose force succeeded, as 1.0 did, and aborts nothing. */
    PUBLISH_PER_FILE,
    /** A file releases (and may truncate) its old space after its own force, before the round's commit point. */
    RELEASE_BEFORE_DECIDE,
    /** The scan counts the files at the last round without checking their digest (section 6.4.2). */
    COUNT_WITHOUT_DIGEST,
    /** A round writes while an earlier abort's note is not yet durable (section 6.4.4). */
    ROUND_AFTER_PENDING_ABORT,
    /** An unclean open decides nothing: W passes the last round, and each file recovers alone, as in 1.0. */
    DECIDE_PER_FILE,
    /**
     * A scan's decision drops ranges on what the page cache showed: the roots it relied on are not written again and
     * forced first (section 6.4.6, step 6).
     */
    DROP_RANGE_FROM_CACHE,
    /**
     * Compaction zeroes a void root instead of writing a void mark over it, so that a later scan cannot tell a zero
     * that only the page cache holds from an empty slot (section 6.4.8).
     */
    ZERO_WITHOUT_VOID_MARK,
    /** Rule 6 checks only the epoch, not the session tag of a root (section 6.4.1). */
    IGNORE_SESSION_TAGS,
    /** Recovery applies the aborted ranges before rule 6, so a range voids a foreign root silently. */
    VOID_BEFORE_RULE_6,
    /** A failure for lack of space counts towards the three that make a file dead, as before section 9.2 exempted it. */
    NO_SPACE_COUNTS,
    /**
     * A revived file forgets that this process wrote it, so that recovery takes its own roots of this session for
     * roots from the future (section 6.4.7, rule 6).
     */
    REVIVE_FORGETS_OWN_ROOTS
}
