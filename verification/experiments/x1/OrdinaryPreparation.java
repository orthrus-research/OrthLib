import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.TimeoutException;

/** Stable Java reference: the host owns executor lifetime and rejected-result escrow. */
final class OrdinaryPreparation {
    public static void main(String[] args) throws Exception { PreparationFixture.main("ordinary", args, OrdinaryPreparation::prepare); }
    static List<PreparationFixture.Owned> prepare(PreparationFixture.Context context) throws Exception {
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        var futures = new ArrayList<Future<PreparationFixture.Owned>>(2);
        var completions = new ExecutorCompletionService<PreparationFixture.Owned>(executor);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100);
        try {
            futures.add(completions.submit(() -> context.child(0)));
            futures.add(completions.submit(() -> context.child(1)));
            var result = new ArrayList<PreparationFixture.Owned>(2);
            for (int index = 0; index < 2; index++) {
                var complete = completions.poll(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (complete == null) throw new TimeoutException("Preparation deadline");
                result.add(complete.get());
            }
            return List.copyOf(result);
        } catch (Exception failure) {
            context.event("JOIN_" + failure.getClass().getSimpleName());
            throw failure;
        } finally {
            for (var future : futures) future.cancel(true);
            context.releaseLate.countDown();
            executor.shutdownNow();
            context.event("HOST_CANCEL_SENT");
        }
    }
}
