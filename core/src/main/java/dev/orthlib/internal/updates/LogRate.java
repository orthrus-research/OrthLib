package dev.orthlib.internal.updates;

import java.util.function.LongSupplier;

/** Lets a few log lines through in each period and counts the rest. Any thread. */
public final class LogRate {

    private final int lines;
    private final long period;
    private final LongSupplier nanoTime;
    private boolean started;
    private long since;
    private int asked;

    public LogRate(int lines, long periodNanos, LongSupplier nanoTime) {
        this.lines = lines;
        this.period = periodNanos;
        this.nanoTime = nanoTime;
    }

    /** -1 to stay silent, else how many were silenced in the period before, which the first line of a period names. */
    public synchronized int ask() {
        long now = nanoTime.getAsLong();
        int silenced = 0;
        if (!started || now - since >= period) {
            silenced = Math.max(0, asked - lines);
            started = true;
            since = now;
            asked = 0;
        }
        return asked++ < lines ? silenced : -1;
    }
}
