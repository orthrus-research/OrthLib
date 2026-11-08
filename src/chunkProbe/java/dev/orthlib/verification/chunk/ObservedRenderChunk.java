package dev.orthlib.verification.chunk;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.math.BlockPos;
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
final class ObservedRenderChunk extends RenderChunk {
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

    ObservedRenderChunk(Minecraft minecraft, LongSupplier generation, BlockPos position) {
        super(minecraft.world, minecraft.renderGlobal, 987654);
        this.minecraft = minecraft;
        this.generation = generation;
        setPosition(position.getX(), position.getY(), position.getZ());
    }

    void holdNext() { holdNext = true; }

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
        Attempt next = new Attempt(++request, incarnation, generation.getAsLong(), getWorld(), holdNext);
        holdNext = false;
        capturing = next;
        try {
            ChunkCompileTaskGenerator task = super.makeCompileTaskChunk();
            next.task = task;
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
        attempt.workerThread = Thread.currentThread().threadId();
        try {
            super.rebuildChunk(x, y, z, task);
            attempt.compiled = task.getCompiledChunk();
            if (attempt.compiled != null) prepared.put(attempt.compiled, attempt);
            attempt.cpuComplete = true;
            if (attempt.hold && !attempt.release.await(45, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Bounded post-CPU hold expired for request " + attempt.id);
            }
        } catch (Throwable problem) {
            failure.compareAndSet(null, problem);
            task.finish();
        } finally { attempt.returned = true; }
    }

    @Override public void setCompiledChunk(CompiledChunk compiled) {
        Attempt attempt = prepared.get(compiled);
        if (attempt == null) {
            failure.compareAndSet(null, new IllegalStateException("Unidentified native compiled publication"));
        } else {
            attempt.publicationThread = Thread.currentThread().threadId();
            attempt.publicationRequest = request;
            attempt.publicationIncarnation = incarnation;
            attempt.publicationGeneration = generation.getAsLong();
            attempt.published = true;
            if (retired || attempt.world != minecraft.world || attempt.id != request
                    || attempt.incarnation != incarnation || attempt.generation != generation.getAsLong()) {
                stalePublications++;
            }
            publications.add(attempt);
        }
        // Deliberately unconditional. Native cancellation must prevent a stale callback.
        super.setCompiledChunk(compiled);
    }

    void invalidateWorld() {
        stopCompileTask();
        incarnation++;
        retired = true;
    }

    void releaseAll() { attempts.values().forEach(value -> value.release.countDown()); }

    static final class Attempt {
        final long id;
        final long incarnation;
        final long generation;
        final World world;
        final boolean hold;
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicLong blockReads = new AtomicLong();
        final AtomicLong lightReads = new AtomicLong();
        final AtomicLong ownerReads = new AtomicLong();
        final AtomicLong otherReads = new AtomicLong();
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

        Attempt(long id, long incarnation, long generation, World world, boolean hold) {
            this.id = id;
            this.incarnation = incarnation;
            this.generation = generation;
            this.world = world;
            this.hold = hold;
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
            return result;
        }
    }

    private static final class CountingCache extends ChunkCache {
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
