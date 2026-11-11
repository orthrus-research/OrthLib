package dev.orthlib.testkit.mixin.engine;

import java.util.List;
import org.spongepowered.asm.logging.Level;
import org.spongepowered.asm.logging.LoggerAdapterAbstract;

/** Keeps what Mixin warns about, so a Mixin that a non-required configuration drops is still reported. */
final class CollectingLogger extends LoggerAdapterAbstract {
    private final List<String> sink;

    CollectingLogger(String id, List<String> sink) {
        super(id);
        this.sink = sink;
    }

    @Override public String getType() { return "OrthLib mixinkit"; }

    @Override public void catching(Level level, Throwable failure) { record(level, "Catching " + failure); }

    @Override public void log(Level level, String message, Object... arguments) {
        if (quiet(level)) return;
        record(level, new FormattedMessage(message, arguments).getMessage());
    }

    @Override public void log(Level level, String message, Throwable failure) { record(level, message + ": " + failure); }

    @Override public <T extends Throwable> T throwing(T failure) {
        record(Level.ERROR, "Throwing " + failure);
        return failure;
    }

    private static boolean quiet(Level level) { return level.compareTo(Level.WARN) > 0; }

    private void record(Level level, String message) {
        if (quiet(level)) return;
        String line = level + " [" + getId() + "] " + message.replace('\r', ' ').replace('\n', ' ');
        synchronized (sink) {
            if (sink.size() < 2000) sink.add(line);
        }
    }
}
