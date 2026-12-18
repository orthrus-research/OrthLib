package dev.orthlib.verification.coverage;

import com.google.gson.GsonBuilder;
import dev.orthlib.OrthLib;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import org.lwjgl.Version;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Local fixture receipt, using the same identity envelope as the platform probe. */
final class CoverageReceipt {
    final String runId = required("runId");
    final Path output;
    final Path gameDirectory;
    final Map<String, Object> observed = new LinkedHashMap<>();
    final Map<String, Object> checks = new LinkedHashMap<>();
    final List<String> screenshots = new ArrayList<>();
    final List<String> errors = new ArrayList<>();
    final List<String> artifacts = new ArrayList<>();
    private final String targetId = required("targetId");
    private final String targetHash = required("targetSha256");
    private final String inputHash = required("inputFingerprint");
    private String lwjgl;
    private boolean written;

    CoverageReceipt() throws Exception {
        if (!required("scenario").equals("client") || !runId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")
                || !targetId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
                || !targetHash.matches("[a-f0-9]{64}") || !inputHash.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("Invalid isolated coverage identity");
        }
        Path runRoot = Path.of(required("runRoot")).toRealPath();
        gameDirectory = Path.of(System.getProperty("user.dir")).toRealPath();
        output = Path.of(required("output")).toAbsolutePath().normalize();
        if (!runRoot.getFileName().toString().equals(runId)
                || !gameDirectory.equals(runRoot.resolve("client").toRealPath())
                || !output.equals(runRoot.resolve("evidence"))) {
            throw new IllegalArgumentException("Coverage fixture must run in its isolated client directory");
        }
        Files.createDirectories(output.resolve("screenshots"));
        if (Files.exists(output.resolve("receipt.json"))) throw new IllegalStateException("Receipt already exists");
        Files.writeString(output.resolve("probe-start.json"), new GsonBuilder().create().toJson(Map.of(
            "runId", runId, "scenario", "client", "targetId", targetId, "inputFingerprint", inputHash,
            "startedAtUtc", Instant.now().toString())) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        observed.put("workingDirectory", gameDirectory.toString());
        observed.put("pid", ProcessHandle.current().pid());
        observed.put("profile", "coverage-native");
    }

    void platform() throws Exception {
        check("coverage_root_loaded", Loader.isModLoaded(OrthLib.MOD_ID), "Root mod loaded in isolated native client");
        check("coverage_exact_java", Runtime.version().feature() == 26
            && System.getProperty("java.runtime.version").equals(required("expectedJavaRuntime"))
            && System.getProperty("java.vendor").equals(required("expectedJavaVendor")), "Exact pinned JDK runtime");
        check("coverage_exact_cleanroom", cleanroom().equals(required("expectedCleanroom")), "Exact selected loader");
        boolean deobfuscated = FMLLaunchHandler.isDeobfuscatedEnvironment();
        observed.put("deobfuscatedEnvironment", deobfuscated);
        check("coverage_mapping_srg", !deobfuscated && required("mapping").equals("SRG"), "Installed SRG scenario");
        boolean adapterAbsent;
        try {
            Class.forName("dev.orthlib.integration.mui.MuiPresentation", false, getClass().getClassLoader());
            adapterAbsent = false;
        } catch (ClassNotFoundException expected) { adapterAbsent = true; }
        check("coverage_optional_absent", !Loader.isModLoaded("modularui") && adapterAbsent, "Optional MUI adapter absent");
        var capabilities = GL.getCapabilities();
        check("coverage_context", capabilities != null && capabilities.OpenGL15
            && Minecraft.getMinecraft().isCallingFromMinecraftThread(), "Borrowed current native context on owner thread");
        String literal = Version.getVersion();
        var label = Pattern.compile("([0-9]+\\.[0-9]+\\.[0-9]+)(?:\\+[0-9]+|-snapshot)").matcher(literal);
        boolean recognized = label.matches();
        lwjgl = recognized ? label.group(1) : literal;
        observed.put("lwjglRuntimeVersion", literal);
        check("coverage_lwjgl", recognized && lwjgl.equals(required("expectedLwjgl")), "Pinned supplied LWJGL label");
        var graphics = new LinkedHashMap<String, Object>();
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
        observed.put("graphics", graphics);
        observed.put("codeSources", Map.of("orthlib", source(OrthLib.class), "probe", source(CoverageProbeMod.class),
            "cleanroom", source(Loader.class), "minecraftServer", source(MinecraftServer.class),
            "minecraftClient", source(Minecraft.class), "lwjgl", source(Version.class)));
        var mods = Loader.instance().getIndexedModList();
        observed.put("modSources", Map.of("orthlib", mods.get(OrthLib.MOD_ID).getSource().getCanonicalPath(),
            "probe", mods.get(CoverageProbeMod.MOD_ID).getSource().getCanonicalPath()));
        observed.put("javaFeature", Runtime.version().feature());
        observed.put("javaVersion", System.getProperty("java.version"));
    }

    void check(String id, boolean pass, String detail) {
        if (checks.size() >= 4096 || checks.putIfAbsent(id, Map.of("passed", pass, "detail", detail)) != null) {
            throw new IllegalStateException("Repeated or excessive assertion: " + id);
        }
        if (!pass) throw new IllegalStateException(id + ": " + detail);
    }

    void finish(Throwable failure) throws Exception {
        if (written) return;
        written = true;
        if (failure != null) {
            failure.printStackTrace(System.err);
            errors.add(failure.toString().substring(0, Math.min(2048, failure.toString().length())));
        }
        var result = new LinkedHashMap<String, Object>();
        result.put("schema", 1);
        result.put("runId", runId);
        result.put("scenario", "client");
        result.put("targetId", targetId);
        result.put("platform", Map.of("id", targetId, "sha256", targetHash));
        result.put("inputFingerprint", inputHash);
        result.put("status", errors.isEmpty() && checks.size() >= 14 ? "passed" : "failed");
        result.put("finishedAtUtc", Instant.now().toString());
        result.put("java", System.getProperty("java.version"));
        result.put("javaRuntimeVersion", System.getProperty("java.runtime.version"));
        result.put("javaVendor", System.getProperty("java.vendor"));
        result.put("cleanroom", cleanroom());
        result.put("lwjgl", lwjgl);
        result.put("declarations", Map.of("mapping", required("mapping"), "bootstrap", required("bootstrap")));
        result.put("observed", observed);
        result.put("checks", checks);
        result.put("errors", errors);
        result.put("screenshots", screenshots);
        result.put("artifacts", artifacts);
        result.put("clientClassloadingProof", "external class-load log and artifact inspection required");
        result.put("fullPackQualified", false);
        result.put("humanVisualAcceptance", false);
        result.put("physicalInput", false);
        String json = new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(result) + "\n";
        if (json.length() > 1048576) throw new IllegalStateException("Receipt too large");
        Files.writeString(output.resolve("receipt.json"), json, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    static String required(String suffix) {
        String value = System.getProperty("orthlib.platform." + suffix, "");
        if (value.isBlank() || value.length() > 2048) throw new IllegalArgumentException("Missing/oversized probe property: " + suffix);
        return value;
    }

    private static String cleanroom() {
        var mod = Loader.instance().getIndexedModList().get("cleanroom");
        return mod == null ? "absent" : mod.getVersion();
    }

    private static String source(Class<?> type) throws Exception {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null) return "unavailable";
        var location = source.getLocation();
        return location.getProtocol().equals("file") ? Path.of(location.toURI()).toRealPath().toString() : location.toExternalForm();
    }
}
