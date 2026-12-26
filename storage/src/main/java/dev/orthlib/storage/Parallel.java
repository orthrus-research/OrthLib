package dev.orthlib.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import org.jspecify.annotations.Nullable;

/** Runs tasks on the caller's executor and waits for all of them, without being interruptible. */
final class Parallel {
    interface Task {
        void run() throws Exception;
    }

    private Parallel() {
    }

    /**
     * Runs every task and returns what each threw, or null. A task the executor refuses (a {@link RuntimeException}
     * from {@code execute}, such as {@code RejectedExecutionException}) returns an {@link ExecutorRefusedException}.
     * An {@link Error} from {@code execute} (a thread that could not be made) stops further submissions: the tasks not
     * yet submitted return that error, and the tasks already submitted are waited for. An {@link Error}, from a task or
     * from {@code execute}, is rethrown here once every submitted task has finished.
     */
    static List<@Nullable Throwable> run(Executor executor, List<Task> tasks) {
        List<CompletableFuture<@Nullable Throwable>> futures = new ArrayList<>(tasks.size());
        Error refusedBy = null;
        for (Task t : tasks) {
            CompletableFuture<@Nullable Throwable> f = new CompletableFuture<>();
            futures.add(f);
            if (refusedBy != null) {
                f.complete(refusedBy);
                continue;
            }
            try {
                executor.execute(() -> {
                    try {
                        t.run();
                        f.complete(null);
                    } catch (Throwable e) {
                        f.complete(e);
                    }
                });
            } catch (RuntimeException e) {
                f.complete(new ExecutorRefusedException("the executor refused the task: " + e, e));
            } catch (Error e) {
                refusedBy = e;
                f.complete(e);
            }
        }
        List<@Nullable Throwable> out = new ArrayList<>(tasks.size());
        boolean interrupted = false;
        Error error = null;
        for (CompletableFuture<@Nullable Throwable> f : futures) {
            Throwable t;
            while (true) {
                try {
                    t = f.get();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                } catch (ExecutionException e) {
                    t = e.getCause();
                    break;
                }
            }
            if (t instanceof Error e && error == null) {
                error = e;
            }
            out.add(t);
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        if (error != null) {
            throw error;
        }
        return out;
    }
}
