package dev.orthlib.internal;

import java.util.Objects;

/** One release per registration, including nested close calls. */
public final class RegistrationHandle {

    private RegistrationHandle() { }

    public static AutoCloseable once(Object lock, Runnable release) {
        Objects.requireNonNull(lock);
        Objects.requireNonNull(release);
        return new AutoCloseable() {

            private boolean closed;

            @Override
            public void close() {
                synchronized (lock) {
                    if (closed) {
                        return;
                    }
                    closed = true;
                    release.run();
                }
            }

        };
    }

}
