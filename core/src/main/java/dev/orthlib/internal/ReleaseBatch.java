package dev.orthlib.internal;

/** Attempts independent releases, preserving the first failure and all later causes. */
public final class ReleaseBatch {

    private Exception failure;

    public void attempt(Release release) {
        try {
            release.run();
        } catch (Exception error) {
            if (failure == null) {
                failure = error;
            } else if (failure != error) {
                failure.addSuppressed(error);
            }
        }
    }

    public void rethrow() throws Exception {
        if (failure != null) {
            throw failure;
        }
    }

    public void rethrowUnchecked() {
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure != null) {
            throw new IllegalStateException("Owned resource cleanup failed", failure);
        }
    }

    public void suppressOn(Exception original) {
        if (failure != null && failure != original) {
            original.addSuppressed(failure);
        }
    }

    @FunctionalInterface
    public interface Release {

        void run() throws Exception;

    }

}
