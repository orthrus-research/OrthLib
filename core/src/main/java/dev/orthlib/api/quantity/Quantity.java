package dev.orthlib.api.quantity;

import java.util.Objects;

/** Nonnegative exact amount. The caller supplies an immutable, stable identity key. */
public record Quantity<K>(K key, long amount) {
    public Quantity {
        Objects.requireNonNull(key);
        if (amount < 0) throw new IllegalArgumentException("Negative amount");
    }
    public Quantity<K> remainder(long accepted) {
        if (accepted < 0 || accepted > amount) throw new IllegalArgumentException("Invalid accepted amount");
        return new Quantity<>(key, amount - accepted);
    }
}
