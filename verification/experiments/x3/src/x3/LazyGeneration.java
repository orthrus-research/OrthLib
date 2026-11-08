package x3;

import java.lang.LazyConstant;
import java.util.function.Supplier;

/** Java 26 preview stays private to this experiment implementation. */
public final class LazyGeneration implements Reference.Generation {
    private final LazyConstant<Reference.Table> table;

    public LazyGeneration(Supplier<Reference.Table> supplier) { table = LazyConstant.of(supplier); }
    @Override public Reference.Table get() { return table.get(); }
}
