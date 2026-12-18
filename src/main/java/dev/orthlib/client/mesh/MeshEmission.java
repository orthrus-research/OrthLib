package dev.orthlib.client.mesh;

import java.util.Objects;

/** Native emission never owns or rolls back the borrowed buffer. */
public sealed interface MeshEmission {
    record Written(int vertices) implements MeshEmission {
        public Written {
            if (vertices < 0) throw new IllegalArgumentException("Negative vertex count");
        }
    }

    /** Admission failed before any access to the borrowed sink. */
    record Rejected(MeshFailure reason) implements MeshEmission {
        public Rejected { Objects.requireNonNull(reason); }
    }

    /** The host must discard the affected native preparation; earlier writes are not undone. */
    record Invalidated(MeshFailure reason, int vertices) implements MeshEmission {
        public Invalidated {
            Objects.requireNonNull(reason);
            if (vertices < 0) throw new IllegalArgumentException("Negative vertex count");
        }
    }
}
