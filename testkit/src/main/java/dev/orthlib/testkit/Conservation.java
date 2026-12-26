package dev.orthlib.testkit;

import dev.orthlib.api.quantity.Quantity;
import java.math.BigInteger;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/** Exact totals across independently owned buckets, including totals larger than a long. */
public final class Conservation {
    private Conservation() {}
    public static <K> Map<K, BigInteger> totals(Collection<Quantity<K>> buckets) {
        Map<K, BigInteger> totals = new HashMap<>();
        for (var bucket : buckets) if (bucket.amount() != 0)
            totals.merge(bucket.key(), BigInteger.valueOf(bucket.amount()), BigInteger::add);
        return Map.copyOf(totals);
    }
    public static <K> void requireEqual(Collection<Quantity<K>> before, Collection<Quantity<K>> after) {
        if (!totals(before).equals(totals(after))) throw new AssertionError("Owned quantities are not conserved");
    }
}
