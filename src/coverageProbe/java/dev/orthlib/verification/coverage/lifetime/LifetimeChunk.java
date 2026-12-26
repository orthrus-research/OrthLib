package dev.orthlib.verification.coverage.lifetime;

import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RegionRenderCacheBuilder;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.World;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Public native lifecycle observers; publication and cancellation callbacks always delegate. */
final class LifetimeChunk extends RenderChunk {
    final LifetimeScenario scenario;
    final Attempt attempt;
    private boolean cancellingFailure;
    private boolean captureEntered;

    LifetimeChunk(LifetimeScenario scenario, int id, String kind, BlockPos origin) {
        super(Minecraft.getMinecraft().world, Minecraft.getMinecraft().renderGlobal, 700000 + id);
        this.scenario = scenario;
        this.attempt = new Attempt(id, kind);
        setPosition(origin.getX(), origin.getY(), origin.getZ());
    }

    @Override public ChunkCompileTaskGenerator makeCompileTaskChunk() {
        LifetimeModels.owner();
        if (attempt.captureSeq != 0) throw new IllegalStateException("Only one capture per owned chunk");
        attempt.captureThread = Thread.currentThread().threadId();
        attempt.captureSeq = scenario.sequence.incrementAndGet();
        attempt.stage = scenario.staging.acquire();
        try {
            attempt.task = super.makeCompileTaskChunk();
            var identity = new MeshCapture.Identity(attempt.task, getWorld(), scenario.models.atlas);
            attempt.capture = new MeshCapture(identity, () -> {
                if (Thread.currentThread().threadId() != attempt.workerThread) throw new IllegalStateException("Wrong native model worker");
            }, () -> attempt.task.isFinished() ? null : identity);
            return attempt.task;
        } catch (CaptureFailure injected) {
            try {
                cancellingFailure = true;
                attempt.cancelStartedSeq = scenario.sequence.incrementAndGet();
                super.stopCompileTask();
                attempt.nativeCancelReturned = true;
                attempt.compiledDummy = getCompiledChunk() == CompiledChunk.DUMMY;
                int count = attempt.cancelCallbacks;
                super.stopCompileTask();
                attempt.cancelRepeatCallbacks = attempt.cancelCallbacks - count;
                attempt.taskCancelled = attempt.nativeCancelReturned && attempt.cancelCallbacks == 1;
                attempt.cancelSeq = scenario.sequence.incrementAndGet();
            } finally {
                cancellingFailure = false;
                attempt.stage.close();
            }
            throw injected;
        } catch (RuntimeException | Error failure) {
            try { super.stopCompileTask(); } finally { attempt.stage.close(); }
            throw failure;
        }
    }

    @Override protected ChunkCache createRegionRenderCache(World world, BlockPos from, BlockPos to, int padding) {
        if (captureEntered || Thread.currentThread().threadId() != attempt.captureThread) throw new IllegalStateException("Unexpected native capture");
        captureEntered = true;
        attempt.capturePhase = "create_region_render_cache";
        if (attempt.id == 4) throw new CaptureFailure();
        return new CapturedCache(world, from, to, padding, attempt);
    }

    @Override public void setNeedsUpdate(boolean immediate) {
        if (cancellingFailure && !immediate) {
            attempt.cancelCallbacks++;
            attempt.cancelCallbackSeq = scenario.sequence.incrementAndGet();
        }
        super.setNeedsUpdate(immediate);
    }

    void cancelQueued() {
        LifetimeModels.owner();
        try {
            cancellingFailure = true;
            attempt.cancelStartedSeq = scenario.sequence.incrementAndGet();
            super.stopCompileTask();
            attempt.nativeCancelReturned = true;
            attempt.taskCancelled = attempt.task.isFinished();
            attempt.compiledDummy = getCompiledChunk() == CompiledChunk.DUMMY;
            attempt.cancelSeq = scenario.sequence.incrementAndGet();
        } finally { cancellingFailure = false; attempt.stage.close(); }
    }

    @Override public void rebuildChunk(float x, float y, float z, ChunkCompileTaskGenerator task) {
        attempt.workerThread = Thread.currentThread().threadId();
        attempt.workerEnteredSeq = scenario.sequence.incrementAndGet();
        attempt.nativeBuilder = task.getRegionRenderCacheBuilder();
        attempt.nativeBuffer = attempt.nativeBuilder.getWorldRendererByLayer(BlockRenderLayer.SOLID);
        try {
            if (task != attempt.task || attempt.id > 2) throw new IllegalStateException("Unadmitted native worker activation");
            try { org.lwjgl.opengl.GL.getCapabilities(); }
            catch (IllegalStateException absent) { attempt.workerGlContextAbsent = true; }
            super.rebuildChunk(x, y, z, task);
            attempt.compiled = task.getCompiledChunk();
            attempt.nativeVertices = attempt.nativeBuffer.getVertexCount();
        } catch (Throwable failure) {
            scenario.failure.compareAndSet(null, failure);
            task.finish();
        } finally {
            attempt.stage.close();
            attempt.returnedSeq = scenario.sequence.incrementAndGet();
        }
    }

    @Override public void setCompiledChunk(CompiledChunk compiled) {
        attempt.publicationThread = Thread.currentThread().threadId();
        attempt.publicationSeq = scenario.sequence.incrementAndGet();
        attempt.published = true;
        if (attempt.id > 2 || compiled != attempt.compiled || !attempt.stage.isClosed()) {
            scenario.failure.compareAndSet(null, new IllegalStateException("Unadmitted native publication"));
        }
        super.setCompiledChunk(compiled);
    }

    final class Attempt {
        final int id;
        final String kind;
        final AtomicLong modelCalls = new AtomicLong();
        volatile long captureThread, workerThread, publicationThread;
        volatile long captureSeq, workerEnteredSeq, heldSeq, releasedSeq, returnedSeq, publicationSeq, cancelSeq, cancelStartedSeq, cancelCallbackSeq;
        volatile int builderIdentity, bufferIdentity;
        volatile int nativeVertices, uploadedBytes;
        volatile boolean workerGlContextAbsent;
        volatile boolean published, taskCancelled, captureFailureCaught, nativeCancelReturned, compiledDummy;
        volatile int cancelCallbacks, cancelRepeatCallbacks;
        volatile String dispatch = "not_called", capturePhase = "not_entered";
        volatile MeshPlan usedPlan;
        volatile RegionRenderCacheBuilder nativeBuilder;
        volatile BufferBuilder nativeBuffer;
        volatile CompiledChunk compiled;
        volatile ChunkCompileTaskGenerator task;
        volatile MeshCapture capture;
        LifetimeStaging.Lease stage;

        Attempt(int id, String kind) { this.id = id; this.kind = kind; }

        void firstModel(IBakedModel model, MeshPlan plan) {
            if (heldSeq != 0) return;
            usedPlan = plan;
            stage.copy(model);
            heldSeq = scenario.sequence.incrementAndGet();
            try {
                if (!scenario.release.await(45, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent native model hold expired");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Native model hold interrupted", interrupted);
            }
            releasedSeq = scenario.sequence.incrementAndGet();
        }

        Map<String, Object> observation() {
            var out = new LinkedHashMap<String, Object>();
            out.put("id", id); out.put("case", kind); out.put("captureThread", captureThread);
            out.put("workerThread", workerThread); out.put("publicationThread", publicationThread);
            out.put("builderIdentity", builderIdentity); out.put("bufferIdentity", bufferIdentity);
            out.put("workerGlContextAbsent", workerGlContextAbsent);
            out.put("nativeVertices", nativeVertices); out.put("uploadedBytes", uploadedBytes);
            out.put("planIdentity", usedPlan == scenario.models.plan ? 1 : 0);
            out.put("captureSeq", captureSeq); out.put("workerEnteredSeq", workerEnteredSeq);
            out.put("heldSeq", heldSeq); out.put("releasedSeq", releasedSeq); out.put("returnedSeq", returnedSeq);
            out.put("publicationSeq", publicationSeq); out.put("cancelSeq", cancelSeq);
            out.put("cancelStartedSeq", cancelStartedSeq); out.put("cancelCallbackSeq", cancelCallbackSeq);
            out.put("stageCreatedSeq", stage == null ? 0 : stage.createdSeq);
            out.put("stageReleasedSeq", stage == null ? 0 : stage.releasedSeq);
            out.put("modelCalls", modelCalls.get()); out.put("selectedQuads", stage == null ? 0 : stage.quads);
            out.put("stageWordsWritten", stage == null ? 0 : stage.written); out.put("stageReleased", stage != null && stage.isClosed());
            out.put("published", published); out.put("taskCancelled", taskCancelled);
            out.put("cancelCallbacks", cancelCallbacks); out.put("cancelRepeatCallbacks", cancelRepeatCallbacks);
            out.put("nativeCancelReturned", nativeCancelReturned); out.put("compiledDummy", compiledDummy);
            out.put("captureFailureCaught", captureFailureCaught); out.put("dispatch", dispatch); out.put("capturePhase", capturePhase);
            out.put("cancellationEvidence", id == 4 ? "native_finish_callback" : id == 3 ? "task_handle" : "none");
            return out;
        }
    }

    static final class CaptureFailure extends RuntimeException { }
    private static final class CapturedCache extends ChunkCache implements LifetimeModels.View {
        private final Attempt attempt;
        CapturedCache(World world, BlockPos from, BlockPos to, int padding, Attempt attempt) {
            super(world, from, to, padding); this.attempt = attempt;
        }
        @Override public Attempt attempt() { return attempt; }
    }
}
