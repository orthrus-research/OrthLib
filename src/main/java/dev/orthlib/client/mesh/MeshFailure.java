package dev.orthlib.client.mesh;

/** A preparation is no longer valid for the host request that would consume it. */
public enum MeshFailure {
    REQUEST_CHANGED,
    WORLD_CHANGED,
    ATLAS_CHANGED,
    PLAN_RETIRED
}
