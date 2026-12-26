package dev.orthlib.verification.world;

import com.google.gson.GsonBuilder;
import dev.orthlib.OrthLib;
import dev.orthlib.integration.cubature.CubatureObservations;
import io.github.opencubicchunks.cubicchunks.api.util.IntRange;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldType;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeGenerator;
import io.github.opencubicchunks.cubicchunks.core.CubicChunksConfig;
import io.github.opencubicchunks.cubicchunks.core.server.CubeProviderServer;
import io.github.opencubicchunks.cubicchunks.core.server.chunkio.RegionsCubeStorage;
import net.minecraft.block.Block;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Explicit native fixture only. Its storage and world type must never be used for retained saves. */
@Mod(modid = WorldProbeMod.MOD_ID, name = "OrthLib World Probe", version = "1",
    dependencies = "required-after:orthlib;required-after:cubicchunks", acceptableRemoteVersions = "*")
@Mod.EventBusSubscriber(modid = WorldProbeMod.MOD_ID)
public final class WorldProbeMod {
    public static final String MOD_ID = "orthlib_world_probe";
    public static final int MIN_Y = -(1 << 30);
    public static final int MAX_Y = 1 << 30;

    static boolean enabled() { return Boolean.getBoolean("orthlib.world.enabled"); }

    private static int ticksSinceSetup = -1;
    private static Runnable finishReceipt;

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<Block> event) {
        if (enabled()) event.getRegistry().register(WorldProbeRandomTicks.BLOCK);
    }

    /** After the random-tick fixture's ticks, its checks run and the deferred receipt is written. */
    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ticksSinceSetup < 0 || ++ticksSinceSetup < WorldProbeRandomTicks.TICKS) return;
        ticksSinceSetup = -1;
        var finish = finishReceipt;
        finishReceipt = null;
        if (finish != null) finish.run();
    }

    @Mod.EventHandler
    public void preInitialize(FMLPreInitializationEvent event) {
        if (!enabled()) return;
        new ProbeWorldType();
        ForgeChunkManager.setForcedChunkLoadingCallback(this, (tickets, world) -> {});
    }

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        if (!enabled()) return;
        // These in-memory settings are applied after the owner's configuration load and before world creation.
        CubicChunksConfig.defaultMinHeight = MIN_Y;
        CubicChunksConfig.defaultMaxHeight = MAX_Y;
        CubicChunksConfig.spawnGenerateDistanceXZ = 0;
        CubicChunksConfig.spawnGenerateDistanceY = 0;
        CubicChunksConfig.spawnLoadDistanceXZ = 0;
        CubicChunksConfig.spawnLoadDistanceY = 0;
        CubicChunksConfig.useVanillaChunkWorldGenerators = false;
        // The random-tick fixture needs a vanilla End beside the cubic overworld. Cubature excludes no dimension by
        // default, so the End would be cubic too; the server reads this field when it starts (serverAboutToStart).
        CubicChunksConfig.excludedDimensions = new String[] {Integer.toString(WorldProbeRandomTicks.VANILLA)};
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) throws Exception {
        if (!enabled()) return;
        var receipt = new LinkedHashMap<String, Object>();
        var checks = new LinkedHashMap<String, Object>();
        var observed = new LinkedHashMap<String, Object>();
        var errors = new ArrayList<String>();
        Path output = output();
        Path receiptPath = output.resolve("world-receipt.json");
        if (Files.exists(receiptPath)) throw new IllegalStateException("World fixture receipt already exists");
        receipt.put("schema", 1);
        receipt.put("side", "server");
        WorldProbeChecks.Sink sink = new WorldProbeChecks.Sink() {
            @Override public void check(String id, boolean passed, String detail) {
                if (checks.putIfAbsent(id, Map.of("passed", passed, "detail", detail)) != null)
                    throw new IllegalStateException("Duplicate world assertion " + id);
                if (!passed) throw new IllegalStateException(id + ": " + detail);
            }
            @Override public void observed(String key, Object value) { observed.put(key, value); }
        };
        try {
            receipt.put("runId", required("runId"));
            receipt.put("inputFingerprint", required("inputFingerprint"));
            receipt.put("platform", Map.of("id", required("targetId"), "sha256", required("targetSha256")));
            observed.put("pid", ProcessHandle.current().pid());
            observed.put("workingDirectory", Path.of(System.getProperty("user.dir")).toRealPath().toString());
            observed.put("deobfuscatedEnvironment", FMLLaunchHandler.isDeobfuscatedEnvironment());
            observed.put("codeSources", codeSources());
            observed.put("modSources", modSources());
            var server = FMLCommonHandler.instance().getMinecraftServerInstance();
            if (!server.isDedicatedServer()) throw new IllegalStateException("World server fixture requires its isolated dedicated server");
            WorldServer world = server.getWorld(0);
            sink.check("world_fixture_type", world.getWorldType() instanceof ProbeWorldType, "Fresh explicit orthlib_world world type");
            var provider = (CubeProviderServer) ((ICubicWorld) world).getCubeCache();
            sink.check("world_counting_generator", provider.getCubeGenerator() instanceof WorldProbeGenerator,
                "Actual owner provider uses the counting generator through its public factory");
            var regions = WorldProbeChecks.regionsStorage(world);
            sink.check("world_regions_storage", regions != null,
                "The native overworld's cube I/O writes through the owner's cubature:regions storage");
            observed.put("storageFormat", regions == null ? "unavailable" : RegionsCubeStorage.FORMAT.toString());
            // The probe saves its preparation, so it must be in a world folder this run made: inside the run's server folder.
            Path worldFolder = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
            observed.put("worldDirectory", worldFolder.toString());
            sink.check("world_storage_in_run_folder", worldFolder.startsWith(Path.of(System.getProperty("user.dir")).toRealPath()),
                "The probe's saved world folder lies inside the isolated run's server folder");
            Runnable requireThread = () -> {
                if (!server.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong native server thread");
            };
            try (var loads = new WorldProbeLoads(world)) {
                WorldProbeChecks.run(world, requireThread,
                    position -> provider.getCube(position.x() >> 4, position.y() >> 4, position.z() >> 4,
                        CubeProviderServer.Requirement.GENERATE),
                    loads::count, provider::getLoadedCubeCount, sink, "server");
            }
            WorldProbeRandomTicks.setup(server, this);
        } catch (Exception | LinkageError | AssertionError failure) {
            errors.add(failure.toString());
        }
        Runnable write = () -> {
            try {
                receipt.put("status", errors.isEmpty() ? "passed" : "failed");
                receipt.put("finishedAtUtc", Instant.now().toString());
                receipt.put("observed", observed);
                receipt.put("checks", checks);
                receipt.put("errors", errors);
                receipt.put("fullPackQualified", false);
                Files.writeString(receiptPath, new GsonBuilder().setPrettyPrinting().create().toJson(receipt) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            } catch (Exception failure) {
                throw new IllegalStateException("Cannot write the world receipt", failure);
            }
        };
        if (!errors.isEmpty()) {
            write.run();
            return;
        }
        // The platform probe stops the server three ticks after start; these checks finish on the second.
        finishReceipt = () -> {
            try {
                WorldProbeRandomTicks.check(sink, FMLCommonHandler.instance().getMinecraftServerInstance());
            } catch (Exception | LinkageError | AssertionError failure) {
                errors.add(failure.toString());
            } finally {
                write.run();
            }
        };
        ticksSinceSetup = 0;
    }

    static Map<String, String> codeSources() throws Exception {
        return Map.of("orthlib", source(OrthLib.class), "adapter", source(CubatureObservations.class),
            "cubature", source(ICubicWorld.class), "worldProbe", source(WorldProbeMod.class));
    }

    static Map<String, String> modSources() throws Exception {
        var mods = Loader.instance().getIndexedModList();
        return Map.of("orthlib", mods.get("orthlib").getSource().getCanonicalPath(),
            "cubicchunks", mods.get("cubicchunks").getSource().getCanonicalPath(),
            "orthlib_cubature", mods.get("orthlib_cubature").getSource().getCanonicalPath(),
            MOD_ID, mods.get(MOD_ID).getSource().getCanonicalPath());
    }

    private static String source(Class<?> type) throws Exception {
        var source = type.getProtectionDomain().getCodeSource();
        var location = source == null ? null : source.getLocation();
        if (location == null) location = type.getResource("/" + type.getName().replace('.', '/') + ".class");
        if (location == null) return "unavailable";
        var uri = location.toURI();
        if ("file".equals(uri.getScheme())) return Path.of(uri).toRealPath().toString();
        // A mod JAR's classes report a jar: location; name the class entry, a single local JAR source.
        var entry = type.getResource("/" + type.getName().replace('.', '/') + ".class");
        return entry == null ? location.toExternalForm() : entry.toExternalForm();
    }

    private static Path output() throws Exception {
        Path root = Path.of(required("runRoot")).toRealPath();
        Path cwd = Path.of(System.getProperty("user.dir")).toRealPath();
        Path output = Path.of(required("output")).toAbsolutePath().normalize();
        if (!root.getFileName().toString().equals(required("runId")) || !cwd.equals(root.resolve("server").toRealPath())
                || !output.equals(root.resolve("evidence"))) throw new IllegalArgumentException("World probe requires isolated run paths");
        Files.createDirectories(output);
        return output;
    }

    private static String required(String name) {
        String value = System.getProperty("orthlib.platform." + name, "");
        if (value.isBlank() || value.length() > 2048) throw new IllegalArgumentException("Missing fixture identity " + name);
        return value;
    }

    private static final class ProbeWorldType extends WorldType implements ICubicWorldType {
        ProbeWorldType() { super("orthlib_world"); }
        @Override public ICubeGenerator createCubeGenerator(World world) { return new WorldProbeGenerator(); }
        @Override public IntRange calculateGenerationHeightRange(WorldServer world) { return new IntRange(0, 256); }
        @Override public boolean hasCubicGeneratorForWorld(World world) { return world.provider.getDimension() == 0; }
    }
}
