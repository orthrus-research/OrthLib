package dev.orthlib.api.mesh;

import java.util.Arrays;
import java.util.Objects;

/**
 * An immutable, ordered list of part numbers: the parts of a catalog one look draws, in drawing order. Selections are
 * values; a consumer makes each one once and hands the same object out again, for example from a table by block
 * word, so that selecting allocates nothing. A model keeps what it joins for a selection under the selection's value.
 */
public final class PartSelection {
    public static final int MAX_PARTS = 4_096;
    private static final PartSelection NONE = new PartSelection(new int[0]);

    private final int[] parts;
    private final int hash;

    private PartSelection(int[] parts) {
        this.parts = parts;
        this.hash = Arrays.hashCode(parts);
    }

    /** The parts, in order. Part numbers are nonnegative; a part may appear more than once. */
    public static PartSelection of(int... parts) {
        Objects.requireNonNull(parts);
        if (parts.length > MAX_PARTS) throw new IllegalArgumentException("At most 4,096 parts are selected at once");
        if (parts.length == 0) return NONE;
        int[] copy = parts.clone();
        for (int part : copy) {
            if (part < 0) throw new IllegalArgumentException("Part numbers must be nonnegative");
        }
        return new PartSelection(copy);
    }

    /** No part: nothing is drawn. */
    public static PartSelection none() { return NONE; }

    public int size() { return parts.length; }

    public int part(int index) { return parts[index]; }

    @Override public boolean equals(Object other) {
        return other == this || other instanceof PartSelection selection
                && selection.hash == hash && Arrays.equals(selection.parts, parts);
    }

    @Override public int hashCode() { return hash; }

    @Override public String toString() { return "PartSelection" + Arrays.toString(parts); }
}
