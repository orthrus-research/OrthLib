package dev.orthlib.internal.updates;

import java.util.HashSet;
import java.util.Set;

/**
 * Decides which faults are logged: the first of each type always, so that one type's many cannot hide another, and the
 * rest as a {@link LogRate} allows. It remembers type names only, and a limited number of them. Any thread.
 */
public final class FaultLog {

    private final int types;
    private final LogRate rate;
    private final Set<String> seen = new HashSet<>();

    /** Past {@code types} remembered types, the first fault of a new one is like any other. */
    public FaultLog(int types, LogRate rate) {
        this.types = types;
        this.rate = rate;
    }

    /** As {@link LogRate#ask}, for a fault of a type. The first of a type does not count towards the rate. */
    public synchronized int ask(String type) {
        return seen.size() < types && seen.add(type) ? 0 : rate.ask();
    }

    /** As {@link LogRate#ask}, for a fault that has no type. */
    public int ask() {
        return rate.ask();
    }
}
