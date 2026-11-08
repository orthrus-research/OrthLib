package x3;

import java.util.Objects;
import java.util.function.Supplier;

/** Ordinary non-preview reference, compiled first without preview flags. */
public final class Reference {
    private Reference() {}

    public enum Kind { EAGER, CACHED, LAZY }
    public interface Generation { Table get(); }

    public static final class Table {
        private final int[] values;
        private final long checksum;

        public Table(int[] values) { this(values.clone(), true); }

        private Table(int[] ownedValues, boolean owns) {
            this.values = ownedValues;
            long sum = 1;
            for (int value : values) {
                if (value < 0) throw new IllegalArgumentException("Invalid negative metadata");
                sum = sum * 31 + value;
            }
            this.checksum = sum;
        }

        public int at(int index) { return values[index]; }
        public int size() { return values.length; }
        public long checksum() { return checksum; }
    }

    public static Table build(int entries, int seed) {
        if (entries < 1 || entries > 4096) throw new IllegalArgumentException("Unbounded metadata table");
        int[] values = new int[entries];
        int state = seed;
        for (int i = 0; i < entries; i++) {
            state = state * 1664525 + 1013904223;
            values[i] = state >>> 1;
        }
        return new Table(values, true);
    }

    public static Generation createOrdinary(Kind kind, Supplier<Table> supplier) {
        Objects.requireNonNull(supplier);
        return switch (kind) {
            case EAGER -> new Eager(Objects.requireNonNull(supplier.get()));
            case CACHED -> new Cached(supplier);
            case LAZY -> throw new IllegalArgumentException("Preview implementation is isolated");
        };
    }

    private record Eager(Table table) implements Generation {
        @Override public Table get() { return table; }
    }

    private static final class Cached implements Generation {
        private volatile Table table;
        private Supplier<Table> supplier;
        private boolean computing;

        private Cached(Supplier<Table> supplier) { this.supplier = supplier; }

        @Override public Table get() {
            Table result = table;
            if (result != null) return result;
            synchronized (this) {
                result = table;
                if (result != null) return result;
                if (computing) throw new IllegalStateException("Recursive metadata initialization");
                computing = true;
                try {
                    result = Objects.requireNonNull(supplier.get());
                    supplier = null;
                    table = result;
                    return result;
                } finally {
                    computing = false;
                }
            }
        }
    }
}
