package dev.orthlib.verification.meshnative;

import java.lang.instrument.Instrumentation;

/** Startup-only instrumentation for the separate retained-graph oracle JVM. */
public final class HeapAgent {
    private static Instrumentation instrumentation;
    private HeapAgent() { }
    public static void premain(String arguments, Instrumentation value) { instrumentation = value; }
    static long shallowBytes(Object value) {
        if (instrumentation == null) throw new IllegalStateException("Start the oracle with its own -javaagent");
        return instrumentation.getObjectSize(value);
    }
}
