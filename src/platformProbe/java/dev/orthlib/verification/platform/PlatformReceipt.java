package dev.orthlib.verification.platform;

import com.google.gson.GsonBuilder;
import dev.orthlib.OrthLib;
import dev.orthlib.api.ownership.ResourceScope;
import dev.orthlib.api.presentation.VisualModule;
import dev.orthlib.api.presentation.VisualSlot;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;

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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/** Side-neutral receipt data. It does not resolve or initialize client classes. */
final class PlatformReceipt {
    private static final String PREFIX = "orthlib.platform.";
    private static final int MAX_CHECKS = 128;
    final Path output;
    final String scenario;
    final Map<String, Object> observed = new LinkedHashMap<>();
    final Map<String, String> codeSources = new LinkedHashMap<>();
    final List<String> screenshots = new ArrayList<>();
    private final String runId;
    private final String targetId;
    private final String targetSha256;
    private final String inputFingerprint;
    private final String mapping;
    private final String bootstrap;
    private final Map<String, Object> checks = new LinkedHashMap<>();
    private final List<String> errors = new ArrayList<>();
    private String lwjgl;
    private boolean written;

    PlatformReceipt(String side) throws IOException {
        scenario = required("scenario");
        if (!scenario.equals(side)) throw new IllegalArgumentException("Probe scenario differs from native side");
        runId = required("runId");
        if (!runId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) {
            throw new IllegalArgumentException("Invalid platform run identifier");
        }
        targetId = required("targetId");
        if (!targetId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("Invalid platform target identifier");
        }
        targetSha256 = required("targetSha256");
        if (!targetSha256.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid target fingerprint");
        inputFingerprint = required("inputFingerprint");
        if (!inputFingerprint.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("Invalid input fingerprint");
        mapping = required("mapping");
        if (!mapping.equals("SRG") && !mapping.equals("MCP")) throw new IllegalArgumentException("Unknown mapping declaration");
        bootstrap = required("bootstrap");
        Path runRoot = Path.of(required("runRoot")).toRealPath();
        Path workingDirectory = Path.of(System.getProperty("user.dir")).toRealPath();
        output = Path.of(required("output")).toAbsolutePath().normalize();
        if (!runRoot.getFileName().toString().equals(runId)
                || !workingDirectory.equals(runRoot.resolve(side).toRealPath())
                || !output.equals(runRoot.resolve("evidence"))) {
            throw new IllegalArgumentException("Probe must run in its isolated side directory with sibling evidence");
        }
        Files.createDirectories(output);
        if (Files.exists(output.resolve("receipt.json"))) throw new IllegalStateException("Receipt already exists");
        Files.writeString(output.resolve("probe-start.json"),
            new GsonBuilder().create().toJson(Map.of("runId", runId, "scenario", scenario,
                "targetId", targetId, "inputFingerprint", inputFingerprint, "startedAtUtc", Instant.now().toString())) + "\n",
            StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        observed.put("workingDirectory", workingDirectory.toString());
        observed.put("pid", ProcessHandle.current().pid());
    }

    void commonChecks(Runnable requireThread) throws Exception {
        check("orthlib_loaded", Loader.isModLoaded(OrthLib.MOD_ID), "The root OrthLib mod completed native loading");
        check("cleanroom_version", cleanroomVersion().equals(required("expectedCleanroom")), "Exact selected loader version");
        check("java_major", Runtime.version().feature() == Integer.parseInt(System.getProperty(PREFIX + "expectedJavaMajor", "26")),
            "Selected Java major");
        check("java_runtime", System.getProperty("java.runtime.version").equals(required("expectedJavaRuntime")), "Exact JDK runtime identity");
        check("java_vendor", System.getProperty("java.vendor").equals(required("expectedJavaVendor")), "Exact JDK vendor identity");
        check("target_identity", !targetId.isEmpty() && inputFingerprint.length() == 64,
            "Target and input identity supplied by the launcher; collector verifies them against retained inputs");
        boolean deobfuscated = FMLLaunchHandler.isDeobfuscatedEnvironment();
        observed.put("deobfuscatedEnvironment", deobfuscated);
        check("mapping_environment", deobfuscated == mapping.equals("MCP"), "Actual FML environment agrees with declared mapping");
        check("mui_absent", !Loader.isModLoaded("modularui"), "Optional ModularUI is absent from the root profile");
        boolean adapterAbsent;
        try {
            Class.forName("dev.orthlib.integration.mui.MuiPresentation", false, getClass().getClassLoader());
            adapterAbsent = false;
        } catch (ClassNotFoundException absent) {
            adapterAbsent = true;
        }
        check("adapter_absent", adapterAbsent, "Optional OrthLib MUI adapter is absent");
        var slot = new VisualSlot("orthlib_platform_probe:panel", "probe", null, 2, 2, List.of());
        var module = new VisualModule("orthlib_platform_probe:module", "Platform probe", "Fixture-owned", List.of(slot));
        check("core_contract_usable", module.slots().getFirst().equals(slot), "Exported immutable core contracts execute natively");
        var closes = new AtomicInteger();
        try (var scope = new ResourceScope(requireThread)) {
            var lease = scope.own(closes::incrementAndGet);
            lease.close();
            lease.close();
        }
        check("resource_scope_cleanup", closes.get() == 1, "Native host uses identity-safe one-shot core cleanup");
        codeSources.put("orthlib", source(OrthLib.class));
        codeSources.put("probe", source(PlatformProbeMod.class));
        codeSources.put("cleanroom", source(Loader.class));
        codeSources.put("minecraftServer", source(MinecraftServer.class));
        var mods = Loader.instance().getIndexedModList();
        observed.put("modSources", Map.of("orthlib", mods.get(OrthLib.MOD_ID).getSource().getCanonicalPath(),
            "probe", mods.get(PlatformProbeMod.MOD_ID).getSource().getCanonicalPath()));
        observed.put("javaFeature", Runtime.version().feature());
        observed.put("javaVersion", System.getProperty("java.version"));
    }

    void check(String id, boolean passed, String detail) {
        if (checks.size() >= MAX_CHECKS || checks.putIfAbsent(id,
                Map.of("passed", passed, "detail", bounded(detail))) != null) {
            throw new IllegalStateException("Duplicate or excessive platform check: " + id);
        }
        if (!passed) throw new IllegalStateException(id + ": " + detail);
    }

    void lwjgl(String version) {
        // Retain the environment's literal label; the collector also verifies
        // the loaded artifact identity rather than trusting a version label alone.
        var label = Pattern.compile("([0-9]+\\.[0-9]+\\.[0-9]+)(?:\\+[0-9]+|-snapshot)").matcher(version);
        boolean recognized = label.matches();
        lwjgl = recognized ? label.group(1) : version;
        observed.put("lwjglRuntimeVersion", version);
        check("lwjgl_version", recognized && lwjgl.equals(required("expectedLwjgl")),
            "Recognized runtime LWJGL label agrees with the selected artifact version");
    }

    void failure(Throwable failure) {
        if (errors.size() < 8) errors.add(bounded(failure.toString()));
    }

    void finish() throws IOException {
        if (written) return;
        written = true;
        boolean passed = errors.isEmpty() && !checks.isEmpty() && checks.values().stream().allMatch(value ->
            value instanceof Map<?, ?> check && Boolean.TRUE.equals(check.get("passed")));
        observed.put("codeSources", Map.copyOf(codeSources));
        Map<String, Object> receipt = new LinkedHashMap<>();
        receipt.put("schema", 1);
        receipt.put("runId", runId);
        receipt.put("scenario", scenario);
        receipt.put("targetId", targetId);
        receipt.put("platform", Map.of("id", targetId, "sha256", targetSha256));
        receipt.put("inputFingerprint", inputFingerprint);
        receipt.put("status", passed ? "passed" : "failed");
        receipt.put("finishedAtUtc", Instant.now().toString());
        receipt.put("java", System.getProperty("java.version"));
        receipt.put("javaRuntimeVersion", System.getProperty("java.runtime.version"));
        receipt.put("javaVendor", System.getProperty("java.vendor"));
        receipt.put("cleanroom", cleanroomVersion());
        receipt.put("lwjgl", lwjgl);
        receipt.put("declarations", Map.of("mapping", mapping, "bootstrap", bootstrap));
        receipt.put("observed", observed);
        receipt.put("checks", checks);
        receipt.put("errors", errors);
        receipt.put("screenshots", screenshots);
        receipt.put("clientClassloadingProof", "external class-load log and artifact inspection required");
        receipt.put("fullPackQualified", false);
        receipt.put("humanVisualAcceptance", false);
        String json = new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(receipt) + "\n";
        if (json.length() > 131_072) throw new IllegalStateException("Platform receipt exceeds its fixed bound");
        Files.writeString(output.resolve("receipt.json"), json, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    static String required(String name) {
        String value = System.getProperty(PREFIX + name, "");
        if (value.isBlank() || value.length() > 2048) throw new IllegalArgumentException("Missing or oversized property " + PREFIX + name);
        return value;
    }

    static boolean exitRequested() {
        return Boolean.getBoolean(PREFIX + "exit");
    }

    static String source(Class<?> type) throws Exception {
        var origin = type.getProtectionDomain().getCodeSource();
        if (origin == null) return "unavailable";
        var location = origin.getLocation();
        return location.getProtocol().equals("file") ? Path.of(location.toURI()).toRealPath().toString() : location.toExternalForm();
    }

    private static String cleanroomVersion() {
        var mod = Loader.instance().getIndexedModList().get("cleanroom");
        return mod == null ? "absent" : mod.getVersion();
    }

    private static String bounded(String value) {
        return value.length() <= 2048 ? value : value.substring(0, 2048);
    }
}
