package dev.orthlib.verification.chunk;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.init.Blocks;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import javax.imageio.ImageIO;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/** A bounded state machine; no owner-thread wait is used to hold a worker. */
final class ChunkProbeClient {
    private enum Phase { MENU, WORLD, SCENE, BASELINE, SUPERSEDE_HOLD, SUPERSEDE_EDIT,
        SUPERSEDE_PUBLICATION, RELOAD_HOLD, RELOAD_PUBLICATION, WORLD_CAPTURE, RETIRE_HOLD, RETIRED, RETURNED }
    private final Minecraft minecraft = Minecraft.getMinecraft();
    private final AtomicLong generation = new AtomicLong();
    private final List<Integer> bufferIds = new ArrayList<>();
    private ChunkReceipt receipt;
    private Phase phase = Phase.MENU;
    private ChunkRenderDispatcher dispatcher;
    private ObservedRenderChunk chunk;
    private List<Thread> workerThreads = List.of();
    private ObservedRenderChunk.Attempt baseline;
    private ObservedRenderChunk.Attempt superseded;
    private ObservedRenderChunk.Attempt replacement;
    private ObservedRenderChunk.Attempt reloaded;
    private ObservedRenderChunk.Attempt refreshed;
    private ObservedRenderChunk.Attempt retired;
    private Future<?> serverAction;
    private BlockPos origin;
    private BlockPos marker;
    private long started;
    private long phaseStarted;
    private long reloadBefore;
    private int ticks;
    private int capturedAtTick;
    private boolean done;
    private boolean workersStopped;
    private boolean buffersDeleted;

    void install() {
        try {
            receipt = new ChunkReceipt();
            started = phaseStarted = System.nanoTime();
            ((IReloadableResourceManager) minecraft.getResourceManager()).registerReloadListener(ignored -> generation.incrementAndGet());
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Exception failure) { throw new IllegalStateException("Cannot install isolated chunk fixture", failure); }
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END) return;
        ticks++;
        if (System.nanoTime() - started > 300_000_000_000L
                || System.nanoTime() - phaseStarted > 100_000_000_000L) {
            finish(new IllegalStateException("Native chunk fixture deadline in phase " + phase));
        }
    }

    @SubscribeEvent public void render(TickEvent.RenderTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END || ticks < 20) return;
        try {
            if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong fixture owner thread");
            if (chunk != null && chunk.failure.get() != null) throw new IllegalStateException("Native worker failure", chunk.failure.get());
            if (dispatcher != null && !workersStopped) dispatcher.runChunkUploads(System.nanoTime() + 2_000_000L);
            advance();
        } catch (Exception | LinkageError failure) { finish(failure); }
    }

    private void advance() throws Exception {
        switch (phase) {
            case MENU -> {
                if (!(minecraft.currentScreen instanceof GuiMainMenu)) return;
                receipt.platform();
                receipt.observed.put("clientThreadId", Thread.currentThread().threadId());
                if (Runtime.getRuntime().availableProcessors() != 2 || !OpenGlHelper.useVbo()) {
                    throw new IllegalStateException("Fixture requires ActiveProcessorCount=2 and native VBO rendering");
                }
                String name = "orthlib-chunk-" + receipt.runId;
                var directory = receipt.gameDirectory.resolve("saves").resolve(name).normalize();
                if (!directory.startsWith(receipt.gameDirectory.resolve("saves")) || Files.exists(directory)) {
                    throw new IllegalStateException("World must be a fresh isolated save");
                }
                receipt.observed.put("worldDirectory", directory.toString());
                WorldSettings settings = new WorldSettings(472026L, GameType.CREATIVE, false, false, WorldType.FLAT)
                    .setGeneratorOptions("3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;").enableCommands();
                next(Phase.WORLD);
                minecraft.launchIntegratedServer(name, "OrthLib native chunk fixture", settings);
            }
            case WORLD -> {
                if (minecraft.world == null || minecraft.player == null || minecraft.getIntegratedServer() == null
                        || minecraft.currentScreen != null) return;
                receipt.check("chunk_integrated_world", minecraft.isIntegratedServerRunning()
                    && !minecraft.getIntegratedServer().isDedicatedServer(), "Fresh real integrated server is running");
                receipt.check("chunk_real_client_world", minecraft.world.isRemote && minecraft.getConnection() != null,
                    "Actual client world and native network connection, not a synthetic IBlockAccess");
                receipt.observed.put("worldLoaded", true);
                origin = new BlockPos(((int) Math.floor(minecraft.player.posX)) & ~15, 0,
                    ((int) Math.floor(minecraft.player.posZ)) & ~15);
                marker = origin.add(8, 4, 8);
                var server = minecraft.getIntegratedServer();
                var playerId = minecraft.player.getUniqueID();
                serverAction = server.addScheduledTask(() -> {
                    var world = server.getWorld(0);
                    world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
                    world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                    world.setWorldTime(6000);
                    for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                        world.getChunk((origin.getX() >> 4) + x, (origin.getZ() >> 4) + z);
                    }
                    world.setBlockState(marker, Blocks.STONE.getDefaultState(), 3);
                    world.setBlockState(marker.up(), Blocks.GLASS.getDefaultState(), 3);
                    world.setBlockState(marker.east(), Blocks.GLOWSTONE.getDefaultState(), 3);
                    var player = server.getPlayerList().getPlayerByUUID(playerId);
                    if (player == null) throw new IllegalStateException("Fixture player missing from integrated server");
                    player.capabilities.isFlying = true;
                    player.sendPlayerAbilities();
                    player.connection.setPlayerLocation(marker.getX() + .5, 8, marker.getZ() + 6.5, 180, 25);
                });
                next(Phase.SCENE);
            }
            case SCENE -> {
                if (!serverAction.isDone()) return;
                serverAction.get();
                if (minecraft.world.getBlockState(marker).getBlock() != Blocks.STONE
                        || !minecraft.world.isAreaLoaded(origin.add(-1, 0, -1), origin.add(16, 16, 16))) return;
                Set<Thread> before = Thread.getAllStackTraces().keySet();
                dispatcher = new ChunkRenderDispatcher(1);
                workerThreads = Thread.getAllStackTraces().keySet().stream()
                    .filter(thread -> !before.contains(thread) && thread.getName().startsWith("Chunk Batcher ")).toList();
                if (workerThreads.size() != 2) throw new IllegalStateException("Expected two owned native chunk workers");
                chunk = new ObservedRenderChunk(minecraft, generation::get, origin);
                rememberBuffers();
                baseline = request(false);
                next(Phase.BASELINE);
            }
            case BASELINE -> {
                if (!baseline.published) return;
                receipt.check("chunk_capture_owner_thread", baseline.captureThread == Thread.currentThread().threadId(),
                    "Native request captured its real ChunkCache on the owner thread");
                receipt.check("chunk_worker_thread", baseline.workerThread != baseline.captureThread
                    && workerThreads.stream().anyMatch(thread -> thread.threadId() == baseline.workerThread),
                    "Unmodified native rebuild executed on a fixture-owned native ChunkRenderWorker");
                receipt.check("chunk_live_reads", baseline.blockReads.get() > 4096 && baseline.lightReads.get() > 0
                    && baseline.otherReads.get() == 0, "Real native ChunkCache supplied bounded block and lighting reads");
                receipt.check("chunk_lit_layer", !baseline.compiled.isEmpty()
                    && !baseline.compiled.isLayerEmpty(BlockRenderLayer.SOLID), "Native lit solid layer was emitted");
                receipt.check("chunk_upload_owner_thread", baseline.publicationThread == baseline.captureThread,
                    "Native upload future completed and published on the context owner thread");
                inspectUploadedBuffer();
                receipt.observed.put("workerThreadId", baseline.workerThread);
                receipt.observed.put("liveBlockReads", baseline.blockReads.get());
                receipt.observed.put("liveLightReads", baseline.lightReads.get());
                superseded = request(true);
                next(Phase.SUPERSEDE_HOLD);
            }
            case SUPERSEDE_HOLD -> {
                if (!superseded.cpuComplete) return;
                var server = minecraft.getIntegratedServer();
                serverAction = server.addScheduledTask(() -> server.getWorld(0)
                    .setBlockState(marker, Blocks.GOLD_BLOCK.getDefaultState(), 3));
                next(Phase.SUPERSEDE_EDIT);
            }
            case SUPERSEDE_EDIT -> {
                if (!serverAction.isDone()) return;
                serverAction.get();
                if (minecraft.world.getBlockState(marker).getBlock() != Blocks.GOLD_BLOCK) return;
                replacement = request(false); // Native makeCompileTaskChunk cancels the old request.
                superseded.release.countDown();
                next(Phase.SUPERSEDE_PUBLICATION);
            }
            case SUPERSEDE_PUBLICATION -> {
                if (!replacement.published || !superseded.returned) return;
                receipt.check("chunk_superseded_not_published", !superseded.published && chunk.stalePublications == 0,
                    "Actual native cancellation prevented publication of the held, superseded preparation");
                receipt.check("chunk_replacement_published", replacement.id > superseded.id
                    && replacement.publicationRequest == replacement.id && replacement.world == minecraft.world,
                    "Replacement for the reflected server block edit published under its own identity");
                receipt.observed.put("capturedRequestId", superseded.id);
                reloaded = request(true);
                next(Phase.RELOAD_HOLD);
            }
            case RELOAD_HOLD -> {
                if (!reloaded.cpuComplete) return;
                chunk.stopCompileTask(); // Explicit host invalidation before changing atlas resources.
                reloadBefore = generation.get();
                minecraft.refreshResources();
                receipt.check("chunk_reload_generation", generation.get() > reloadBefore,
                    "Actual native resource reload listener advanced the host atlas generation");
                receipt.observed.put("atlasGenerationBefore", reloadBefore);
                receipt.observed.put("atlasGenerationAfter", generation.get());
                refreshed = request(false);
                reloaded.release.countDown();
                next(Phase.RELOAD_PUBLICATION);
            }
            case RELOAD_PUBLICATION -> {
                if (!refreshed.published || !reloaded.returned) return;
                receipt.check("chunk_reload_stale_not_published", !reloaded.published && chunk.stalePublications == 0
                    && refreshed.generation == generation.get() && refreshed.publicationGeneration == generation.get(),
                    "Old atlas preparation did not publish; replacement published with the reloaded generation");
                receipt.observed.put("currentRequestId", refreshed.id);
                receipt.observed.put("publishedRequestId", refreshed.id);
                capturedAtTick = ticks;
                next(Phase.WORLD_CAPTURE);
            }
            case WORLD_CAPTURE -> {
                if (ticks - capturedAtTick < 20) return;
                screenshot("chunk-world.png");
                retired = request(true);
                next(Phase.RETIRE_HOLD);
            }
            case RETIRE_HOLD -> {
                if (!retired.cpuComplete) return;
                chunk.invalidateWorld(); // Native task cancellation precedes the host incarnation change.
                retired.release.countDown();
                minecraft.world.sendQuittingDisconnectingPacket();
                minecraft.loadWorld(null);
                minecraft.displayGuiScreen(new GuiMainMenu());
                next(Phase.RETIRED);
            }
            case RETIRED -> {
                if (!retired.returned) return;
                dispatcher.clearChunkUpdates();
                dispatcher.runChunkUploads(System.nanoTime() + 2_000_000L);
                receipt.check("chunk_world_retired", minecraft.world == null && chunk.retired
                    && chunk.incarnation > retired.incarnation, "Real world detached after explicit host retirement");
                receipt.check("chunk_retired_not_published", !retired.published && chunk.stalePublications == 0,
                    "Held retired-world preparation never published through native completion");
                dispatcher.stopWorkerThreads();
                workersStopped = true;
                receipt.check("chunk_workers_stopped", workerThreads.stream().noneMatch(Thread::isAlive),
                    "All fixture-owned native worker threads joined before context destruction");
                chunk.deleteGlResources();
                buffersDeleted = true;
                int live = (int) bufferIds.stream().filter(GL15::glIsBuffer).count();
                receipt.check("chunk_buffers_deleted", live == 0 && bufferIds.size() == 4,
                    "All four owned native layer buffers deleted on context thread");
                receipt.observed.put("createdVbos", bufferIds.size());
                receipt.observed.put("deletedVbos", bufferIds.size() - live);
                receipt.observed.put("liveVbos", live);
                receipt.observed.put("stalePreparations", 3);
                receipt.observed.put("stalePublications", chunk.stalePublications);
                receipt.observed.put("retiredRequestId", retired.id);
                receipt.observed.put("attempts", chunk.allAttempts().stream().map(ObservedRenderChunk.Attempt::observation).toList());
                capturedAtTick = ticks;
                next(Phase.RETURNED);
            }
            case RETURNED -> {
                if (ticks - capturedAtTick < 20) return;
                receipt.check("chunk_main_menu_return", minecraft.currentScreen instanceof GuiMainMenu
                    && minecraft.world == null && minecraft.player == null && minecraft.getConnection() == null
                    && !minecraft.isIntegratedServerRunning(), "Native world lifecycle returned to a disconnected main menu");
                receipt.observed.put("returnedToMainMenu", true);
                screenshot("chunk-main-menu.png");
                receipt.check("chunk_native_capture", receipt.screenshots.size() == 2,
                    "Retained actual world and returned-main-menu framebuffer captures");
                receipt.check("chunk_no_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR,
                    "No GL error after native upload, resource reload, buffer retirement and captures");
                finish(null);
            }
        }
    }

    private ObservedRenderChunk.Attempt request(boolean hold) {
        if (hold) chunk.holdNext();
        if (!dispatcher.updateChunkLater(chunk)) throw new IllegalStateException("Native request queue rejected fixture work");
        return chunk.latest();
    }

    private void rememberBuffers() {
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                chunk.getVertexBufferByLayer(layer.ordinal()).bindBuffer();
                int id = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
                if (id == 0 || bufferIds.contains(id) || !GL15.glIsBuffer(id)) throw new IllegalStateException("Invalid owned VBO");
                bufferIds.add(id);
            }
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private void inspectUploadedBuffer() {
        int previous = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            chunk.getVertexBufferByLayer(BlockRenderLayer.SOLID.ordinal()).bindBuffer();
            int bytes = GL15.glGetBufferParameteri(GL15.GL_ARRAY_BUFFER, GL15.GL_BUFFER_SIZE);
            int stride = DefaultVertexFormats.BLOCK.getSize();
            boolean valid = stride == 28 && bytes > 0 && bytes <= 8 * 1024 * 1024 && bytes % (stride * 4) == 0;
            int lit = 0;
            if (valid) {
                var data = BufferUtils.createByteBuffer(bytes).order(ByteOrder.nativeOrder());
                GL15.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, 0, data);
                for (int offset = 0; offset < bytes; offset += stride) {
                    for (int component : new int[] { 0, 4, 8, 16, 20 }) valid &= Float.isFinite(data.getFloat(offset + component));
                    int block = Short.toUnsignedInt(data.getShort(offset + 24));
                    int sky = Short.toUnsignedInt(data.getShort(offset + 26));
                    valid &= block <= 240 && sky <= 240 && (data.get(offset + 15) & 255) == 255;
                    if (block > 0 || sky > 0) lit++;
                }
            }
            receipt.check("chunk_uploaded_vbo", valid && lit > 0,
                "Actual uploaded native BLOCK bytes contain finite attributes, opaque colors and packed light");
            receipt.observed.put("uploadedBytes", bytes);
            receipt.observed.put("litVertices", lit);
        } finally { GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, previous); }
    }

    private void screenshot(String name) throws Exception {
        var pixels = ScreenShotHelper.createScreenshot(minecraft.displayWidth, minecraft.displayHeight, minecraft.getFramebuffer());
        try {
            if (!ImageIO.write(pixels, "png", receipt.output.resolve("screenshots").resolve(name).toFile())) {
                throw new IllegalStateException("PNG encoder missing");
            }
            receipt.screenshots.add("screenshots/" + name);
            receipt.observed.put("framebuffer", Map.of("width", pixels.getWidth(), "height", pixels.getHeight()));
        } finally { pixels.flush(); }
    }

    private void next(Phase next) {
        phase = next;
        phaseStarted = System.nanoTime();
        System.out.println("[OrthLib chunk probe] phase=" + next);
    }

    private void finish(Throwable problem) {
        if (done) return;
        done = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        try {
            if (chunk != null) { chunk.stopCompileTask(); chunk.releaseAll(); }
            if (dispatcher != null && !workersStopped) { dispatcher.stopWorkerThreads(); workersStopped = true; }
            if (chunk != null && !buffersDeleted) { chunk.deleteGlResources(); buffersDeleted = true; }
            if (minecraft.world != null) {
                minecraft.world.sendQuittingDisconnectingPacket();
                minecraft.loadWorld(null);
                minecraft.displayGuiScreen(new GuiMainMenu());
            }
        } catch (Exception | LinkageError cleanupFailure) {
            if (problem == null) problem = cleanupFailure;
            else problem.addSuppressed(cleanupFailure);
        }
        try {
            receipt.observed.put("lastPhase", phase.name());
            if (chunk != null) {
                receipt.observed.put("attempts", chunk.allAttempts().stream().map(ObservedRenderChunk.Attempt::observation).toList());
                if (chunk.failure.get() != null) receipt.observed.put("workerFailure", chunk.failure.get().toString());
            }
            receipt.observed.put("ownedWorkerThreadIds", workerThreads.stream().map(Thread::threadId).toList());
            receipt.finish(problem);
        } catch (Exception writeFailure) {
            throw new IllegalStateException("Cannot write chunk receipt", writeFailure);
        } finally {
            if (Boolean.getBoolean("orthlib.platform.exit")) minecraft.shutdown();
        }
    }
}
