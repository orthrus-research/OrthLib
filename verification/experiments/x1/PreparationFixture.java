import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;

/** Experiment-only bounded source payloads and shared ownership accounting. */
final class PreparationFixture {
    interface Runner { List<Owned> run(Context context) throws Exception; }

    static final class Owned implements AutoCloseable {
        final Context context;
        final int index;
        byte[] bytes;
        Owned(Context context, int index) {
            this.context = context;
            this.index = index;
            bytes = ("#version 120\n// stage " + index + "\nvoid main() { }\n").getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 4096) throw new AssertionError("Source budget");
            context.created.incrementAndGet();
            synchronized (context.all) { context.all.add(this); }
            context.escrow.retain(this);
        }
        @Override public synchronized void close() {
            if (bytes == null) throw new AssertionError("Duplicate payload close");
            bytes = null;
            context.closed.incrementAndGet();
        }
        synchronized boolean live() { return bytes != null; }
    }

    /** One caller-owned prepared result, ordered by source stage rather than completion order. */
    static final class Prepared implements AutoCloseable {
        final Context context;
        final List<Owned> parts;
        boolean closed;
        Prepared(Context context, List<Owned> results) {
            this.context = context;
            if (results.size() != 2) throw new AssertionError("Complete preparation required");
            parts = results.stream().sorted(java.util.Comparator.comparingInt(value -> value.index)).toList();
            if (parts.get(0).index != 0 || parts.get(1).index != 1) throw new AssertionError("Stage identity");
            context.escrow.transfer(parts);
            context.transferred.addAndGet(parts.size());
            context.bundlesCreated.incrementAndGet();
        }
        @Override public void close() {
            if (closed) throw new AssertionError("Duplicate bundle close");
            closed = true;
            for (Owned part : parts) part.close();
            context.bundlesClosed.incrementAndGet();
        }
    }

    static final class Escrow {
        final boolean enabled;
        final List<Owned> values = new ArrayList<>(2);
        boolean abandoned;
        Escrow(boolean enabled) { this.enabled = enabled; }
        synchronized void retain(Owned value) {
            if (!enabled) return;
            if (abandoned) value.close();
            else {
                if (values.size() == 2) throw new AssertionError("Payload budget");
                values.add(value);
            }
        }
        synchronized void abandon() {
            abandoned = true;
            for (Owned value : values) value.close();
            values.clear();
        }
        synchronized void transfer(List<Owned> results) {
            if (enabled && (!values.containsAll(results) || values.size() != results.size())) throw new AssertionError("Ownership transfer");
            values.clear();
            abandoned = true;
        }
    }

    static final class Context {
        final String scenario;
        final Escrow escrow;
        final CountDownLatch started = new CountDownLatch(2), releaseLate = new CountDownLatch(1), stopped = new CountDownLatch(2);
        final CountDownLatch beforeClose = new CountDownLatch(1);
        final AtomicBoolean operationReturned = new AtomicBoolean();
        final AtomicInteger created = new AtomicInteger(), closed = new AtomicInteger(), interrupted = new AtomicInteger();
        final AtomicInteger transferred = new AtomicInteger(), bundlesCreated = new AtomicInteger(), bundlesClosed = new AtomicInteger();
        final AtomicInteger running = new AtomicInteger(), peakRunning = new AtomicInteger();
        final List<Owned> all = new ArrayList<>(2);
        final AtomicReference<Throwable> uncaught = new AtomicReference<>();
        String lateState = "not-observed";
        volatile boolean closeBlockedAfterOwnerInterrupt;
        volatile long joinEventNanos, closeStartNanos, closeEndNanos;
        Context(String scenario, boolean safe) { this.scenario = scenario; escrow = new Escrow(safe); }
        Owned child(int index) throws Exception {
            int active = running.incrementAndGet(); peakRunning.accumulateAndGet(active, Math::max); started.countDown();
            try {
                started.await();
                return switch (scenario) {
                    case "success" -> new Owned(this, index);
                    case "failure", "failure-reverse" -> {
                        int failing = scenario.equals("failure") ? 0 : 1;
                        if (index == failing) { new Owned(this, index); throw new java.io.IOException("source rejected"); }
                        Thread.sleep(10_000); throw new AssertionError("Uncancelled sibling");
                    }
                    case "timeout", "interrupt" -> { Thread.sleep(10_000); throw new AssertionError("Uncancelled child"); }
                    case "late", "close-interrupt" -> {
                        if (index == 0 && scenario.equals("late")) throw new java.io.IOException("cancel before late result");
                        if (index == 1 && scenario.equals("close-interrupt")) yield new Owned(this, index);
                        boolean released = false;
                        while (!released) {
                            try { releaseLate.await(); released = true; }
                            catch (InterruptedException ignored) { interrupted.incrementAndGet(); }
                        }
                        yield new Owned(this, index);
                    }
                    case "stubborn" -> {
                        if (index == 1) yield new Owned(this, index);
                        for (;;) {
                            try { Thread.sleep(50); }
                            catch (InterruptedException ignored) { interrupted.incrementAndGet(); }
                        }
                    }
                    default -> throw new IllegalArgumentException("Unknown scenario");
                };
            } catch (InterruptedException cancellation) {
                interrupted.incrementAndGet(); throw cancellation;
            } finally { running.decrementAndGet(); stopped.countDown(); }
        }
        void event(String event) {
            long now = System.nanoTime();
            if (event.startsWith("JOIN_")) joinEventNanos = now;
            if (event.equals("BEFORE_CLOSE")) { closeStartNanos = now; beforeClose.countDown(); }
            if (event.equals("AFTER_CLOSE")) closeEndNanos = now;
            System.out.println("EVENT " + event); System.out.flush();
        }
    }

    static void main(String engine, String[] args, Runner runner) throws Exception {
        String scenario = args[0]; boolean safe = args.length == 1 || !args[1].equals("naive");
        var context = new Context(scenario, safe);
        Thread owner = Thread.currentThread();
        Thread interrupter = null;
        if (scenario.equals("interrupt")) {
            interrupter = Thread.ofPlatform().name("experiment-caller-cancel").start(() -> {
                try { context.started.await(); owner.interrupt(); }
                catch (InterruptedException error) { context.uncaught.set(error); }
            });
        } else if (scenario.equals("close-interrupt")) {
            interrupter = Thread.ofPlatform().name("experiment-interrupt-close").start(() -> {
                try {
                    context.beforeClose.await();
                    owner.interrupt();
                    context.event("OWNER_INTERRUPT_DURING_CLOSE");
                    Thread.sleep(150);
                    context.closeBlockedAfterOwnerInterrupt = !context.operationReturned.get() && context.running.get() > 0;
                    context.releaseLate.countDown();
                } catch (InterruptedException error) { context.uncaught.set(error); }
            });
        }
        long start = System.nanoTime(); String outcome;
        try (var prepared = new Prepared(context, runner.run(context))) {
            if (!prepared.parts.stream().allMatch(Owned::live)) throw new AssertionError("Prepared result is not owned");
            outcome = "success";
        } catch (Exception failure) {
            outcome = failure.getClass().getSimpleName();
        } finally {
            context.releaseLate.countDown();
            context.escrow.abandon();
        }
        long operationNanos = System.nanoTime() - start;
        boolean ownerInterrupted = Thread.currentThread().isInterrupted();
        context.operationReturned.set(true);
        context.event("OPERATION_RETURNED");
        Thread.interrupted();
        if (interrupter != null) interrupter.join();
        boolean terminated = context.stopped.await(3, TimeUnit.SECONDS);
        int live = context.created.get() - context.closed.get();
        int finalCleanup = 0;
        synchronized (context.all) {
            for (Owned value : context.all) if (value.live()) { value.close(); finalCleanup++; }
        }
        if (context.uncaught.get() != null) throw new AssertionError(context.uncaught.get());
        boolean expectedSuccess = scenario.equals("success");
        if (expectedSuccess != outcome.equals("success")) throw new AssertionError("Unexpected outcome " + outcome);
        if (context.bundlesCreated.get() != (expectedSuccess ? 1 : 0) || context.bundlesCreated.get() != context.bundlesClosed.get()) {
            throw new AssertionError("Prepared bundle ownership");
        }
        if (!terminated || context.running.get() != 0 || context.peakRunning.get() > 2) throw new AssertionError("Unterminated work");
        if (safe && live != 0) throw new AssertionError("Owned result leaked: " + live);
        if (!safe && (live != 1 || !scenario.equals("late"))) throw new AssertionError("Negative fixture did not expose discarded result");
        if (scenario.equals("close-interrupt") && (!context.closeBlockedAfterOwnerInterrupt || !ownerInterrupted)) {
            throw new AssertionError("Close interruption oracle");
        }
        System.out.println("{\"engine\":\"" + engine + "\",\"scenario\":\"" + scenario + "\",\"safeEscrow\":" + safe
            + ",\"outcome\":\"" + outcome + "\",\"operationNanos\":" + operationNanos
            + ",\"observationNanos\":" + (System.nanoTime() - start) + ",\"created\":" + context.created
            + ",\"closed\":" + context.closed + ",\"liveBeforeFixtureCleanup\":" + live
            + ",\"fixtureCleanup\":" + finalCleanup + ",\"interruptedChildren\":" + context.interrupted
            + ",\"transferredPayloads\":" + context.transferred + ",\"bundlesCreated\":" + context.bundlesCreated
            + ",\"bundlesClosed\":" + context.bundlesClosed
            + ",\"peakRunning\":" + context.peakRunning + ",\"remainingWorkers\":" + context.running
            + ",\"joinEventNanos\":" + (context.joinEventNanos == 0 ? -1 : context.joinEventNanos - start)
            + ",\"closeNanos\":" + (context.closeEndNanos - context.closeStartNanos)
            + ",\"ownerInterruptedAtReturn\":" + ownerInterrupted
            + ",\"closeBlockedAfterOwnerInterrupt\":" + context.closeBlockedAfterOwnerInterrupt
            + ",\"lateSubtaskState\":\"" + context.lateState + "\"}");
    }
}
