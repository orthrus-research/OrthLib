package dev.orthlib.verification.platform;

import dev.orthlib.client.presentation.MinecraftImages;
import dev.orthlib.client.presentation.ResourceFailures;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.Version;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

/** Main-menu fixture using the loader's existing context and resource manager. */
public final class PlatformProbeClient extends PlatformProbeCommon {
    private final Minecraft minecraft = Minecraft.getMinecraft();
    private PlatformReceipt receipt;
    private long started;
    private int ticks;
    private boolean done;

    @Override
    public void install() {
        try {
            receipt = new PlatformReceipt("client");
            started = System.nanoTime();
            MinecraftForge.EVENT_BUS.register(this);
        } catch (Exception failure) {
            throw new IllegalStateException("Cannot install isolated client platform probe", failure);
        }
    }

    @Override
    public void serverStarted() {
        if (receipt != null && !done) finish(new IllegalStateException("Client platform probe must not start a world"));
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END) return;
        ticks++;
        if (minecraft.world != null || minecraft.player != null || minecraft.getConnection() != null) {
            finish(new IllegalStateException("Client platform probe observed a player world or connection"));
        } else if (System.nanoTime() - started > 180_000_000_000L) {
            finish(new IllegalStateException("Client platform probe exceeded its main-menu deadline"));
        }
    }

    @SubscribeEvent
    public void rendered(TickEvent.RenderTickEvent event) {
        if (done || event.phase != TickEvent.Phase.END || ticks < 20 || !(minecraft.currentScreen instanceof GuiMainMenu)) return;
        try {
            Runnable requireThread = () -> {
                if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong client thread");
            };
            receipt.commonChecks(requireThread);
            receipt.check("main_menu_only", minecraft.world == null && minecraft.player == null && minecraft.getConnection() == null,
                "No world, player or connection was observed during the main-menu fixture");
            receipt.check("client_thread", minecraft.isCallingFromMinecraftThread(), "Probe executes on the owning client thread");
            receipt.lwjgl(Version.getVersion());
            var capabilities = GL.getCapabilities();
            receipt.check("gl_context_current", capabilities != null && GL11.glGetString(GL11.GL_VERSION) != null,
                "The loader's current GL context is usable");
            Map<String, Object> graphics = new LinkedHashMap<>();
            graphics.put("vendor", GL11.glGetString(GL11.GL_VENDOR));
            graphics.put("renderer", GL11.glGetString(GL11.GL_RENDERER));
            graphics.put("version", GL11.glGetString(GL11.GL_VERSION));
            graphics.put("OpenGL20", capabilities.OpenGL20);
            graphics.put("OpenGL30", capabilities.OpenGL30);
            graphics.put("OpenGL32", capabilities.OpenGL32);
            graphics.put("OpenGL40", capabilities.OpenGL40);
            graphics.put("OpenGL43", capabilities.OpenGL43);
            graphics.put("OpenGL45", capabilities.OpenGL45);
            graphics.put("profileMask", capabilities.OpenGL32 ? GL11.glGetInteger(GL32.GL_CONTEXT_PROFILE_MASK) : null);
            graphics.put("contextFlags", capabilities.OpenGL30 ? GL11.glGetInteger(GL30.GL_CONTEXT_FLAGS) : null);
            receipt.observed.put("graphics", graphics);
            receipt.codeSources.put("minecraftClient", PlatformReceipt.source(Minecraft.class));
            receipt.codeSources.put("lwjgl", PlatformReceipt.source(Version.class));

            var failures = new ResourceFailures(ignored -> { });
            var images = new MinecraftImages(minecraft::getResourceManager, requireThread, failures);
            var resource = new ResourceLocation(PlatformProbeMod.MOD_ID, "textures/probe.png");
            receipt.check("root_png_valid", images.valid(resource, 2, 2, "probe", "probe"),
                "Production root image backend validates the fixture PNG through the native resource manager");
            receipt.check("root_png_dimension_rejection", !images.valid(resource, 3, 2, "probe", "probe")
                    && failures.recent().size() == 1 && failures.recent().getFirst().kind() == ResourceFailures.Kind.DIMENSIONS,
                "Production root backend rejects a mismatched size with bounded typed diagnostics");
            images.prepareInvalidation();
            images.invalidate();
            receipt.check("root_image_cache_invalidation", images.cachedImages() == 0,
                "Root backend invalidates its own validation cache without owning native textures");
            Files.createDirectories(receipt.output.resolve("screenshots"));
            runExtensions();
            var pixels = ScreenShotHelper.createScreenshot(minecraft.displayWidth, minecraft.displayHeight, minecraft.getFramebuffer());
            try {
                if (!ImageIO.write(pixels, "png", receipt.output.resolve("screenshots/main-menu.png").toFile())) {
                    throw new IllegalStateException("PNG encoder unavailable");
                }
                receipt.screenshots.add("screenshots/main-menu.png");
                receipt.observed.put("framebuffer", Map.of("width", pixels.getWidth(), "height", pixels.getHeight()));
            } finally {
                pixels.flush();
            }
            finish(null);
        } catch (Exception | LinkageError failure) {
            finish(failure);
        }
    }

    private void runExtensions() throws Exception {
        List<String> names = new ArrayList<>();
        var extensions = ServiceLoader.load(PlatformClientExtension.class, getClass().getClassLoader()).stream().toList();
        if (extensions.size() > 8) throw new IllegalStateException("Excessive fixture extensions");
        for (var provider : extensions) {
            var extension = provider.get();
            String name = extension.name();
            if (!name.matches("[a-z][a-z0-9_]{0,31}") || names.contains(name)) {
                throw new IllegalStateException("Invalid or duplicate fixture extension");
            }
            names.add(name);
            Map<String, Object> observations = new LinkedHashMap<>();
            receipt.observed.put("extension_" + name, observations);
            extension.run(minecraft, new PlatformClientExtension.CheckSink() {
                @Override public void check(String id, boolean passed, String detail) {
                    if (!id.startsWith(name + "_")) throw new IllegalArgumentException("Unscoped extension assertion");
                    receipt.check(id, passed, detail);
                }
                @Override public void observed(String key, Object value) {
                    if (observations.size() >= 64 || !key.matches("[A-Za-z][A-Za-z0-9_]{0,63}")
                            || observations.putIfAbsent(key, value) != null) {
                        throw new IllegalArgumentException("Invalid or excessive extension observation");
                    }
                }
                @Override public void screenshot(String relativePath) {
                    if (!relativePath.matches("screenshots/[A-Za-z0-9._-]+\\.png")
                            || receipt.screenshots.size() >= 16 || receipt.screenshots.contains(relativePath)
                            || !Files.isRegularFile(receipt.output.resolve(relativePath))) {
                        throw new IllegalArgumentException("Invalid extension screenshot");
                    }
                    receipt.screenshots.add(relativePath);
                }
            }, receipt.output);
        }
        receipt.observed.put("extensions", List.copyOf(names));
        String expected = System.getProperty("orthlib.platform.extensions", "");
        if (!String.join(",", names).equals(expected)) throw new IllegalStateException("Fixture extension inventory differs");
    }

    private void finish(Throwable failure) {
        if (done) return;
        done = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (failure != null) receipt.failure(failure);
        try {
            receipt.finish();
        } catch (Exception problem) {
            throw new IllegalStateException("Cannot write client platform receipt", problem);
        } finally {
            if (PlatformReceipt.exitRequested()) minecraft.shutdown();
        }
    }
}
