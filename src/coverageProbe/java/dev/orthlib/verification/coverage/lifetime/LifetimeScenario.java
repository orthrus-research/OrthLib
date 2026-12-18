package dev.orthlib.verification.coverage.lifetime;

import dev.orthlib.verification.coverage.CoverageContext;
import dev.orthlib.verification.coverage.CoverageScenario;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** R3-13 additions: concurrent native leases, queued cancellation and failed native capture. */
public final class LifetimeScenario implements CoverageScenario {
    final AtomicLong sequence = new AtomicLong();
    final AtomicReference<Throwable> failure = new AtomicReference<>();
    final CountDownLatch release = new CountDownLatch(1);
    final LifetimeStaging staging = new LifetimeStaging(sequence);
    final LifetimeModels models = new LifetimeModels();
    private final List<LifetimeChunk> chunks = new ArrayList<>();
    private final List<Integer> vbos = new ArrayList<>();
    private List<Thread> workers = List.of();
    private ChunkRenderDispatcher dispatcher;
    private long ownerThread, bothHeldSeq, ownerReleaseSeq;
    private String beforeHash, afterHash;
    private int phase;
    private int captureAt;
    private boolean closed, retired, complete;
    private int deletedVbos, liveVbos;

    @Override public String group() { return "lifetime"; }

    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { event.getRegistry().register(models.block); }
    @SubscribeEvent public void items(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new ItemBlock(models.block).setRegistryName(LifetimeModels.NAME));
    }
    @SubscribeEvent public void mappings(ModelRegistryEvent event) {
        ModelLoader.setCustomModelResourceLocation(Item.getItemFromBlock(models.block), 0, new ModelResourceLocation(LifetimeModels.NAME, "inventory"));
    }
    @SubscribeEvent public void baked(ModelBakeEvent event) {
        var model = models.bake(event.getModelManager().getTextureMap().getAtlasSprite("minecraft:blocks/iron_block"));
        event.getModelRegistry().putObject(new ModelResourceLocation(LifetimeModels.NAME, "normal"), model);
        event.getModelRegistry().putObject(new ModelResourceLocation(LifetimeModels.NAME, "inventory"), model);
    }

    @Override public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        BlockPos marker = origin.add(4, 0, 4);
        world.setBlockState(marker, models.block.getDefaultState(), 3);
        player.connection.setPlayerLocation(marker.getX() + .5, 8, marker.getZ() - 6.5, 0, 25);
    }

    @Override public boolean clientReady(CoverageContext context) {
        return context.minecraft.world.getBlockState(context.origin.add(4, 0, 4)).getBlock() == models.block;
    }

    @Override public void start(CoverageContext context) throws Exception {
        context.requireOwner();
        ownerThread = Thread.currentThread().threadId();
        if (Runtime.getRuntime().availableProcessors() != 2 || !OpenGlHelper.useVbo() || models.plan == null) {
            throw new IllegalStateException("Lifetime native worker/VBO/plan prerequisites not met");
        }
        beforeHash = planHash();
        Set<Thread> before = Thread.getAllStackTraces().keySet();
        dispatcher = new ChunkRenderDispatcher(2);
        workers = Thread.getAllStackTraces().keySet().stream()
            .filter(thread -> !before.contains(thread) && thread.getName().startsWith("Chunk Batcher ")).toList();
        if (workers.size() != 2) throw new IllegalStateException("Expected two private native workers");
        BlockPos origin = new BlockPos(context.origin.getX() & ~15, 0, context.origin.getZ() & ~15);
        String[] kinds = {"worker_a", "worker_b", "queued_cancel", "capture_failure"};
        for (int i = 0; i < kinds.length; i++) {
            var chunk = new LifetimeChunk(this, i + 1, kinds[i], origin);
            chunks.add(chunk);
            rememberBuffers(chunk);
        }
        dispatch(chunks.get(0));
        dispatch(chunks.get(1));
    }

    private void dispatch(LifetimeChunk chunk) {
        boolean accepted = dispatcher.updateChunkLater(chunk);
        chunk.attempt.dispatch = accepted ? "accepted" : "rejected";
        if (!accepted) throw new IllegalStateException("Native dispatcher rejected admitted work");
    }

    @Override public boolean frame(CoverageContext context) throws Exception {
        context.requireOwner();
        if (failure.get() != null) throw new IllegalStateException("Lifetime native worker failure", failure.get());
        dispatcher.runChunkUploads(System.nanoTime() + 2_000_000L);
        var first = chunks.get(0).attempt;
        var second = chunks.get(1).attempt;
        if (phase == 0) {
            if (first.heldSeq == 0 || second.heldSeq == 0) return false;
            bothHeldSeq = sequence.incrementAndGet();
            context.check("concurrent_workers", first.workerThread != second.workerThread
                && first.workerThread != ownerThread && second.workerThread != ownerThread
                && first.workerGlContextAbsent && second.workerGlContextAbsent
                && workers.stream().anyMatch(thread -> thread.threadId() == first.workerThread)
                && workers.stream().anyMatch(thread -> thread.threadId() == second.workerThread),
                "Two private native workers simultaneously held inside actual model callbacks");
            context.check("shared_plan", first.usedPlan == models.plan && second.usedPlan == models.plan,
                "Both native worker callbacks admitted the same immutable exported mesh plan");
            context.check("native_leases", first.nativeBuilder != null && second.nativeBuilder != null
                && first.nativeBuilder != second.nativeBuilder && first.nativeBuffer != second.nativeBuffer
                && first.nativeBuffer != null && second.nativeBuffer != null,
                "Concurrent tasks possess distinct real native region builders and SOLID buffers");
            first.builderIdentity = first.bufferIdentity = 1;
            second.builderIdentity = second.bufferIdentity = 2;
            var queued = chunks.get(2);
            dispatch(queued);
            if (queued.attempt.task.getStatus() != ChunkCompileTaskGenerator.Status.PENDING) {
                throw new IllegalStateException("Third task was not captured and queued behind both held native workers");
            }
            queued.cancelQueued();
            context.check("queued_cancel", queued.attempt.taskCancelled && queued.attempt.nativeCancelReturned
                && queued.attempt.cancelCallbacks == 1 && queued.attempt.workerEnteredSeq == 0
                && queued.attempt.modelCalls.get() == 0 && !queued.attempt.published && queued.attempt.stage.isClosed(),
                "Actual queued native task cancelled before worker/model activation; host staging released");
            var rejected = chunks.get(3);
            try {
                dispatcher.updateChunkLater(rejected);
                throw new IllegalStateException("Injected native capture unexpectedly returned");
            } catch (LifetimeChunk.CaptureFailure expected) {
                rejected.attempt.captureFailureCaught = true;
                rejected.attempt.dispatch = "capture_exception";
            }
            context.check("capture_failure", rejected.attempt.captureFailureCaught && rejected.attempt.taskCancelled
                && rejected.attempt.nativeCancelReturned && rejected.attempt.compiledDummy
                && rejected.attempt.cancelCallbacks == 1 && rejected.attempt.cancelRepeatCallbacks == 0
                && rejected.attempt.workerEnteredSeq == 0 && rejected.attempt.modelCalls.get() == 0
                && !rejected.attempt.published && rejected.attempt.stage.isClosed(),
                "Native cache capture threw before enqueue; native finish callback returned and host staging released");
            ownerReleaseSeq = sequence.incrementAndGet();
            release.countDown();
            phase = 1;
        } else if (phase == 1) {
            if (!first.published || !second.published) return false;
            first.uploadedBytes = uploadedBytes(chunks.get(0));
            second.uploadedBytes = uploadedBytes(chunks.get(1));
            context.check("native_publication", first.publicationThread == ownerThread && second.publicationThread == ownerThread
                && first.returnedSeq > 0 && second.returnedSeq > 0
                && first.nativeVertices > 0 && second.nativeVertices > 0
                && first.nativeVertices % 4 == 0 && second.nativeVertices % 4 == 0
                && first.uploadedBytes == first.nativeVertices * 28 && second.uploadedBytes == second.nativeVertices * 28
                && !chunks.get(2).attempt.published && !chunks.get(3).attempt.published,
                "Only two admitted native rebuilds published; native SOLID VBO sizes match actual worker-emitted vertex counts");
            afterHash = planHash();
            if (!beforeHash.equals(afterHash)) throw new IllegalStateException("Shared native mesh input mutated during concurrent use");
            captureAt = context.ticks();
            phase = 2;
        } else if (context.ticks() - captureAt >= 10) {
            context.capture("world");
            complete = true;
            return true;
        }
        return false;
    }

    @Override public void close(CoverageContext context) throws Exception {
        if (closed) return;
        context.requireOwner();
        Throwable problem = null;
        try {
            for (LifetimeChunk chunk : chunks) problem = cleanup(problem, chunk::stopCompileTask);
        } finally { release.countDown(); }
        if (dispatcher != null) problem = cleanup(problem, dispatcher::stopWorkerThreads);
        // Native stopWorkerThreads logs InterruptedException and may return before a join.
        // Verify actual thread termination; fallback interrupts/joins only our private threads.
        for (Thread worker : workers) {
            if (!worker.isAlive()) continue;
            problem = cleanup(problem, worker::interrupt);
            problem = cleanup(problem, () -> worker.join(5_000L));
        }
        if (workers.stream().anyMatch(Thread::isAlive)) {
            problem = append(problem, new IllegalStateException("Native readers remain alive; their staging, VBOs and CPU plans are retained"));
            rethrow(problem);
            return;
        }
        for (LifetimeChunk chunk : chunks) {
            if (chunk.attempt.stage != null) problem = cleanup(problem, chunk.attempt.stage::retireAfterWorkerStop);
            problem = cleanup(problem, chunk::deleteGlResources);
        }
        liveVbos = (int) vbos.stream().filter(GL15::glIsBuffer).count();
        deletedVbos = vbos.size() - liveVbos;
        closed = liveVbos == 0 && staging.live.get() == 0;
        if (!closed) problem = append(problem, new IllegalStateException("Lifetime cleanup remains incomplete and may be retried"));
        if (problem != null) { rethrow(problem); return; }
        if (complete) {
            context.check("workers_stopped", workers.size() == 2 && workers.stream().noneMatch(Thread::isAlive),
                "Both private native workers joined before world/context teardown");
            context.check("buffers_deleted", vbos.size() == 16 && liveVbos == 0,
                "All sixteen private layer VBOs deleted on their context owner");
            context.check("bounded_staging", staging.peak.get() == 3 && staging.created.get() == 4,
                "Four exact 672-byte host staging leases admitted sequentially with peak three live");
            context.check("staging_released", staging.live.get() == 0 && staging.released.get() == 4,
                "All owned primitive staging logically released on success, queue cancellation and capture failure");
        }
    }

    @Override public void afterWorldClosed(CoverageContext context) throws Exception {
        if (retired) return;
        context.requireOwner();
        if (context.minecraft.world != null || !closed) throw new IllegalStateException("Native readers must stop before plan retirement");
        int borrowed = context.minecraft.getTextureMapBlocks().getGlTextureId();
        if (models.plan != null) models.plan.close();
        retired = true;
        boolean atlasAlive = borrowed != 0 && GL11.glIsTexture(borrowed);
        if (!complete) return;
        context.check("plans_retired", models.bakes == 1 && !models.plan.isUsable(models.atlas),
            "The single owned CPU plan retired after real native world and worker shutdown");
        context.check("borrowed_atlas_alive", atlasAlive, "Retiring owned CPU plans preserves Minecraft's borrowed atlas");
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", 1); data.put("group", group()); data.put("ownerThread", ownerThread);
        data.put("workerThreads", workers.stream().map(Thread::threadId).sorted().toList());
        data.put("budget", Map.of("nativeWorkers", 2, "pooledNativeBuilders", 2, "synchronousNativeBuilders", 1,
            "totalNativeBuilders", 3, "stageWords", 168, "stageBytes", 672,
            "maxLiveStages", 3, "maxStageBytes", 2016));
        data.put("staging", Map.of("created", staging.created.get(), "released", staging.released.get(),
            "live", staging.live.get(), "peakLive", staging.peak.get(), "peakBytes", staging.peak.get() * 672));
        data.put("plan", Map.of("bakes", models.bakes, "shared", true, "retired", retired,
            "packedSha256Before", beforeHash, "packedSha256After", afterHash));
        data.put("concurrency", Map.of("bothHeldSeq", bothHeldSeq, "ownerReleaseSeq", ownerReleaseSeq,
            "heldRequests", List.of(1, 2), "heldWorkerThreads", List.of(chunks.get(0).attempt.workerThread, chunks.get(1).attempt.workerThread),
            "heldBuilderIdentities", List.of(1, 2), "sharedPlanIdentity", 1));
        data.put("attempts", chunks.stream().map(chunk -> chunk.attempt.observation()).toList());
        data.put("teardown", Map.of("workerThreadsAlive", workers.stream().filter(Thread::isAlive).count(),
            "createdVbos", vbos.size(), "deletedVbos", deletedVbos, "liveVbos", liveVbos, "borrowedAtlasAlive", atlasAlive));
        data.put("scope", "Current concurrent, queued-cancel and capture-failure cases only; prior R2 cases are not requalified here");
        context.observed("lifecycle", data);
        context.data("lifecycle", data);
    }

    private void rememberBuffers(LifetimeChunk chunk) {
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                chunk.getVertexBufferByLayer(layer.ordinal()).bindBuffer();
                int id = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
                if (id == 0 || vbos.contains(id) || !GL15.glIsBuffer(id)) throw new IllegalStateException("Invalid private VBO identity");
                vbos.add(id);
            }
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private int uploadedBytes(LifetimeChunk chunk) {
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            chunk.getVertexBufferByLayer(BlockRenderLayer.SOLID.ordinal()).bindBuffer();
            int bytes = GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
            if (bytes <= 0 || bytes > 8 * 1024 * 1024) throw new IllegalStateException("Unbounded/empty native SOLID upload");
            return bytes;
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private String planHash() throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        var model = models.plan.borrowModel(models.atlas);
        var quads = new ArrayList<>(model.getQuads(null, null, 0));
        for (EnumFacing face : EnumFacing.values()) quads.addAll(model.getQuads(null, face, 0));
        for (var quad : quads) for (int word : quad.getVertexData()) {
            digest.update((byte) (word >>> 24)); digest.update((byte) (word >>> 16));
            digest.update((byte) (word >>> 8)); digest.update((byte) word);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    @FunctionalInterface private interface Cleanup { void run() throws Exception; }
    private static Throwable cleanup(Throwable first, Cleanup action) {
        try { action.run(); } catch (Throwable problem) { return append(first, problem); }
        return first;
    }
    private static Throwable append(Throwable first, Throwable next) {
        if (first == null) return next;
        if (first != next) first.addSuppressed(next);
        return first;
    }
    private static void rethrow(Throwable problem) throws Exception {
        if (problem instanceof Error error) throw error;
        if (problem instanceof Exception exception) throw exception;
        throw new IllegalStateException("Lifetime cleanup failed", problem);
    }
}
