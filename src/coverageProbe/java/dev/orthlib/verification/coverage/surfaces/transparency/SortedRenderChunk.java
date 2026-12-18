package dev.orthlib.verification.coverage.surfaces.transparency;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Finite fixture observer of the shipped chunk compiler and transparency sorter.
 * Publication is always delegated: the observer cannot make stale native work pass.
 */
public final class SortedRenderChunk extends RenderChunk {
    private static final int MAX_ATTEMPTS = 8;
    private final Minecraft minecraft;
    private final LongSupplier generation;
    private final Map<ChunkCompileTaskGenerator, Attempt> admitted = new ConcurrentHashMap<>();
    private final Map<CompiledChunk, Attempt> prepared = new ConcurrentHashMap<>();
    public final AtomicReference<Throwable> failure = new AtomicReference<>();
    public final List<Attempt> publications = new CopyOnWriteArrayList<>();
    public volatile long request;
    public volatile long incarnation = 1;
    public volatile boolean retired;
    public volatile int stalePublications;
    private Attempt capturing;
    private boolean holdNext;

    public SortedRenderChunk(Minecraft minecraft, LongSupplier generation, BlockPos origin) {
        super(minecraft.world, minecraft.renderGlobal, 987657);
        this.minecraft = minecraft;
        this.generation = generation;
        requireOwner();
        setPosition(origin.getX(), origin.getY(), origin.getZ());
    }

    public void holdNext() {
        requireAdmission();
        if (holdNext) throw new IllegalStateException("A native CPU hold is already armed");
        holdNext = true;
    }

    public Attempt latest() {
        return admitted.values().stream().filter(attempt -> attempt.id == request).findFirst().orElseThrow();
    }

    public List<Attempt> attempts() {
        return admitted.values().stream().sorted(Comparator.comparingLong(attempt -> attempt.id)).toList();
    }

    @Override public ChunkCompileTaskGenerator makeCompileTaskChunk() {
        requireAdmission();
        Attempt attempt = new Attempt(++request, "REBUILD_CHUNK", incarnation,
                generation.getAsLong(), getWorld(), holdNext);
        holdNext = false;
        capturing = attempt;
        try {
            ChunkCompileTaskGenerator task = super.makeCompileTaskChunk();
            attempt.task = task;
            admitted.put(task, attempt);
            return task;
        } finally {
            capturing = null;
        }
    }

    @Override public ChunkCompileTaskGenerator makeCompileTaskTransparency() {
        requireAdmission();
        // Native admission can decline while a rebuild is pending. Do not invent a request.
        ChunkCompileTaskGenerator task = super.makeCompileTaskTransparency();
        if (task == null) return null;
        Attempt attempt = new Attempt(++request, "RESORT_TRANSPARENCY", incarnation,
                generation.getAsLong(), getWorld(), holdNext);
        holdNext = false;
        attempt.task = task;
        attempt.compiledAtAdmission = task.getCompiledChunk();
        admitted.put(task, attempt);
        return task;
    }

    @Override protected ChunkCache createRegionRenderCache(World world, BlockPos from,
                                                          BlockPos to, int padding) {
        requireOwner();
        Attempt attempt = capturing;
        if (attempt == null || attempt.world != world || attempt.cacheCaptured) {
            throw new IllegalStateException("Native world cache capture has no unique admitted rebuild");
        }
        // Keep the native cache itself, including its existing world and lighting semantics.
        ChunkCache cache = super.createRegionRenderCache(world, from, to, padding);
        attempt.cacheCaptured = true;
        attempt.cacheCaptureThread = Thread.currentThread().threadId();
        attempt.cacheMinimum = from.toImmutable();
        attempt.cacheMaximum = to.toImmutable();
        attempt.cachePadding = padding;
        return cache;
    }

    @Override public void rebuildChunk(float x, float y, float z, ChunkCompileTaskGenerator task) {
        execute(x, y, z, task, "REBUILD_CHUNK", () -> super.rebuildChunk(x, y, z, task));
    }

    @Override public void resortTransparency(float x, float y, float z, ChunkCompileTaskGenerator task) {
        execute(x, y, z, task, "RESORT_TRANSPARENCY", () -> super.resortTransparency(x, y, z, task));
    }

    private void execute(float x, float y, float z, ChunkCompileTaskGenerator task,
                         String kind, Runnable nativeOperation) {
        Attempt attempt = admitted.get(task);
        if (attempt == null || !kind.equals(attempt.kind)) {
            IllegalStateException problem = new IllegalStateException("Native worker has no matching admitted task");
            failure.compareAndSet(null, problem);
            throw problem;
        }
        attempt.workerThread = Thread.currentThread().threadId();
        attempt.cameraX = x;
        attempt.cameraY = y;
        attempt.cameraZ = z;
        try {
            nativeOperation.run();
            attempt.compiled = task.getCompiledChunk();
            if (attempt.compiled != null) prepared.put(attempt.compiled, attempt);
            attempt.cpuComplete = true;
            if (attempt.held && !attempt.release.await(45, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Bounded post-CPU hold expired for native request " + attempt.id);
            }
        } catch (Throwable problem) {
            if (problem instanceof InterruptedException) Thread.currentThread().interrupt();
            failure.compareAndSet(null, problem);
            task.finish();
        } finally {
            attempt.returned = true;
        }
    }

    @Override public void setCompiledChunk(CompiledChunk compiled) {
        Attempt attempt = prepared.get(compiled);
        if (attempt == null) {
            failure.compareAndSet(null, new IllegalStateException("Native publication has no observed CPU completion"));
        } else {
            attempt.publicationThread = Thread.currentThread().threadId();
            attempt.publicationRequest = request;
            attempt.publicationGeneration = generation.getAsLong();
            attempt.publicationIncarnation = incarnation;
            attempt.publicationWorldMatches = attempt.world == minecraft.world;
            attempt.published = true;
            if (retired || !attempt.publicationWorldMatches || attempt.id != request
                    || attempt.generation != attempt.publicationGeneration
                    || attempt.incarnation != incarnation) {
                stalePublications++;
            }
            publications.add(attempt);
        }
        // Never reject, replace, or hide a callback here. Cancellation belongs to the host.
        super.setCompiledChunk(compiled);
    }

    /** Finish native admission before retiring fixture-owned worker and GPU resources. */
    public void retire() {
        requireOwner();
        if (retired) return;
        stopCompileTask();
        incarnation++;
        retired = true;
        releaseAll();
    }

    public void releaseAll() {
        requireOwner();
        admitted.values().forEach(attempt -> attempt.release.countDown());
    }

    private void requireAdmission() {
        requireOwner();
        if (retired || admitted.size() >= MAX_ATTEMPTS || getWorld() != minecraft.world) {
            throw new IllegalStateException("Native transparency fixture admission is unavailable");
        }
    }

    private void requireOwner() {
        if (!minecraft.isCallingFromMinecraftThread()) {
            throw new IllegalStateException("Native transparency fixture requires the client owner thread");
        }
    }

    public static final class Attempt {
        public final long id;
        public final String kind;
        public final long incarnation;
        public final long generation;
        public final World world;
        public final int worldIdentity;
        public final boolean held;
        public final long captureThread;
        public final CountDownLatch release = new CountDownLatch(1);
        public volatile long workerThread;
        public volatile long publicationThread;
        public volatile long publicationRequest;
        public volatile long publicationGeneration;
        public volatile long publicationIncarnation;
        public volatile boolean publicationWorldMatches;
        public volatile float cameraX;
        public volatile float cameraY;
        public volatile float cameraZ;
        public volatile boolean cacheCaptured;
        public volatile long cacheCaptureThread;
        public volatile BlockPos cacheMinimum;
        public volatile BlockPos cacheMaximum;
        public volatile int cachePadding;
        public volatile ChunkCompileTaskGenerator task;
        public volatile CompiledChunk compiledAtAdmission;
        public volatile CompiledChunk compiled;
        public volatile boolean cpuComplete;
        public volatile boolean returned;
        public volatile boolean published;

        private Attempt(long id, String kind, long incarnation, long generation, World world, boolean held) {
            this.id = id;
            this.kind = kind;
            this.incarnation = incarnation;
            this.generation = generation;
            this.world = world;
            this.worldIdentity = System.identityHashCode(world);
            this.held = held;
            this.captureThread = Thread.currentThread().threadId();
        }

        public Map<String, Object> observation() {
            var result = new LinkedHashMap<String, Object>();
            result.put("request", id);
            result.put("kind", kind);
            result.put("worldIdentity", worldIdentity);
            result.put("worldIncarnation", incarnation);
            result.put("atlasGeneration", generation);
            result.put("captureThread", captureThread);
            result.put("workerThread", workerThread);
            result.put("publicationThread", publicationThread);
            result.put("publicationRequest", publicationRequest);
            result.put("publicationGeneration", publicationGeneration);
            result.put("publicationIncarnation", publicationIncarnation);
            result.put("publicationWorldMatches", publicationWorldMatches);
            result.put("camera", List.of(cameraX, cameraY, cameraZ));
            result.put("held", held);
            result.put("cpuComplete", cpuComplete);
            result.put("returned", returned);
            result.put("published", published);
            result.put("cacheCaptured", cacheCaptured);
            result.put("cacheCaptureThread", cacheCaptureThread);
            result.put("cacheMinimum", coordinates(cacheMinimum));
            result.put("cacheMaximum", coordinates(cacheMaximum));
            result.put("cachePadding", cachePadding);
            result.put("compiledIdentity", compiled == null ? 0 : System.identityHashCode(compiled));
            result.put("reusedCompiledState", compiled != null && compiled == compiledAtAdmission);
            result.put("nativeTaskStatus", task == null ? null : task.getStatus().name());
            return result;
        }

        private static List<Integer> coordinates(BlockPos position) {
            return position == null ? null : List.of(position.getX(), position.getY(), position.getZ());
        }
    }
}
