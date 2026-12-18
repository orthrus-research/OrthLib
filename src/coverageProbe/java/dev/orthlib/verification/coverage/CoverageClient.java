package dev.orthlib.verification.coverage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.opengl.GL11;

import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;

/** Common isolated-world lifecycle; scene modules own their declared native evidence. */
final class CoverageClient {
    private enum Phase { MENU, WORLD, PREPARED, SCENE, PAUSING, STOPPING, DRAINING, RETURNED }
    private final Minecraft minecraft = Minecraft.getMinecraft();
    private final CoverageScenario scenario;
    private CoverageReceipt receipt;
    private CoverageContext context;
    private Phase phase = Phase.MENU;
    private Future<?> preparation;
    private Future<Long> shutdown;
    private IntegratedServer stoppingServer;
    private NetworkManager drainingConnection;
    private CompletableFuture<Long> clientDrained;
    private int closedChannelFrame;
    private long started;
    private int ticks;
    private int returnedAt;
    private boolean done;
    private boolean sceneClosed;
    private boolean modelsRetired;

    CoverageClient(CoverageScenario scenario) { this.scenario = scenario; }

    void install() {
        try {
            receipt = new CoverageReceipt();
            receipt.observed.put("group", scenario.group());
            var observations = new LinkedHashMap<String, Object>();
            receipt.observed.put("scenario", observations);
            context = new CoverageContext(minecraft, new BlockPos(0, 4, 0), scenario.group(), receipt.output, new CoverageContext.Sink() {
                @Override public void check(String id, boolean passed, String detail) { receipt.check(id, passed, detail); }
                @Override public void observed(String key, Object value) {
                    if (observations.size() >= 256 || observations.containsKey(key)) {
                        throw new IllegalStateException("Duplicate/excessive scene observation: " + key);
                    }
                    observations.put(key, value);
                }
                @Override public void screenshot(String relative) {
                    if (receipt.screenshots.size() >= 256 || receipt.screenshots.contains(relative)) {
                        throw new IllegalStateException("Duplicate/excessive capture");
                    }
                    receipt.screenshots.add(relative);
                }
                @Override public void artifact(String relative) {
                    if (receipt.artifacts.size() >= 64 || receipt.artifacts.contains(relative)) {
                        throw new IllegalStateException("Duplicate/excessive data artifact");
                    }
                    receipt.artifacts.add(relative);
                }
            });
            started = System.nanoTime();
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Exception failure) { throw new IllegalStateException("Cannot install coverage fixture", failure); }
    }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END) return;
        ticks++;
        context.tick();
        if (System.nanoTime() - started > 600_000_000_000L) finish(new IllegalStateException("Coverage deadline: " + phase));
    }

    @SubscribeEvent public void frame(TickEvent.RenderTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END || ticks < 20) return;
        context.frameRendered();
        try {
            context.requireOwner();
            advance();
        } catch (Exception | LinkageError failure) { finish(failure); }
    }

    private void advance() throws Exception {
        switch (phase) {
            case MENU -> {
                if (!(minecraft.currentScreen instanceof GuiMainMenu)) return;
                receipt.platform();
                receipt.observed.put("clientThreadId", Thread.currentThread().threadId());
                String worldName = "orthlib-coverage-" + receipt.runId;
                var directory = receipt.gameDirectory.resolve("saves").resolve(worldName).normalize();
                if (!directory.startsWith(receipt.gameDirectory.resolve("saves")) || Files.exists(directory)) {
                    throw new IllegalStateException("Coverage must create a fresh isolated world");
                }
                receipt.observed.put("worldDirectory", directory.toString());
                next(Phase.WORLD);
                minecraft.launchIntegratedServer(worldName, "OrthLib native coverage " + scenario.group(),
                    new WorldSettings(472026L, GameType.CREATIVE, false, false, WorldType.FLAT)
                        .setGeneratorOptions("3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;").enableCommands());
            }
            case WORLD -> {
                if (minecraft.world == null || minecraft.player == null || minecraft.getIntegratedServer() == null
                        || minecraft.currentScreen != null) return;
                receipt.check("coverage_integrated_world", minecraft.isIntegratedServerRunning()
                    && !minecraft.getIntegratedServer().isDedicatedServer(), "Actual fresh integrated server");
                receipt.check("coverage_real_client_world", minecraft.world.isRemote && minecraft.getConnection() != null,
                    "Actual connected client world");
                receipt.observed.put("worldLoaded", true);
                preparation = context.server((world, player) -> {
                    world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
                    world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                    world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
                    world.setWorldTime(6000);
                    world.getWorldInfo().setRaining(false);
                    world.getWorldInfo().setThundering(false);
                    for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) world.getChunk(x, z);
                    player.capabilities.isFlying = true;
                    player.sendPlayerAbilities();
                    player.connection.setPlayerLocation(.5, 9, -10.5, 0, 25);
                    scenario.prepareServer(world, player, context.origin);
                    return null;
                });
                next(Phase.PREPARED);
            }
            case PREPARED -> {
                if (!preparation.isDone()) return;
                preparation.get();
                if (!minecraft.world.isAreaLoaded(context.origin.add(-16, 0, -16), context.origin.add(16, 16, 16))
                        || !scenario.clientReady(context)) return;
                scenario.start(context);
                next(Phase.SCENE);
            }
            case SCENE -> {
                if (!scenario.frame(context)) return;
                receipt.check("coverage_scene_completed", true, "Selected scene completed its registered state machine");
                scenario.close(context);
                sceneClosed = true;
                stoppingServer = minecraft.getIntegratedServer();
                drainingConnection = minecraft.getConnection().getNetworkManager();
                // Keep queued packet callbacks attached to their live world during shutdown.
                // Pausing prevents updateController from automatically releasing it on disconnect.
                minecraft.displayGuiScreen(new GuiIngameMenu());
                next(Phase.PAUSING);
            }
            case PAUSING -> {
                if (!minecraft.isGamePaused()) return;
                shutdown = context.server((world, player) -> {
                    // Run the native player cleanup on its owner before stopping that owner.
                    world.getMinecraftServer().initiateShutdown();
                    return Thread.currentThread().threadId();
                });
                next(Phase.STOPPING);
            }
            case STOPPING -> {
                if (!shutdown.isDone()) return;
                shutdown.get();
                if (!stoppingServer.isServerStopped()) return;
                if (minecraft.world != null) minecraft.world.sendQuittingDisconnectingPacket();
                closedChannelFrame = context.frames();
                clientDrained = new CompletableFuture<>();
                drainingConnection.channel().eventLoop().execute(() ->
                    minecraft.addScheduledTask((Runnable) () -> clientDrained.complete(Thread.currentThread().threadId())));
                next(Phase.DRAINING);
            }
            case DRAINING -> {
                if (!clientDrained.isDone() || context.frames() <= closedChannelFrame) return;
                // The marker crosses the closed channel's event loop and then the client queue.
                // All packet work ahead of it has run while the paused WorldClient remains valid.
                if (minecraft.world != null) minecraft.loadWorld(null);
                receipt.observed.put("shutdown", Map.of("serverThreadId", shutdown.get(),
                    "serverStoppedBeforeWorldRelease", stoppingServer.isServerStopped(),
                    "clientDrainThreadId", clientDrained.get(), "channelOpenAfterDrain", drainingConnection.isChannelOpen(),
                    "channelClosedAtFrame", closedChannelFrame, "worldReleasedAtFrame", context.frames()));
                modelsRetired = true;
                scenario.afterWorldClosed(context);
                minecraft.displayGuiScreen(new GuiMainMenu());
                receipt.check("coverage_world_retired", minecraft.world == null && minecraft.getConnection() == null,
                    "Native world teardown completed before final capture");
                receipt.observed.put("worldRetired", true);
                returnedAt = ticks;
                next(Phase.RETURNED);
            }
            case RETURNED -> {
                if (ticks - returnedAt < 20) return;
                receipt.check("coverage_main_menu_return", minecraft.currentScreen instanceof GuiMainMenu
                    && minecraft.world == null && minecraft.player == null && minecraft.getConnection() == null
                    && !minecraft.isIntegratedServerRunning(), "Disconnected main menu after native server/world shutdown");
                receipt.observed.put("returnedToMainMenu", true);
                var pixels = context.image();
                try {
                    if (!javax.imageio.ImageIO.write(pixels, "png", receipt.output.resolve("screenshots/main-menu.png").toFile())) {
                        throw new IllegalStateException("PNG encoder unavailable");
                    }
                    receipt.screenshots.add("screenshots/main-menu.png");
                    receipt.observed.put("framebuffer", Map.of("width", pixels.getWidth(), "height", pixels.getHeight()));
                } finally { pixels.flush(); }
                receipt.check("coverage_native_capture", receipt.screenshots.size() >= 2,
                    "Selected native scene output and returned main-menu pixels retained");
                receipt.check("coverage_no_gl_error", GL11.glGetError() == GL11.GL_NO_ERROR,
                    "No GL error after native scene output and cleanup");
                finish(null);
            }
        }
    }

    private void next(Phase next) {
        phase = next;
        System.out.println("[OrthLib coverage probe] group=" + scenario.group() + " phase=" + next);
    }

    private void finish(Throwable problem) {
        if (done) return;
        done = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (!sceneClosed) {
            try {
                scenario.close(context);
                sceneClosed = true;
            }
            catch (Exception | LinkageError cleanup) { problem = append(problem, cleanup); }
        }
        try {
            if (minecraft.world != null) {
                minecraft.loadWorld(null);
                minecraft.displayGuiScreen(new GuiMainMenu());
            }
        } catch (Exception | LinkageError cleanup) { problem = append(problem, cleanup); }
        // A failed private-reader shutdown must never be followed by CPU plan retirement.
        if (!modelsRetired && sceneClosed && minecraft.world == null) {
            modelsRetired = true;
            try { scenario.afterWorldClosed(context); }
            catch (Exception | LinkageError cleanup) { problem = append(problem, cleanup); }
        }
        try {
            receipt.observed.put("lastPhase", phase.name());
            receipt.observed.put("renderedFrames", context.frames());
            receipt.observed.put("clientTicks", context.ticks());
            receipt.finish(problem);
        } catch (Exception writeFailure) { throw new IllegalStateException("Cannot write coverage receipt", writeFailure); }
        finally { if (Boolean.getBoolean("orthlib.platform.exit")) minecraft.shutdown(); }
    }

    private static Throwable append(Throwable original, Throwable extra) {
        if (original == null) return extra;
        original.addSuppressed(extra);
        return original;
    }
}
