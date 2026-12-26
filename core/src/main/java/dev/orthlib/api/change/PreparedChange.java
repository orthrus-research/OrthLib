package dev.orthlib.api.change;

/** A prepared, reversible settings edit. Preparation must not mutate live state. */
public interface PreparedChange {
    /** Side-effect-free preflight against the state used during preparation. */
    boolean isCurrent();
    void apply();
    /** Must also recover a partially completed apply. Called at most once by a plan. */
    void rollback();
}
