package dev.orthlib.api.geometry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One of the 24 rotations that carry the unit cube onto itself: exact signed
 * permutations of the axes with determinant +1. Reflections are not included.
 *
 * <p>The 24 are generated once, by closing the identity under the quarter turns
 * about the three axes. Each is interned: {@link #then}, {@link #inverse},
 * {@link #quarterTurn} and {@link #of} return shared instances and allocate
 * nothing, so identity and {@code equals} agree.
 *
 * <p>An orientation has no reference frame of its own. It is named by where it
 * sends faces ({@link #apply(BoxFace)}), and it has no public ordinal. A consumer
 * that keeps a front and an up, or packs orientations into bits, keeps that
 * frame and that encoding itself. The order of {@link #all()} is fixed but is not
 * an identity.
 *
 * <p>Turns follow the right-hand rule: one quarter turn about a face turns the
 * cube counterclockwise as seen from outside that face, looking toward the
 * centre. A turn about {@code MAX_Y} sends {@code MAX_X} to {@code MIN_Z}.
 */
public final class Orientation {
    private static final Orientation[] BY_KEY = new Orientation[27 * 8];
    private static final List<Orientation> ALL;
    private static final Orientation IDENTITY;
    private static final Orientation[][] QUARTER_TURNS = new Orientation[3][];
    private static final Point3 BLOCK_CENTRE = new Point3(0.5, 0.5, 0.5);

    static {
        IDENTITY = intern(new int[] {0, 1, 2}, new int[] {1, 1, 1});
        Orientation[] generators = new Orientation[3];
        for (int axis = 0; axis < 3; axis++) {
            int b = (axis + 1) % 3, c = (axis + 2) % 3;
            int[] axes = new int[3], signs = new int[3];
            axes[axis] = axis; signs[axis] = 1;
            axes[b] = c; signs[b] = 1;
            axes[c] = b; signs[c] = -1;
            generators[axis] = intern(axes, signs);
        }
        var found = new ArrayList<Orientation>(24);
        var queue = new ArrayDeque<Orientation>();
        found.add(IDENTITY);
        queue.add(IDENTITY);
        while (!queue.isEmpty()) {
            Orientation next = queue.remove();
            for (Orientation generator : generators) {
                Orientation turned = next.compose(generator);
                if (!found.contains(turned)) {
                    found.add(turned);
                    queue.add(turned);
                }
            }
        }
        if (found.size() != 24) throw new AssertionError("Quarter turns generate " + found.size() + " orientations");
        ALL = List.copyOf(found);
        for (int axis = 0; axis < 3; axis++) {
            Orientation[] turns = new Orientation[4];
            turns[0] = IDENTITY;
            for (int count = 1; count < 4; count++) turns[count] = turns[count - 1].compose(generators[axis]);
            QUARTER_TURNS[axis] = turns;
        }
        for (Orientation orientation : ALL) {
            Orientation[] after = new Orientation[24];
            for (Orientation second : ALL) after[second.index] = orientation.compose(second);
            orientation.thenTable = after;
            for (Orientation candidate : ALL) {
                if (orientation.compose(candidate) == IDENTITY) orientation.inverse = candidate;
            }
        }
    }

    private final int[] axes;
    private final int[] signs;
    private final int index;
    private final BoxFace[] images = new BoxFace[6];
    private final Affine3 linear;
    private final Affine3 aboutBlockCentre;
    private Orientation[] thenTable;
    private Orientation inverse;

    private Orientation(int[] axes, int[] signs, int index) {
        this.axes = axes;
        this.signs = signs;
        this.index = index;
        for (BoxFace face : BoxFace.values()) {
            int axis = face.axis();
            images[face.ordinal()] = face(axes[axis], face.sign() * signs[axis]);
        }
        double[] coefficients = new double[12];
        for (int axis = 0; axis < 3; axis++) coefficients[axes[axis] * 4 + axis] = signs[axis];
        linear = Affine3.of(coefficients);
        aboutBlockCentre = Affine3.translation(-0.5, -0.5, -0.5).then(linear).then(Affine3.translation(0.5, 0.5, 0.5));
    }

    private static Orientation intern(int[] axes, int[] signs) {
        int key = key(axes, signs);
        Orientation existing = BY_KEY[key];
        if (existing != null) return existing;
        int count = 0;
        for (Orientation orientation : BY_KEY) if (orientation != null) count++;
        Orientation created = new Orientation(axes, signs, count);
        BY_KEY[key] = created;
        return created;
    }

    private static int key(int[] axes, int[] signs) {
        int signBits = (signs[0] < 0 ? 1 : 0) | (signs[1] < 0 ? 2 : 0) | (signs[2] < 0 ? 4 : 0);
        return (axes[0] * 9 + axes[1] * 3 + axes[2]) * 8 + signBits;
    }

    private Orientation compose(Orientation after) {
        int[] composedAxes = new int[3], composedSigns = new int[3];
        for (int axis = 0; axis < 3; axis++) {
            composedAxes[axis] = after.axes[axes[axis]];
            composedSigns[axis] = signs[axis] * after.signs[axes[axis]];
        }
        Orientation found = BY_KEY[key(composedAxes, composedSigns)];
        return found != null ? found : intern(composedAxes, composedSigns);
    }

    private static BoxFace face(int axis, int sign) {
        return sign < 0 ? BoxFace.lower(axis) : BoxFace.upper(axis);
    }

    /** The orientation that moves nothing. */
    public static Orientation identity() { return IDENTITY; }

    /** All 24 orientations, the identity first, in a fixed order that is not an identity. */
    public static List<Orientation> all() { return ALL; }

    /**
     * Returns {@code turns} quarter turns about the axis through {@code axis}
     * and the opposite face, counterclockwise as seen from outside {@code axis}.
     * Any count is taken modulo four; a negative count turns clockwise. Turning
     * about a face equals turning the opposite way about the opposite face.
     */
    public static Orientation quarterTurn(BoxFace axis, int turns) {
        Objects.requireNonNull(axis);
        int count = Math.floorMod(turns * axis.sign(), 4);
        return QUARTER_TURNS[axis.axis()][count];
    }

    /**
     * Returns the one orientation that sends {@code from} to {@code to} and
     * {@code secondFrom} to {@code secondTo}. The two source faces must lie on
     * different axes, and so must the two target faces.
     */
    public static Orientation of(BoxFace from, BoxFace to, BoxFace secondFrom, BoxFace secondTo) {
        Objects.requireNonNull(from);
        Objects.requireNonNull(to);
        Objects.requireNonNull(secondFrom);
        Objects.requireNonNull(secondTo);
        if (from.axis() == secondFrom.axis()) throw new IllegalArgumentException("Source faces must lie on different axes");
        if (to.axis() == secondTo.axis()) throw new IllegalArgumentException("Target faces must lie on different axes");
        int third = 3 - from.axis() - secondFrom.axis();
        int thirdTarget = 3 - to.axis() - secondTo.axis();
        int[] axes = new int[3], signs = new int[3];
        axes[from.axis()] = to.axis();
        signs[from.axis()] = from.sign() * to.sign();
        axes[secondFrom.axis()] = secondTo.axis();
        signs[secondFrom.axis()] = secondFrom.sign() * secondTo.sign();
        axes[third] = thirdTarget;
        signs[third] = 1;
        if (determinant(axes, signs) < 0) signs[third] = -1;
        return BY_KEY[key(axes, signs)];
    }

    private static int determinant(int[] axes, int[] signs) {
        int inversions = 0;
        for (int i = 0; i < 3; i++) for (int j = i + 1; j < 3; j++) if (axes[i] > axes[j]) inversions++;
        return (inversions % 2 == 0 ? 1 : -1) * signs[0] * signs[1] * signs[2];
    }

    /** The face this orientation sends {@code face} to. */
    public BoxFace apply(BoxFace face) {
        return images[Objects.requireNonNull(face).ordinal()];
    }

    /** Turns a vector about the origin. The result is exact. */
    public Point3 apply(Point3 vector) {
        Objects.requireNonNull(vector);
        double[] result = new double[3];
        for (int axis = 0; axis < 3; axis++) result[axes[axis]] = signs[axis] * vector.coordinate(axis);
        return new Point3(result[0] + 0.0, result[1] + 0.0, result[2] + 0.0);
    }

    /** Returns this orientation first and {@code after} second. Allocates nothing. */
    public Orientation then(Orientation after) {
        return thenTable[Objects.requireNonNull(after).index];
    }

    /** Returns the orientation that undoes this one. Allocates nothing. */
    public Orientation inverse() { return inverse; }

    /** This turn about the origin, as an exact map with coefficients 0 and &plusmn;1. Shared; allocates nothing. */
    public Affine3 affine() { return linear; }

    /**
     * This turn about the centre of the unit block, (0.5, 0.5, 0.5), so the
     * block's box maps onto itself. Exact and shared; allocates nothing.
     */
    public Affine3 aboutBlockCentre() { return aboutBlockCentre; }

    /** This turn about {@code pivot}. Exact when the pivot's coordinates are dyadic. */
    public Affine3 about(Point3 pivot) {
        Objects.requireNonNull(pivot);
        if (pivot.equals(BLOCK_CENTRE)) return aboutBlockCentre;
        return Affine3.translation(-pivot.x(), -pivot.y(), -pivot.z()).then(linear)
                .then(Affine3.translation(pivot.x(), pivot.y(), pivot.z()));
    }

    @Override public String toString() {
        return "Orientation[MAX_X->" + apply(BoxFace.MAX_X) + ", MAX_Y->" + apply(BoxFace.MAX_Y)
                + ", MAX_Z->" + apply(BoxFace.MAX_Z) + "]";
    }
}
