package dev.orthlib.verification.world;

import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.WorldObservations;
import dev.orthlib.integration.cubature.CubatureObservations;
import dev.orthlib.verification.platform.PlatformClientExtension;
import io.github.opencubicchunks.cubicchunks.api.util.CubePos;
import io.github.opencubicchunks.cubicchunks.api.util.IntRange;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.core.asm.mixin.ICubicWorldInternal;
import io.github.opencubicchunks.cubicchunks.core.client.CubeProviderClient;
import io.github.opencubicchunks.cubicchunks.core.world.cube.Cube;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

/** Detached native client world; never assigned to Minecraft, connected, ticked or saved. */
public final class WorldExtension implements PlatformClientExtension {
    @Override public String name() { return "world"; }

    @Override public void run(Minecraft minecraft, CheckSink checks, Path output) throws Exception {
        if (!WorldProbeMod.enabled()) throw new IllegalStateException("World fixture must be explicitly enabled");
        checks.check("world_detached_boundary", minecraft.world == null && minecraft.player == null && minecraft.getConnection() == null,
            "The fixture begins at the main menu without a joined world or network connection");
        Runnable requireThread = () -> {
            if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("Wrong native client thread");
        };
        var settings = new WorldSettings(1L, GameType.CREATIVE, false, false, WorldType.DEFAULT);
        var world = new WorldClient(null, settings, 0, EnumDifficulty.PEACEFUL, new Profiler());
        var cubes = new LinkedHashMap<CubePos, Cube>();
        var columns = new LinkedHashSet<ChunkPos>();
        CubeProviderClient provider = null;
        try {
            ((ICubicWorldInternal.Client) world).initCubicWorldClient(
                new IntRange(WorldProbeMod.MIN_Y, WorldProbeMod.MAX_Y), new IntRange(0, 256));
            provider = ((ICubicWorldInternal.Client) world).getCubeCache();
            final CubeProviderClient owner = provider;
            checks.observed("codeSources", WorldProbeMod.codeSources());
            checks.observed("modSources", WorldProbeMod.modSources());
            checks.observed("detachedWorldClient", true);
            checks.observed("connectedWorld", false);
            checks.observed("clientCounterBoundary", "Actual CubeEvent.Load publication events; client has no storage/generator and exposes no loaded-map count. Exact provider bytecode and counted adapter fixtures qualify method selection separately.");
            WorldProbeChecks.Sink sink = new WorldProbeChecks.Sink() {
                @Override public void check(String id, boolean passed, String detail) { checks.check(id, passed, detail); }
                @Override public void observed(String key, Object value) { checks.observed(key, value); }
            };
            WorldProbeChecks.Preparation prepare = position -> {
                var key = new CubePos(position.x() >> 4, position.y() >> 4, position.z() >> 4);
                var column = new ChunkPos(key.getX(), key.getZ());
                if (columns.add(column)) owner.loadChunk(column.x, column.z);
                Cube cube = owner.loadCube(key);
                if (cube == null) throw new IllegalStateException("Native client cube preparation failed");
                cubes.put(key, cube);
                return cube;
            };
            try (var loads = new WorldProbeLoads(world)) {
                WorldProbeChecks.run(world, requireThread, prepare, loads::count, () -> -1, sink, "client");
                var cubic = (ICubicWorld) world;
                var observations = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:replacement", UUID.randomUUID()),
                    cubic, requireThread, () -> cubic);
                var position = new BlockPosition(-17, -17, -17);
                var key = new CubePos(-2, -2, -2);
                Cube old = owner.getLoadedCube(key);
                owner.unloadCube(key);
                var unloadedBefore = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                var absent = observations.capture(BlockVolume.cell(position), WorldObservations.Limits.DEFAULT);
                var unloadedAfter = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                Cube replacement = prepare.load(position);
                var replacedBefore = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                var replaced = observations.capture(BlockVolume.cell(position), WorldObservations.Limits.DEFAULT);
                var replacedAfter = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                checks.check("world_cube_replacement", old != replacement && !old.isCubeLoaded() && replacement.isCubeLoaded()
                    && absent instanceof WorldObservations.Unavailable<?> && WorldProbeChecks.value(replaced, position) == Blocks.AIR.getDefaultState()
                    && unloadedBefore.equals(unloadedAfter) && replacedBefore.equals(replacedAfter),
                    "Public native unload/load replaces a cube; fresh reads observe absence then the new resident cube");
                checks.observed("replacementCounterWindows", Map.of("unloaded", Map.of("before", unloadedBefore, "after", unloadedAfter),
                    "replaced", Map.of("before", replacedBefore, "after", replacedAfter)));
                var inactiveFacade = new WorldProbeFacade(cubic, old);
                var inactive = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:inactive", UUID.randomUUID()),
                    inactiveFacade, requireThread, () -> inactiveFacade).capture(BlockVolume.cell(position), WorldObservations.Limits.DEFAULT);
                checks.check("world_inactive_cube", inactive instanceof WorldObservations.Unavailable<?> unavailable
                    && unavailable.reason() == WorldObservations.MissingReason.NOT_READY && inactiveFacade.loadedLookups() == 1
                    && inactiveFacade.forbiddenCalls() == 0,
                    "Separate public facade presents the actual retired cube; adapter rejects it before state access");

                var missing = new BlockPosition(24000, -16000, 24000);
                Cube blank = owner.getCube(missing.x() >> 4, missing.y() >> 4, missing.z() >> 4);
                var blankBefore = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                var missingResult = observations.capture(BlockVolume.cell(missing), WorldObservations.Limits.DEFAULT);
                var blankAfter = WorldProbeChecks.counters(new WorldProbeChecks.Counted(loads::count, () -> -1, () -> null));
                checks.check("world_blank_cube_unavailable", !blank.containsBlockPos(new BlockPos(missing.x(), missing.y(), missing.z()))
                    && owner.getLoadedCube(missing.x() >> 4, missing.y() >> 4, missing.z() >> 4) == null
                    && missingResult instanceof WorldObservations.Unavailable<?> && blankBefore.equals(blankAfter),
                    "Owner getCube produces its air placeholder while the adapter's loaded-only route remains unavailable");
                checks.observed("placeholderCounterWindow", Map.of("before", blankBefore, "after", blankAfter));
                var blankFacade = new WorldProbeFacade(cubic, blank);
                var placeholder = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:placeholder", UUID.randomUUID()),
                    blankFacade, requireThread, () -> blankFacade).capture(BlockVolume.cell(missing), WorldObservations.Limits.DEFAULT);
                checks.check("world_placeholder_rejected", placeholder instanceof WorldObservations.Unavailable<?> unavailable
                    && unavailable.reason() == WorldObservations.MissingReason.PLACEHOLDER && blankFacade.loadedLookups() == 1
                    && blankFacade.forbiddenCalls() == 0,
                    "Separate public facade presents the actual owner BlankCube; public containsBlockPos rejects it as placeholder");
            }
        } finally {
            try {
                if (provider != null) {
                    for (CubePos key : cubes.keySet()) provider.unloadCube(key);
                    for (ChunkPos column : columns) provider.unloadChunk(column.x, column.z);
                }
            } finally {
                MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            }
        }
        checks.check("world_cleanup", minecraft.world == null && minecraft.player == null && minecraft.getConnection() == null,
            "Fixture cubes/columns unloaded, its event subscriber removed, and detached world unload emitted without joining a world");
    }
}
