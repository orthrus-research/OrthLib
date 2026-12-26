package dev.orthlib.verification.mesh;

import dev.orthlib.client.mesh.MeshCapture;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/** Observes public native hooks. It never implements a publication filter. */
final class ObservedMeshChunk extends RenderChunk {
    private final Minecraft minecraft;
    private final LongSupplier generation;
    private final Map<ChunkCompileTaskGenerator, Attempt> attempts = new ConcurrentHashMap<>();
    private final Map<CompiledChunk, Attempt> prepared = new ConcurrentHashMap<>();
    final AtomicReference<Throwable> failure = new AtomicReference<>();
    final List<Attempt> publications = new ArrayList<>(); // owner thread only
    volatile long request;
    volatile long incarnation = 1;
    volatile boolean retired;
    int stalePublications;
    private Attempt capturing;
    private boolean holdNext;
    private boolean invalidateNext;
    private static final Object CANCELLED_REQUEST = new Object();
    final BlockPos machinePosition;

    ObservedMeshChunk(Minecraft minecraft, LongSupplier generation, BlockPos position) {
        super(minecraft.world, minecraft.renderGlobal, 987654);
        this.minecraft = minecraft;
        this.generation = generation;
        this.machinePosition = position.add(8, 4, 8);
        setPosition(position.getX(), position.getY(), position.getZ());
    }

    void holdNext() { holdNext = true; }
    void invalidateNext() { invalidateNext = true; }

    private MeshCapture.Identity currentIdentity() {
        if (retired || minecraft.world == null || minecraft.world != getWorld()) return null;
        Attempt current = latest();
        return new MeshCapture.Identity(current.task.isFinished() ? CANCELLED_REQUEST : current.task,
            minecraft.world, MeshModels.atlas);
    }

    Attempt latest() {
        return attempts.values().stream().filter(value -> value.id == request).findFirst().orElseThrow();
    }

    List<Attempt> allAttempts() {
        return attempts.values().stream().sorted(java.util.Comparator.comparingLong(value -> value.id)).toList();
    }

    @Override public ChunkCompileTaskGenerator makeCompileTaskChunk() {
        if (!minecraft.isCallingFromMinecraftThread() || retired || attempts.size() >= 8) {
            throw new IllegalStateException("Unadmitted native capture");
        }
        Attempt next = new Attempt(this, ++request, incarnation, generation.getAsLong(), getWorld(), holdNext, invalidateNext);
        holdNext = false;
        invalidateNext = false;
        capturing = next;
        try {
            ChunkCompileTaskGenerator task = super.makeCompileTaskChunk();
            next.task = task;
            next.identity = new MeshCapture.Identity(task, next.world, next.capturedAtlas);
            attempts.put(task, next);
            return task;
        } finally { capturing = null; }
    }

    @Override protected ChunkCache createRegionRenderCache(World world, BlockPos from, BlockPos to, int padding) {
        Attempt attempt = capturing;
        if (attempt == null || world != attempt.world || !minecraft.isCallingFromMinecraftThread()) {
            throw new IllegalStateException("Native cache capture outside admitted owner request");
        }
        attempt.captureThread = Thread.currentThread().threadId();
        attempt.cache = new CountingCache(world, from, to, padding, attempt);
        return attempt.cache;
    }

    @Override public void rebuildChunk(float x, float y, float z, ChunkCompileTaskGenerator task) {
        Attempt attempt = attempts.get(task);
        if (attempt == null) throw new IllegalStateException("Native worker has no captured request");
        attempt.workerEnteredAt = MeshCosts.now();
        attempt.workerThread = Thread.currentThread().threadId();
        try {
            try {
                org.lwjgl.opengl.GL.getCapabilities();
                attempt.workerGlContextAbsent = false;
            } catch (IllegalStateException expected) { attempt.workerGlContextAbsent = true; }
            attempt.rebuildStartedAt = MeshCosts.now();
            MeshCosts.Span rebuildTiming = MeshCosts.start();
            try { super.rebuildChunk(x, y, z, task); }
            finally {
                attempt.rebuildCost = rebuildTiming.end();
                attempt.rebuildFinishedAt = MeshCosts.now();
            }
            // Observe on this worker before native upload takes ownership; no buffer copies or mutation.
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                var buffer = task.getRegionRenderCacheBuilder().getWorldRendererByLayer(layer);
                int vertices = buffer.getVertexCount();
                attempt.nativeBuffers.add(Map.of("layer", layer.name(), "vertices", vertices,
                    "usedBytes", (long) vertices * (vertices == 0 ? 28 : buffer.getVertexFormat().getSize()),
                    "capacityBytes", buffer.getByteBuffer().capacity()));
            }
            attempt.compiled = task.getCompiledChunk();
            if (attempt.compiled != null) prepared.put(attempt.compiled, attempt);
            attempt.directInitial = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.NORMAL).observed();
            if (attempt.id == 1) {
                var smooth = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.NORMAL);
                var flat = DirectMeshChecks.emit(attempt, false, DirectMeshChecks.Mode.NORMAL);
                attempt.aoColorDifferences = DirectMeshChecks.colorDifferences(smooth, flat);
                attempt.exceptionCleanup = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.THROW).observed();
                attempt.exceptionRecovery = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.NORMAL).observed();
            }
            if (attempt.invalidateDuringEmission) {
                attempt.directAfterInvalidation = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.CANCEL_REQUEST).observed();
            }
            attempt.cpuComplete = true;
            if (attempt.hold) {
                MeshCosts.Span holdTiming = MeshCosts.start();
                try {
                    if (!attempt.release.await(45, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Bounded post-CPU hold expired for request " + attempt.id);
                    }
                } finally { attempt.holdCost = holdTiming.end(); }
            }
            if (attempt.hold) {
                attempt.directAfterInvalidation = DirectMeshChecks.emit(attempt, true, DirectMeshChecks.Mode.NORMAL).observed();
            }
        } catch (Throwable problem) {
            failure.compareAndSet(null, problem);
            task.finish();
        } finally {
            attempt.workerReturnedAt = MeshCosts.now();
            attempt.returned = true;
        }
    }

    @Override public void setCompiledChunk(CompiledChunk compiled) {
        Attempt attempt = prepared.get(compiled);
        long enteredAt = MeshCosts.now();
        MeshCosts.Span publicationTiming = MeshCosts.start();
        if (attempt == null) {
            failure.compareAndSet(null, new IllegalStateException("Unidentified native compiled publication"));
        } else {
            attempt.publicationThread = Thread.currentThread().threadId();
            attempt.publicationRequest = request;
            attempt.publicationIncarnation = incarnation;
            attempt.publicationGeneration = generation.getAsLong();
            if (retired || attempt.world != minecraft.world || attempt.id != request
                    || attempt.incarnation != incarnation || attempt.generation != generation.getAsLong()) {
                stalePublications++;
            }
            publications.add(attempt);
        }
        // Deliberately unconditional. Native cancellation must prevent a stale callback.
        super.setCompiledChunk(compiled);
        if (attempt != null) {
            attempt.publicationCost = publicationTiming.end();
            attempt.publicationEnteredAt = enteredAt;
            attempt.publicationFinishedAt = MeshCosts.now();
            attempt.published = true;
        }
    }

    void invalidateWorld() {
        stopCompileTask();
        incarnation++;
        retired = true;
    }

    void releaseAll() { attempts.values().forEach(value -> value.release.countDown()); }

    static final class Attempt {
        final ObservedMeshChunk owner;
        final long id;
        final long incarnation;
        final long generation;
        final World world;
        final boolean hold;
        final boolean invalidateDuringEmission;
        final Object capturedAtlas = MeshModels.atlas;
        final CountDownLatch release = new CountDownLatch(1);
        final long capturedAt = MeshCosts.now();
        final List<Map<String, Object>> directCosts = new ArrayList<>(5); // worker only until returned
        final List<Map<String, Object>> nativeBuffers = new ArrayList<>(4);
        volatile long workerEnteredAt;
        volatile long rebuildStartedAt;
        volatile long rebuildFinishedAt;
        volatile long workerReturnedAt;
        volatile long publicationEnteredAt;
        volatile long publicationFinishedAt;
        volatile Map<String, Object> rebuildCost;
        volatile Map<String, Object> holdCost;
        volatile Map<String, Object> publicationCost;
        final AtomicLong blockReads = new AtomicLong();
        final AtomicLong lightReads = new AtomicLong();
        final AtomicLong ownerReads = new AtomicLong();
        final AtomicLong otherReads = new AtomicLong();
        final AtomicLong modelCalls = new AtomicLong();
        final AtomicLong machineCalls = new AtomicLong();
        final AtomicLong overlayCalls = new AtomicLong();
        final AtomicLong plateCalls = new AtomicLong();
        final AtomicLong rejectedSelections = new AtomicLong();
        volatile MeshCapture.Identity identity;
        volatile Map<String, Object> directInitial;
        volatile Map<String, Object> directAfterInvalidation;
        volatile Map<String, Object> exceptionCleanup;
        volatile Map<String, Object> exceptionRecovery;
        private MeshCapture admittedCapture;
        volatile boolean workerGlContextAbsent;
        volatile int aoColorDifferences;
        volatile long captureThread;
        volatile long workerThread;
        volatile long publicationThread;
        volatile long publicationRequest;
        volatile long publicationIncarnation;
        volatile long publicationGeneration;
        volatile ChunkCompileTaskGenerator task;
        volatile CountingCache cache;
        volatile CompiledChunk compiled;
        volatile boolean cpuComplete;
        volatile boolean returned;
        volatile boolean published;

        Attempt(ObservedMeshChunk owner, long id, long incarnation, long generation, World world, boolean hold, boolean invalidateDuringEmission) {
            this.owner = owner;
            this.id = id;
            this.incarnation = incarnation;
            this.generation = generation;
            this.world = world;
            this.hold = hold;
            this.invalidateDuringEmission = invalidateDuringEmission;
        }

        MeshCapture capture() {
            if (admittedCapture == null) {
                admittedCapture = new MeshCapture(identity, () -> {
                    if (Thread.currentThread().threadId() != workerThread) throw new IllegalStateException("Wrong captured native worker");
                }, owner::currentIdentity);
            }
            return admittedCapture;
        }

        Map<String, Object> observation() {
            var result = new java.util.LinkedHashMap<String, Object>();
            result.put("request", id);
            result.put("worldIncarnation", incarnation);
            result.put("atlasGeneration", generation);
            result.put("captureThread", captureThread);
            result.put("workerThread", workerThread);
            result.put("publicationThread", publicationThread);
            result.put("publicationRequest", publicationRequest);
            result.put("publicationIncarnation", publicationIncarnation);
            result.put("publicationGeneration", publicationGeneration);
            result.put("held", hold);
            result.put("cpuComplete", cpuComplete);
            result.put("returned", returned);
            result.put("published", published);
            result.put("blockReads", blockReads.get());
            result.put("lightReads", lightReads.get());
            result.put("ownerReads", ownerReads.get());
            result.put("otherReads", otherReads.get());
            result.put("modelCalls", modelCalls.get());
            result.put("machineCalls", machineCalls.get());
            result.put("overlayCalls", overlayCalls.get());
            result.put("plateCalls", plateCalls.get());
            result.put("rejectedSelections", rejectedSelections.get());
            result.put("workerGlContextAbsent", workerGlContextAbsent);
            result.put("directInitial", directInitial);
            result.put("directAfterInvalidation", directAfterInvalidation);
            result.put("exceptionCleanup", exceptionCleanup);
            result.put("exceptionRecovery", exceptionRecovery);
            result.put("aoColorDifferences", aoColorDifferences);
            return result;
        }

        Map<String, Object> costObservation() {
            var result = new java.util.LinkedHashMap<String, Object>();
            result.put("request", id);
            result.put("worldIncarnation", incarnation);
            result.put("atlasGeneration", generation);
            result.put("captureThread", captureThread);
            result.put("workerThread", workerThread);
            result.put("publicationThread", published ? publicationThread : null);
            result.put("held", hold);
            result.put("bufferScope", "whole-native-chunk-all-layers");
            result.put("capturedAt", capturedAt);
            result.put("workerEnteredAt", workerEnteredAt);
            result.put("rebuildStartedAt", rebuildStartedAt);
            result.put("rebuildFinishedAt", rebuildFinishedAt);
            result.put("workerReturnedAt", workerReturnedAt);
            result.put("publicationEnteredAt", published ? publicationEnteredAt : null);
            result.put("publicationFinishedAt", published ? publicationFinishedAt : null);
            result.put("workerReturnToPublicationNanos", published ? publicationFinishedAt - workerReturnedAt : null);
            result.put("postRebuildToPublicationNanos", published ? publicationFinishedAt - rebuildFinishedAt : null);
            result.put("nativeRebuild", rebuildCost);
            result.put("adversarialHold", holdCost);
            result.put("ownerPublicationCallback", publicationCost);
            result.put("nativeLayerBuffers", List.copyOf(nativeBuffers));
            result.put("directCalls", List.copyOf(directCosts));
            return result;
        }
    }

    static final class CountingCache extends ChunkCache implements MeshModels.CapturedView {
        private final Attempt attempt;
        private final BlockPos minimum;
        private final BlockPos maximum;

        CountingCache(World world, BlockPos from, BlockPos to, int padding, Attempt attempt) {
            super(world, from, to, padding);
            this.attempt = attempt;
            // Native lighting may sample beyond the direct [-1,16] rebuild footprint.
            minimum = from.add(-3, -3, -3);
            maximum = to.add(3, 3, 3);
        }

        @Override public Attempt capture() { return attempt; }

        private void read(BlockPos position, AtomicLong counter) {
            if (counter.incrementAndGet() > 500_000 || position.getX() < minimum.getX()
                    || position.getY() < minimum.getY() || position.getZ() < minimum.getZ()
                    || position.getX() > maximum.getX() || position.getY() > maximum.getY()
                    || position.getZ() > maximum.getZ()) {
                throw new IllegalStateException("Native cache exceeded registered read bound");
            }
            long thread = Thread.currentThread().threadId();
            if (thread == attempt.captureThread) attempt.ownerReads.incrementAndGet();
            else if (thread != attempt.workerThread) attempt.otherReads.incrementAndGet();
        }

        @Override public IBlockState getBlockState(BlockPos position) {
            read(position, attempt.blockReads);
            return super.getBlockState(position);
        }

        @Override public int getCombinedLight(BlockPos position, int light) {
            read(position, attempt.lightReads);
            return super.getCombinedLight(position, light);
        }
    }
}
