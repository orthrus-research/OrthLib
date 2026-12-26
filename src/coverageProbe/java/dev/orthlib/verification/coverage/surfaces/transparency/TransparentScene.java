package dev.orthlib.verification.coverage.surfaces.transparency;

import dev.orthlib.verification.coverage.CoverageContext;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ModelBakeEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Isolated real-world native chunk transparency qualification. The private dispatcher owns
 * only this scene's compiler workers and VBOs. Native workers own sorting and publication;
 * the observer records their decisions without an extra admission or publication filter.
 */
public final class TransparentScene {
    private enum Phase { IDLE, ARRIVE_NORTH, NORTH, ARRIVE_SOUTH, SOUTH, SUPERSEDE_HOLD,
        SUPERSEDE_EDIT, SUPERSEDE_PUBLISHED, RELOAD_HOLD, RELOAD_PUBLISHED, WORLD_CAPTURE, DONE }
    private final TransparentModels models = new TransparentModels();
    private final List<Map<String, Object>> frames = new ArrayList<>();
    private final List<Integer> bufferIds = new ArrayList<>();
    private final Map<String, Object> lifecycle = new LinkedHashMap<>();
    private List<Thread> workers = List.of();
    private ChunkRenderDispatcher dispatcher;
    private SortedRenderChunk chunk;
    private SortedRenderChunk.Attempt north;
    private SortedRenderChunk.Attempt south;
    private SortedRenderChunk.Attempt superseded;
    private SortedRenderChunk.Attempt replacement;
    private SortedRenderChunk.Attempt reloadCancelled;
    private SortedRenderChunk.Attempt reloaded;
    private CompletableFuture<?> serverAction;
    private BlockPos marker;
    private BlockPos chunkOrigin;
    private Phase phase = Phase.IDLE;
    private long owner;
    private long phaseStarted;
    private long generationBeforeReload;
    private int captureTick;
    private boolean closed;
    private boolean worldClosed;

    @SubscribeEvent public void blocks(RegistryEvent.Register<Block> event) { models.blocks(event); }
    @SubscribeEvent public void items(RegistryEvent.Register<Item> event) { models.items(event); }
    @SubscribeEvent public void mappings(ModelRegistryEvent event) { models.mappings(event); }
    @SubscribeEvent public void stitch(TextureStitchEvent.Pre event) { models.stitch(event); }
    @SubscribeEvent public void baked(ModelBakeEvent event) { models.bake(event); }

    /** Runs on the integrated-server owner before other surfaces cases; does not move their camera. */
    public void prepareServer(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        BlockPos position = blockPosition(origin);
        BlockPos chunkAt = chunkPosition(position);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            world.getChunk((chunkAt.getX() >> 4) + x, (chunkAt.getZ() >> 4) + z);
        }
        world.setBlockState(position, models.block.getDefaultState(), 3);
        world.setBlockToAir(position.east(2));
    }

    public void start(CoverageContext context) {
        context.requireOwner();
        if (phase != Phase.IDLE || models.current == null) throw new IllegalStateException("Transparency start unavailable");
        if (Runtime.getRuntime().availableProcessors() != 2 || !OpenGlHelper.useVbo()) {
            throw new IllegalStateException("Transparency requires ActiveProcessorCount=2 and native VBO rendering");
        }
        owner = Thread.currentThread().threadId();
        marker = blockPosition(context.origin);
        chunkOrigin = chunkPosition(marker);
        serverAction = move(context, true);
        next(Phase.ARRIVE_NORTH);
    }

    public boolean frame(CoverageContext context) throws Exception {
        context.requireOwner();
        if (closed) throw new IllegalStateException("Transparency frame after close");
        if (phase == Phase.IDLE) throw new IllegalStateException("Transparency scene has not started");
        if (System.nanoTime() - phaseStarted > 90_000_000_000L) throw new IllegalStateException("Transparency phase deadline: " + phase);
        if (chunk != null && chunk.failure.get() != null) throw new IllegalStateException("Native transparency worker failure", chunk.failure.get());
        if (dispatcher != null) dispatcher.runChunkUploads(System.nanoTime() + 2_000_000L);
        switch (phase) {
            case ARRIVE_NORTH -> {
                if (!arrived(context, true)) return false;
                Set<Thread> before = Thread.getAllStackTraces().keySet();
                dispatcher = new ChunkRenderDispatcher(1);
                workers = Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> !before.contains(thread) && thread.getName().startsWith("Chunk Batcher ")).toList();
                if (workers.size() != 2) throw new IllegalStateException("Expected exactly two owned transparency workers");
                chunk = new SortedRenderChunk(context.minecraft, models.generation::get, chunkOrigin);
                rememberBuffers();
                north = request(false);
                next(Phase.NORTH);
            }
            case NORTH -> {
                if (!north.published) return false;
                context.check("transparency_world_worker", nativeWorker(north) && north.cacheCaptured
                    && north.cacheCaptureThread == owner && north.world == context.minecraft.world
                    && context.minecraft.isIntegratedServerRunning(),
                    "Actual integrated-world cache captured on owner, native rebuild and nonempty publication on worker/context owners");
                Map<String, Object> output = NativeTransparencyImage.record(context, chunk, north, marker, "north", true);
                frames.add(output);
                context.check("transparency_sorted_north", NativeTransparencyImage.sorted(output),
                    "Native rebuild's eight cube/plate quad centroids are far-to-near for the actual north camera");
                context.check("transparency_pixels_north", NativeTransparencyImage.pixels(output, true),
                    "Uploaded native layers produce red-over-blue-over-green, yellow cutout occlusion and unchanged clear exterior");
                serverAction = move(context, false);
                next(Phase.ARRIVE_SOUTH);
            }
            case ARRIVE_SOUTH -> {
                if (!arrived(context, false)) return false;
                if (!dispatcher.updateTransparencyLater(chunk)) throw new IllegalStateException("Native transparency resort declined");
                south = chunk.latest();
                if (south == north) throw new IllegalStateException("No native transparency request admitted");
                next(Phase.SOUTH);
            }
            case SOUTH -> {
                if (!south.published) return false;
                context.check("transparency_resort_worker", nativeWorker(south)
                    && "RESORT_TRANSPARENCY".equals(south.kind) && !south.cacheCaptured
                    && south.compiled == north.compiled && south.compiled == south.compiledAtAdmission,
                    "Shipped native resort reused the actual compiled layer state on an owned worker and uploaded on the context thread");
                Map<String, Object> output = NativeTransparencyImage.record(context, chunk, south, marker, "south", false);
                frames.add(output);
                context.check("transparency_sorted_south", NativeTransparencyImage.sorted(output),
                    "Native resort's eight cube/plate centroids are far-to-near for the opposite actual camera");
                context.check("transparency_sort_reversed", !Arrays.equals((int[]) frames.getFirst().get("cpuWords"),
                    (int[]) output.get("cpuWords")) && north.cameraZ < marker.getZ() && south.cameraZ > marker.getZ() + 1,
                    "Camera reversal changed the native translucent buffer order without rebaking the mesh");
                context.check("transparency_pixels_south", NativeTransparencyImage.pixels(output, false),
                    "Actual resorted VBO produces blue-over-red-over-green with the same opaque/cutout depth behavior");
                superseded = request(true);
                next(Phase.SUPERSEDE_HOLD);
            }
            case SUPERSEDE_HOLD -> {
                if (!superseded.cpuComplete) return false;
                serverAction = context.server((world, player) -> world.setBlockState(marker.east(2), Blocks.STONE.getDefaultState(), 3));
                next(Phase.SUPERSEDE_EDIT);
            }
            case SUPERSEDE_EDIT -> {
                if (!serverAction.isDone()) return false;
                serverAction.get();
                if (context.minecraft.world.getBlockState(marker.east(2)).getBlock() != Blocks.STONE) return false;
                replacement = request(false);
                superseded.release.countDown();
                next(Phase.SUPERSEDE_PUBLISHED);
            }
            case SUPERSEDE_PUBLISHED -> {
                if (!replacement.published || !superseded.returned) return false;
                context.check("transparency_supersession", superseded.held && superseded.cpuComplete && !superseded.published
                    && replacement.id == superseded.id + 1 && replacement.generation == superseded.generation
                    && nativeWorker(replacement) && chunk.stalePublications == 0,
                    "Real server edit superseded completed held native work; native task cancellation prevented its publication");
                reloadCancelled = request(true);
                next(Phase.RELOAD_HOLD);
            }
            case RELOAD_HOLD -> {
                if (!reloadCancelled.cpuComplete) return false;
                generationBeforeReload = models.generation.get();
                chunk.stopCompileTask();
                context.minecraft.refreshResources();
                if (models.generation.get() != generationBeforeReload + 1) throw new IllegalStateException("Expected exactly one native model reload");
                reloaded = request(false);
                reloadCancelled.release.countDown();
                next(Phase.RELOAD_PUBLISHED);
            }
            case RELOAD_PUBLISHED -> {
                if (!reloaded.published || !reloadCancelled.returned) return false;
                context.check("transparency_reload", reloadCancelled.held && reloadCancelled.cpuComplete && !reloadCancelled.published
                    && reloaded.generation == reloadCancelled.generation + 1 && nativeWorker(reloaded)
                    && models.generations.stream().allMatch(plans -> plans.plans().stream().allMatch(plan -> plan.isUsable(plans.atlas())))
                    && chunk.stalePublications == 0,
                    "Actual resource reload cancelled old work before atlas replacement; new generation published while old CPU plans remain retained");
                Map<String, Object> output = NativeTransparencyImage.record(context, chunk, reloaded, marker, "reload", false);
                frames.add(output);
                context.check("transparency_pixels_reload", NativeTransparencyImage.pixels(output, false)
                    && NativeTransparencyImage.sorted(output), "Reloaded native sorted output preserves the opposite-view blend and depth oracle");
                context.check("transparency_gpu_matches_cpu", frames.stream().allMatch(frame -> Boolean.TRUE.equals(frame.get("cpuGpuEqual"))),
                    "All three actual uploaded translucent VBOs match the corresponding native CompiledChunk state word-for-word");
                context.check("transparency_fractional_alpha", frames.stream().allMatch(NativeTransparencyImage::colors),
                    "Every native cube/plate vertex preserves exact material RGB and 128/255 alpha in final BLOCK output");
                context.check("transparency_layer_composition", !chunk.getCompiledChunk().isLayerEmpty(BlockRenderLayer.SOLID)
                    && !chunk.getCompiledChunk().isLayerEmpty(BlockRenderLayer.CUTOUT)
                    && !chunk.getCompiledChunk().isLayerEmpty(BlockRenderLayer.TRANSLUCENT)
                    && NativeTransparencyImage.gpuWords(chunk, BlockRenderLayer.CUTOUT).length == 56
                    && frames.stream().allMatch(frame -> NativeTransparencyImage.pixels(frame, frame.get("id").equals("north"))),
                    "Three native layers coexist; yellow cutout occludes fractional geometry and green opaque backing contributes to center blend");
                context.check("transparency_state_restored", frames.stream().allMatch(frame -> Boolean.TRUE.equals(frame.get("stateRestored"))
                    && Boolean.TRUE.equals(frame.get("framebufferDeleted")) && Boolean.TRUE.equals(frame.get("framebufferDepthDeleted"))
                    && ((Number) frame.get("glError")).intValue() == 0),
                    "Each native VBO capture restores GL, matrix, client-array, binding and face state, then deletes only its FBO attachments");
                captureTick = context.ticks();
                next(Phase.WORLD_CAPTURE);
            }
            case WORLD_CAPTURE -> {
                if (context.ticks() - captureTick < 20) return false;
                context.capture("transparency_world");
                next(Phase.DONE);
            }
            case DONE -> { return true; }
            case IDLE -> throw new IllegalStateException("Unstarted transparency scene");
        }
        return phase == Phase.DONE;
    }

    public void close(CoverageContext context) {
        context.requireOwner();
        if (closed) return;
        RuntimeException failure = null;
        boolean interrupted = Thread.interrupted();
        try {
            try { if (chunk != null) chunk.retire(); }
            catch (RuntimeException problem) { failure = cleanupFailure(failure, problem); }
            // Retirement can fail before releasing a held CPU task. Independently release
            // every fixture latch before asking the native dispatcher to stop its workers.
            try { if (chunk != null) chunk.releaseAll(); }
            catch (RuntimeException problem) { failure = cleanupFailure(failure, problem); }
            try { if (dispatcher != null) dispatcher.clearChunkUpdates(); }
            catch (RuntimeException problem) { failure = cleanupFailure(failure, problem); }
            try { if (dispatcher != null) dispatcher.stopWorkerThreads(); }
            catch (RuntimeException problem) { failure = cleanupFailure(failure, problem); }
            // The shipped stop method catches interruption and can return before a join.
            // Bound the follow-up and require observed termination before deleting resources.
            long deadline = System.nanoTime() + 2_000_000_000L;
            for (Thread worker : workers) {
                while (worker.isAlive() && System.nanoTime() < deadline) {
                    try { worker.join(Math.max(1L, (deadline - System.nanoTime()) / 1_000_000L)); }
                    catch (InterruptedException problem) { interrupted = true; }
                }
            }
            if (workers.stream().anyMatch(Thread::isAlive)) {
                failure = cleanupFailure(failure, new IllegalStateException("Native transparency workers remain alive; VBOs and plans retained"));
            } else {
                try { if (chunk != null) chunk.deleteGlResources(); }
                catch (RuntimeException problem) { failure = cleanupFailure(failure, problem); }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
        if (failure != null) throw failure;
        boolean workersStopped = workers.size() == 2 && workers.stream().noneMatch(Thread::isAlive);
        boolean buffersDeleted = bufferIds.size() == BlockRenderLayer.values().length
            && bufferIds.stream().noneMatch(GL15::glIsBuffer);
        lifecycle.put("workers", workers.stream().map(thread -> Map.of("id", thread.threadId(), "name", thread.getName(),
            "aliveAfterClose", thread.isAlive())).toList());
        lifecycle.put("buffers", bufferIds.stream().map(id -> Map.of("id", id, "aliveAfterClose", GL15.glIsBuffer(id))).toList());
        lifecycle.put("workersStopped", workersStopped);
        lifecycle.put("buffersDeleted", buffersDeleted);
        lifecycle.put("retired", chunk != null && chunk.retired);
        lifecycle.put("retirementIncarnation", chunk == null ? 0 : chunk.incarnation);
        lifecycle.put("stalePublications", chunk == null ? -1 : chunk.stalePublications);
        if (bufferIds.stream().anyMatch(GL15::glIsBuffer)) throw new IllegalStateException("Native transparency VBO deletion incomplete");
        closed = true;
        // The parent can fail before this scene starts. Cleanup must preserve that failure,
        // without manufacturing missing-resource assertions or a success-shaped partial receipt.
        if (phase == Phase.DONE) {
            context.check("transparency_workers_closed", workersStopped && chunk != null && chunk.failure.get() == null,
                "Only the two fixture-owned native chunk workers were stopped and joined after releasing every bounded hold");
            context.check("transparency_vbos_deleted", buffersDeleted, "All four fixture-owned native layer VBO names were deleted");
        }
    }

    /** The scenario host invokes this only after stopping all world renderer workers. */
    public void afterWorldClosed(CoverageContext context) throws Exception {
        context.requireOwner();
        if (worldClosed) return;
        if (!closed || workers.stream().anyMatch(Thread::isAlive) || context.minecraft.world != null) {
            throw new IllegalStateException("Plan retirement requires completed private-worker and native world teardown");
        }
        int atlasBefore = context.minecraft.getTextureMapBlocks().getGlTextureId();
        var plans = new ArrayList<Map<String, Object>>();
        int generation = 0;
        for (TransparentModels.Plans set : models.generations) {
            generation++;
            int index = 0;
            for (var plan : set.plans()) {
                var row = new LinkedHashMap<String, Object>();
                row.put("generation", generation);
                row.put("kind", List.of("SOLID", "CUTOUT", "TRANSLUCENT").get(index++));
                row.put("identity", System.identityHashCode(plan));
                row.put("usableBeforeClose", plan.isUsable(set.atlas()));
                plans.add(row);
            }
        }
        models.closeAfterWorld();
        worldClosed = true;
        int index = 0;
        for (TransparentModels.Plans set : models.generations) for (var plan : set.plans()) {
            plans.get(index++).put("usableAfterClose", plan.isUsable(set.atlas()));
        }
        int atlasAfter = context.minecraft.getTextureMapBlocks().getGlTextureId();
        boolean atlasRetained = atlasBefore > 0 && atlasBefore == atlasAfter && GL11.glIsTexture(atlasAfter);
        lifecycle.put("plans", plans);
        lifecycle.put("plansCreated", models.created);
        lifecycle.put("plansClosed", models.closed);
        lifecycle.put("worldAbsentAtPlanRetirement", context.minecraft.world == null);
        lifecycle.put("atlasTextureBeforeClose", atlasBefore);
        lifecycle.put("atlasTextureAfterClose", atlasAfter);
        lifecycle.put("atlasRetained", atlasRetained);
        if (phase != Phase.DONE) return;
        context.check("transparency_plans_retired", models.created == models.closed && models.allClosed()
            && plans.stream().allMatch(plan -> Boolean.TRUE.equals(plan.get("usableBeforeClose"))
                && Boolean.FALSE.equals(plan.get("usableAfterClose"))),
            "Every retained mesh plan generation retired only after global native world workers stopped");
        context.check("transparency_atlas_borrowed", atlasRetained, "Closing fixture mesh plans preserved the live Minecraft-owned atlas texture");
        var data = new LinkedHashMap<String, Object>();
        data.put("schema", "orthlib.coverage.transparency/1");
        data.put("ownerThread", owner);
        data.put("chunkOrigin", NativeTransparencyImage.position(chunkOrigin));
        data.put("blockPosition", NativeTransparencyImage.position(marker));
        data.put("generationBeforeReload", generationBeforeReload);
        data.put("generationAfterReload", models.generation.get());
        data.put("frames", frames);
        data.put("attempts", chunk.attempts().stream().map(SortedRenderChunk.Attempt::observation).toList());
        data.put("publications", chunk.publications.stream().map(attempt -> attempt.id).toList());
        data.put("lifecycle", lifecycle);
        data.put("worldCapture", "screenshots/surfaces-transparency_world.png");
        data.put("scope", "Private native world chunk rebuild/resort/VBO composition; item draw policy is qualified by the separate item scenario");
        context.data("transparency", data);
    }

    private boolean nativeWorker(SortedRenderChunk.Attempt attempt) {
        return attempt.captureThread == owner && attempt.workerThread != owner && attempt.publicationThread == owner
            && workers.stream().anyMatch(thread -> thread.threadId() == attempt.workerThread)
            && attempt.publicationRequest == attempt.id && attempt.publicationGeneration == attempt.generation
            && attempt.publicationWorldMatches;
    }

    private SortedRenderChunk.Attempt request(boolean hold) {
        if (hold) chunk.holdNext();
        if (!dispatcher.updateChunkLater(chunk)) throw new IllegalStateException("Native transparency rebuild declined");
        return chunk.latest();
    }

    private CompletableFuture<Void> move(CoverageContext context, boolean northSide) {
        return context.server((world, player) -> {
            player.capabilities.isFlying = true;
            player.sendPlayerAbilities();
            player.connection.setPlayerLocation(marker.getX() + .5, marker.getY() + .5 - player.getEyeHeight(),
                marker.getZ() + (northSide ? -4 : 5), northSide ? 0 : 180, 0);
            return null;
        });
    }

    private boolean arrived(CoverageContext context, boolean northSide) throws Exception {
        if (!serverAction.isDone()) return false;
        serverAction.get();
        var minecraft = context.minecraft;
        double targetZ = marker.getZ() + (northSide ? -4 : 5);
        return minecraft.player != null && Math.abs(minecraft.player.posZ - targetZ) < .01
            && Math.abs(minecraft.player.posX - marker.getX() - .5) < .01
            && Math.abs(minecraft.player.posY + minecraft.player.getEyeHeight() - marker.getY() - .5) < .01
            && minecraft.world.getBlockState(marker).getBlock() == models.block
            && minecraft.world.isAreaLoaded(chunkOrigin.add(-1, 0, -1), chunkOrigin.add(16, 16, 16));
    }

    private void rememberBuffers() {
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                chunk.getVertexBufferByLayer(layer.ordinal()).bindBuffer();
                int id = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
                if (id <= 0 || bufferIds.contains(id)) throw new IllegalStateException("Native VBO identity is unavailable");
                bufferIds.add(id);
            }
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private void next(Phase value) { phase = value; phaseStarted = System.nanoTime(); }
    private static RuntimeException cleanupFailure(RuntimeException previous, RuntimeException problem) {
        if (previous == null) return problem;
        previous.addSuppressed(problem);
        return previous;
    }
    private static BlockPos blockPosition(BlockPos origin) { return origin.add(72, 5, 8); }
    private static BlockPos chunkPosition(BlockPos block) { return new BlockPos(block.getX() & ~15, block.getY() & ~15, block.getZ() & ~15); }
}
