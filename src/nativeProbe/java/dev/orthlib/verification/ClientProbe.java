package dev.orthlib.verification;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.Version;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Native framebuffer/receipt support. State transitions use synthetic calls, not physical input. */
public abstract class ClientProbe {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Gson JSON_LINE = new Gson();
    protected final Minecraft minecraft = Minecraft.getMinecraft();
    protected final Path output;
    protected final String runId = System.getProperty("orthlib.verify.runId", "");
    protected final String scenario = System.getProperty("orthlib.verify.scenario", "");
    protected final Map<String, Object> checks = new LinkedHashMap<>();
    protected final List<String> screenshots = new ArrayList<>();
    protected final List<String> errors = new ArrayList<>();
    protected int ticks;
    private final long started = System.nanoTime();
    private int readyAt = 30;
    private boolean startedScenario;
    private boolean done;

    protected ClientProbe() throws IOException {
        if (!runId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) {
            throw new IllegalArgumentException("Invalid native run identifier");
        }
        output = Path.of(System.getProperty("orthlib.verify.output", "")).toAbsolutePath().normalize();
        Path runRoot = minecraft.gameDir.toPath().toAbsolutePath().normalize().getParent();
        if (runRoot == null || !runRoot.getFileName().toString().equals(runId)
                || !output.equals(runRoot.resolve("evidence"))) {
            throw new IllegalArgumentException("Evidence must be the fresh isolated client's sibling directory");
        }
        Files.createDirectories(output.resolve("screenshots"));
        if (Files.exists(output.resolve("receipt.json")) || Files.exists(output.resolve("events.jsonl"))) {
            throw new IllegalStateException("Native evidence already exists; choose a fresh run identifier");
        }
        event("installed", Map.of("java", System.getProperty("java.version"),
            "gameDirectory", minecraft.gameDir.getCanonicalPath(), "scenario", scenario));
    }

    @SubscribeEvent
    public final void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done) return;
        ticks++;
        if (minecraft.world != null || minecraft.player != null || minecraft.getConnection() != null) {
            fail(new IllegalStateException("Player world or connection appeared in the main-menu-only probe"));
        } else if (System.nanoTime() - started > 180_000_000_000L) {
            fail(new IllegalStateException("Native probe exceeded its 180-second in-client deadline"));
        }
    }

    @SubscribeEvent
    public final void rendered(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done || ticks < readyAt) return;
        if (!startedScenario && !(minecraft.currentScreen instanceof GuiMainMenu)) return;
        startedScenario = true;
        try {
            advance();
        } catch (Exception | LinkageError failure) {
            fail(failure);
        }
    }

    protected abstract void advance() throws Exception;

    protected void cleanup() throws Exception { }

    protected final void settle() {
        readyAt = ticks + 15;
    }

    protected final void check(String name, boolean passed, String detail) throws IOException {
        if (checks.putIfAbsent(name, Map.of("passed", passed, "detail", detail)) != null) {
            throw new IllegalStateException("Duplicate native assertion: " + name);
        }
        event("check", Map.of("name", name, "passed", passed, "detail", detail));
        if (!passed) throw new IllegalStateException(name + ": " + detail);
    }

    protected final BufferedImage capture(String name) throws IOException {
        if (!name.matches("[a-zA-Z0-9._-]+\\.png")) throw new IllegalArgumentException("Invalid capture name");
        BufferedImage pixels = ScreenShotHelper.createScreenshot(minecraft.displayWidth,
            minecraft.displayHeight, minecraft.getFramebuffer());
        String relative = "screenshots/" + name;
        if (!ImageIO.write(pixels, "png", output.resolve(relative).toFile())) {
            pixels.flush();
            throw new IOException("PNG encoder unavailable");
        }
        screenshots.add(relative);
        event("screenshot", Map.of("path", relative, "width", pixels.getWidth(), "height", pixels.getHeight()));
        return pixels;
    }

    protected final void event(String type, Map<String, ?> values) throws IOException {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("time", Instant.now().toString());
        entry.put("tick", ticks);
        entry.put("type", type);
        entry.putAll(values);
        Files.writeString(output.resolve("events.jsonl"), JSON_LINE.toJson(entry) + "\n", StandardCharsets.UTF_8,
            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    protected final void finish() {
        if (done) return;
        done = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        try {
            cleanup();
        } catch (Exception | LinkageError failure) {
            errors.add("Cleanup: " + failure);
        }
        checks.put("no_world_or_connection", Map.of("passed", minecraft.world == null && minecraft.player == null
            && minecraft.getConnection() == null, "detail", "No world, player or connection at any observed client tick"));
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("schema", 2);
        receipt.put("runId", runId);
        receipt.put("scenario", scenario);
        receipt.put("finishedAtUtc", Instant.now().toString());
        receipt.put("java", System.getProperty("java.version"));
        receipt.put("javaRuntimeVersion", System.getProperty("java.runtime.version"));
        receipt.put("javaVendor", System.getProperty("java.vendor"));
        receipt.put("platform", Map.of("id", System.getProperty("orthlib.verify.targetId", ""),
            "sha256", System.getProperty("orthlib.verify.targetSha256", "")));
        receipt.put("inputFingerprint", System.getProperty("orthlib.verify.inputFingerprint", ""));
        receipt.put("cleanroom", Loader.instance().getIndexedModList().get("cleanroom").getVersion());
        String lwjglRuntimeVersion = Version.getVersion();
        // VersionImpl uses -snapshot when the classloader cannot expose version metadata.
        var lwjglVersion = java.util.regex.Pattern.compile("(3\\.\\d+\\.\\d+)(?:\\+[0-9]+|-snapshot)")
            .matcher(lwjglRuntimeVersion);
        receipt.put("lwjgl", lwjglVersion.matches() ? lwjglVersion.group(1) : lwjglRuntimeVersion);
        Map<String, Object> observed = new LinkedHashMap<>();
        observed.put("lwjglRuntimeVersion", lwjglRuntimeVersion);
        observed.put("pid", ProcessHandle.current().pid());
        observed.put("workingDirectory", minecraft.gameDir.toPath().toAbsolutePath().normalize().toString());
        observed.put("deobfuscatedEnvironment", net.minecraftforge.fml.relauncher.FMLLaunchHandler.isDeobfuscatedEnvironment());
        Map<String, String> sources = new LinkedHashMap<>();
        sources.put("orthlib", source(dev.orthlib.OrthLib.class));
        sources.put("probe", source(NativeProbeMod.class));
        sources.put("minecraftClient", source(Minecraft.class));
        sources.put("cleanroom", source(Loader.class));
        sources.put("lwjgl", source(Version.class));
        Map<String, String> mods = new LinkedHashMap<>();
        for (String id : List.of("orthlib", "orthlib_native_probe", "modularui")) {
            var mod = Loader.instance().getIndexedModList().get(id);
            if (mod != null) mods.put(id, mod.getSource().toPath().toAbsolutePath().normalize().toString());
        }
        if (Loader.isModLoaded("modularui")) {
            try {
                var loader = getClass().getClassLoader();
                sources.put("adapter", source(Class.forName("dev.orthlib.integration.mui.MuiPresentation", false, loader)));
                sources.put("modularui", source(Class.forName("com.cleanroommc.modularui.api.IThemeApi", false, loader)));
            } catch (ClassNotFoundException | LinkageError failure) {
                errors.add("Installed identity: " + failure);
            }
        }
        observed.put("codeSources", sources);
        observed.put("modSources", mods);
        receipt.put("observed", observed);
        receipt.put("modularuiLoaded", Loader.isModLoaded("modularui"));
        receipt.put("checks", checks);
        receipt.put("screenshots", screenshots);
        receipt.put("errors", errors);
        receipt.put("humanVisualAcceptance", false);
        receipt.put("physicalInput", false);
        receipt.put("fullPackQualified", false);
        boolean passed = errors.isEmpty() && checks.values().stream().allMatch(value ->
            value instanceof Map<?, ?> entry && Boolean.TRUE.equals(entry.get("passed")));
        receipt.put("status", passed ? "passed" : "failed");
        try {
            Files.writeString(output.resolve("receipt.json"), JSON.toJson(receipt) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot write native receipt", failure);
        } finally {
            if (Boolean.parseBoolean(System.getProperty("orthlib.verify.exit", "true"))) minecraft.shutdown();
        }
    }

    private static String source(Class<?> type) {
        var codeSource = type.getProtectionDomain().getCodeSource();
        return codeSource == null ? "unavailable" : codeSource.getLocation().toExternalForm();
    }

    private void fail(Throwable failure) {
        errors.add(failure.toString());
        try {
            capture("failure.png").flush();
            event("failure", Map.of("error", failure.toString()));
        } catch (IOException | RuntimeException ignored) {
            errors.add("Failure capture unavailable");
        }
        finish();
    }
}
