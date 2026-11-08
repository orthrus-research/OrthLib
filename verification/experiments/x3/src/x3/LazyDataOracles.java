package x3;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** Functional and bounded retention observations; elapsed values are not statistical benchmarks. */
public final class LazyDataOracles {
    private static final int THREADS = 8;
    private static final int GENERATIONS = 128;
    private static final int INPUT_BYTES = 65_536;
    private static final int TABLE_ENTRIES = 4_096;
    private static int checks;

    private LazyDataOracles() {}

    public static void main(String[] args) throws Exception {
        var kinds = new ArrayList<Object>();
        for (var kind : Reference.Kind.values()) {
            parity(kind);
            var contention = contention(kind);
            var failure = failures(kind);
            replacement(kind);
            if (kind != Reference.Kind.EAGER) recursion(kind);
            var retention = retention(kind);
            kinds.add(fields("kind", kind.name(), "contention", contention,
                "failure", failure, "retention", retention));
        }
        System.out.println(json(fields("schema", 1, "status", "passed", "checks", checks,
            "jdk", System.getProperty("java.runtime.version"), "threads", THREADS,
            "retentionGenerations", GENERATIONS, "capturedInputBytesPerGeneration", INPUT_BYTES,
            "tableEntriesPerGeneration", TABLE_ENTRIES,
            "elapsedClassification", "Functional observation only; use JMH for timing comparisons",
            "collectionClassification", "Bounded nondeterministic weak-reference GC observations; not a reclamation guarantee",
            "results", kinds)));
    }

    private static Reference.Generation create(Reference.Kind kind, Supplier<Reference.Table> supplier) {
        return kind == Reference.Kind.LAZY ? new LazyGeneration(supplier) : Reference.createOrdinary(kind, supplier);
    }

    private static void parity(Reference.Kind kind) {
        for (int entries : new int[] {16, TABLE_ENTRIES}) {
            for (int seed : new int[] {0, 17, -1, Integer.MIN_VALUE, Integer.MAX_VALUE}) {
                var attempts = new AtomicInteger();
                var expected = Reference.build(entries, seed);
                var generation = create(kind, () -> {
                    attempts.incrementAndGet();
                    return Reference.build(entries, seed);
                });
                require(attempts.get() == (kind == Reference.Kind.EAGER ? 1 : 0), "initialization timing");
                var actual = generation.get();
                require(actual.size() == expected.size(), "table size parity");
                require(actual.checksum() == expected.checksum(), "table checksum parity");
                for (int index = 0; index < entries; index++)
                    require(actual.at(index) == expected.at(index), "table entry parity");
                require(generation.get() == actual && attempts.get() == 1, "single successful value identity");
            }
        }
        int[] input = {1, 2, 3};
        var isolated = create(kind, () -> new Reference.Table(input)).get();
        long checksum = isolated.checksum();
        input[0] = 999;
        require(isolated.at(0) == 1 && isolated.checksum() == checksum, "table does not expose mutable input alias");
    }

    private static Map<String, Object> contention(Reference.Kind kind) throws Exception {
        var attempts = new AtomicInteger();
        var inFlight = new AtomicInteger();
        var maximumInFlight = new AtomicInteger();
        var supplierThread = new AtomicReference<String>();
        var release = new CountDownLatch(1);
        var attempting = new CountDownLatch(THREADS);
        var start = new CyclicBarrier(THREADS + 1);
        var generation = create(kind, () -> {
            attempts.incrementAndGet();
            int concurrent = inFlight.incrementAndGet();
            maximumInFlight.accumulateAndGet(concurrent, Math::max);
            supplierThread.set(Thread.currentThread().getName());
            try {
                if (kind != Reference.Kind.EAGER) await(release);
                return Reference.build(TABLE_ENTRIES, 41);
            } finally {
                inFlight.decrementAndGet();
            }
        });
        var pool = Executors.newFixedThreadPool(THREADS,
            Thread.ofPlatform().daemon().name("x3-contender-", 0).factory());
        var futures = new ArrayList<Future<Reference.Table>>();
        long elapsed;
        try {
            for (int i = 0; i < THREADS; i++) {
                futures.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    attempting.countDown();
                    return generation.get();
                }));
            }
            long begin = System.nanoTime();
            start.await(10, TimeUnit.SECONDS);
            require(attempting.await(10, TimeUnit.SECONDS), "all contender calls started");
            release.countDown();
            Reference.Table first = null;
            long expectedChecksum = Reference.build(TABLE_ENTRIES, 41).checksum();
            for (var future : futures) {
                var value = future.get(10, TimeUnit.SECONDS);
                if (first == null) first = value;
                require(value == first, "contenders observe the identical published value");
                require(value.checksum() == expectedChecksum && value.size() == TABLE_ENTRIES,
                    "contenders observe fully initialized contents");
            }
            elapsed = System.nanoTime() - begin;
            require(attempts.get() == 1 && maximumInFlight.get() == 1, "one serialized successful initialization");
            if (kind != Reference.Kind.EAGER)
                require(supplierThread.get().startsWith("x3-contender-"), "first caller executes supplier");
        } finally {
            release.countDown();
            pool.shutdownNow();
            require(pool.awaitTermination(10, TimeUnit.SECONDS), "contender executor terminated");
        }
        return fields("attempts", attempts.get(), "maxConcurrentSuppliers", maximumInFlight.get(),
            "supplierThread", supplierThread.get(), "functionalElapsedNanos", elapsed,
            "eagerConstructionExcludedFromElapsed", kind == Reference.Kind.EAGER);
    }

    private static Map<String, Object> failures(Reference.Kind kind) {
        var transientAttempts = new AtomicInteger();
        var transientProblem = new IllegalArgumentException("x3 transient fixture");
        Supplier<Reference.Table> transientSupplier = () -> {
            if (transientAttempts.incrementAndGet() == 1) throw transientProblem;
            return Reference.build(16, 7);
        };
        Reference.Generation recovered;
        if (kind == Reference.Kind.EAGER) {
            expect(IllegalArgumentException.class, transientProblem, () -> create(kind, transientSupplier));
            recovered = create(kind, transientSupplier);
        } else {
            recovered = create(kind, transientSupplier);
            expect(IllegalArgumentException.class, transientProblem, recovered::get);
        }
        var value = recovered.get();
        require(recovered.get() == value && transientAttempts.get() == 2, "transient failure retries and then caches");

        var persistentAttempts = new AtomicInteger();
        var persistentProblem = new IllegalStateException("x3 persistent fixture");
        Supplier<Reference.Table> persistentSupplier = () -> {
            persistentAttempts.incrementAndGet(); throw persistentProblem;
        };
        if (kind == Reference.Kind.EAGER) {
            for (int i = 0; i < 4; i++)
                expect(IllegalStateException.class, persistentProblem, () -> create(kind, persistentSupplier));
        } else {
            var failing = create(kind, persistentSupplier);
            for (int i = 0; i < 4; i++) expect(IllegalStateException.class, persistentProblem, failing::get);
        }
        require(persistentAttempts.get() == 4, "persistent failures are retried, not cached");

        var nullAttempts = new AtomicInteger();
        Supplier<Reference.Table> nullSupplier = () -> { nullAttempts.incrementAndGet(); return null; };
        if (kind == Reference.Kind.EAGER) {
            for (int i = 0; i < 3; i++) expect(NullPointerException.class, null, () -> create(kind, nullSupplier));
        } else {
            var invalid = create(kind, nullSupplier);
            for (int i = 0; i < 3; i++) expect(NullPointerException.class, null, invalid::get);
        }
        require(nullAttempts.get() == 3, "null is rejected without recording a value");
        return fields("transientAttempts", transientAttempts.get(), "persistentAttempts", persistentAttempts.get(),
            "nullAttempts", nullAttempts.get(), "failureStage", kind == Reference.Kind.EAGER ? "construction" : "first/repeated access");
    }

    private static void recursion(Reference.Kind kind) {
        var slot = new Reference.Generation[1];
        var recurse = new AtomicBoolean(true);
        var attempts = new AtomicInteger();
        slot[0] = create(kind, () -> {
            attempts.incrementAndGet();
            return recurse.get() ? slot[0].get() : Reference.build(16, 29);
        });
        expect(IllegalStateException.class, null, slot[0]::get);
        expect(IllegalStateException.class, null, slot[0]::get);
        recurse.set(false);
        var recovered = slot[0].get();
        require(slot[0].get() == recovered && attempts.get() == 3, "recursive failure clears initialization guard");
    }

    private static void replacement(Reference.Kind kind) {
        var oldAttempts = new AtomicInteger();
        var newAttempts = new AtomicInteger();
        var old = create(kind, () -> { oldAttempts.incrementAndGet(); return Reference.build(16, 123); });
        var current = new AtomicReference<>(old);
        var before = current.get().get();
        long beforeChecksum = before.checksum();
        var replacement = create(kind, () -> { newAttempts.incrementAndGet(); return Reference.build(16, 456); });
        current.set(replacement);
        var after = current.get().get();
        require(current.get() == replacement && before != after, "reload replaces whole generation");
        require(before.checksum() == beforeChecksum && old.get() == before, "old generation remains historical");
        require(after.checksum() == Reference.build(16, 456).checksum(), "new generation uses new inputs");
        require(oldAttempts.get() == 1 && newAttempts.get() == 1, "each generation initializes once");
    }

    private static Map<String, Object> retention(Reference.Kind kind) throws InterruptedException {
        var batch = makeBatch(kind);
        var before = observe(batch, "beforeAccess");
        if (kind != Reference.Kind.EAGER)
            require((int) before.get("liveCapturedInputs") == GENERATIONS, "unused generation retains its required inputs");
        initialize(batch);
        var initialized = observe(batch, "afterInitialization");
        require((int) initialized.get("liveTables") == GENERATIONS, "live initialized generations retain their tables");
        require((int) initialized.get("liveGenerations") == GENERATIONS, "active generations stay reachable");
        Arrays.fill(batch.owners, null);
        var retired = observe(batch, "afterOwnerRelease");
        return fields("beforeAccess", before, "afterInitialization", initialized, "afterOwnerRelease", retired,
            "payloadBudgetBytes", (long) GENERATIONS * INPUT_BYTES,
            "tablePrimitiveBytes", (long) GENERATIONS * TABLE_ENTRIES * Integer.BYTES,
            "budgetExcludes", "object headers, weak references, holders and ordinary runtime overhead",
            "collectionObservation", ((int) retired.get("liveGenerations") == 0 && (int) retired.get("liveTables") == 0
                && (int) retired.get("liveCapturedInputs") == 0) ? "all referents observed released" : "some referents not collected within bounded observation");
    }

    private static Batch makeBatch(Reference.Kind kind) {
        var batch = new Batch();
        for (int i = 0; i < GENERATIONS; i++) addGeneration(batch, kind, i);
        return batch;
    }

    private static void addGeneration(Batch batch, Reference.Kind kind, int index) {
        byte[] input = new byte[INPUT_BYTES];
        Arrays.fill(input, (byte) index);
        batch.inputs.add(new WeakReference<>(input));
        var generation = create(kind, new CapturedInput(input));
        batch.owners[index] = generation;
        batch.generations.add(new WeakReference<>(generation));
    }

    private static void initialize(Batch batch) {
        for (var generation : batch.owners) batch.tables.add(new WeakReference<>(generation.get()));
    }

    private static Map<String, Object> observe(Batch batch, String stage) throws InterruptedException {
        long begin = System.nanoTime();
        for (int attempt = 0; attempt < 8; attempt++) {
            System.gc();
            Thread.sleep(10);
        }
        var result = fields("stage", stage, "gcRequests", 8, "elapsedNanos", System.nanoTime() - begin,
            "liveCapturedInputs", live(batch.inputs), "liveGenerations", live(batch.generations),
            "trackedTables", batch.tables.size(), "liveTables", live(batch.tables));
        java.lang.ref.Reference.reachabilityFence(batch.owners);
        return result;
    }

    private static int live(List<? extends WeakReference<?>> refs) {
        int count = 0;
        for (var ref : refs) if (ref.get() != null) count++;
        return count;
    }

    private static final class Batch {
        final Reference.Generation[] owners = new Reference.Generation[GENERATIONS];
        final List<WeakReference<byte[]>> inputs = new ArrayList<>();
        final List<WeakReference<Reference.Generation>> generations = new ArrayList<>();
        final List<WeakReference<Reference.Table>> tables = new ArrayList<>();
    }

    private static final class CapturedInput implements Supplier<Reference.Table> {
        private final byte[] input;
        CapturedInput(byte[] input) { this.input = input; }
        @Override public Reference.Table get() {
            int seed = 1;
            for (byte value : input) seed = 31 * seed + value;
            return Reference.build(TABLE_ENTRIES, seed);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture latch timed out");
        } catch (InterruptedException problem) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fixture supplier interrupted", problem);
        }
    }

    private static void expect(Class<? extends Throwable> type, Throwable same, Runnable action) {
        try {
            action.run();
        } catch (Throwable problem) {
            require(type.isInstance(problem), "expected " + type.getSimpleName() + " but got " + problem);
            if (same != null) require(problem == same, "original failure identity is preserved");
            return;
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }

    private static Map<String, Object> fields(Object... pairs) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String) pairs[i], pairs[i + 1]);
        return result;
    }

    private static String json(Object value) {
        if (value instanceof String text)
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\"";
        if (value instanceof Map<?, ?> map) {
            var parts = new ArrayList<String>();
            for (var entry : map.entrySet()) parts.add(json(entry.getKey()) + ":" + json(entry.getValue()));
            return "{" + String.join(",", parts) + "}";
        }
        if (value instanceof List<?> list) {
            var parts = new ArrayList<String>();
            for (var element : list) parts.add(json(element));
            return "[" + String.join(",", parts) + "]";
        }
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        throw new IllegalArgumentException("Unsupported JSON value: " + value);
    }
}
