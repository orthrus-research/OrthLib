package dev.orthlib.api.mesh;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Bounded admission of caller-owned lists; callers must keep contents stable. */
final class MeshInputs {
    private MeshInputs() { }

    static int count(List<?> source, int minimum, int maximum) {
        Objects.requireNonNull(source);
        int count = source.size();
        if (count < minimum || count > maximum) {
            throw new IllegalArgumentException("Mesh input count is outside its admitted range");
        }
        return count;
    }

    static <T> List<T> copy(List<T> source, int admittedCount) {
        if (source.size() != admittedCount) {
            throw new IllegalArgumentException("Mesh input count changed before copying");
        }
        var copy = new ArrayList<T>(admittedCount);
        var iterator = source.iterator();
        for (int index = 0; index < admittedCount; index++) {
            if (!iterator.hasNext()) throw new IllegalArgumentException("Mesh input count changed during copying");
            copy.add(Objects.requireNonNull(iterator.next()));
        }
        if (iterator.hasNext() || source.size() != admittedCount) {
            throw new IllegalArgumentException("Mesh input count changed during copying");
        }
        return List.copyOf(copy);
    }
}
