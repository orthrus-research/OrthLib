package dev.orthlib.verification.world;

import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.WorldObservations;
import dev.orthlib.api.world.VerticalQuery;
import dev.orthlib.integration.cubature.CubatureObservations;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.core.world.cube.Cube;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;

/** Real owner inputs; controlled loading/mutation happens strictly outside observation windows. */
final class WorldProbeChecks {
    interface Sink {
        void check(String id, boolean passed, String detail);
        void observed(String key, Object value);
    }

    interface Preparation {
        Cube load(BlockPosition position);
    }

    private WorldProbeChecks() { }

    static void run(World world, Runnable requireThread, Preparation preparation,
                    IntSupplier loadEvents, IntSupplier loadedCount, Sink sink, String side) throws InterruptedException {
        ICubicWorld cubic = (ICubicWorld) world;
        var provider = cubic.getCubeCache();
        var current = new AtomicReference<>(cubic);
        var observations = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:" + side, UUID.randomUUID()),
            cubic, requireThread, current::get);
        var windows = new ArrayList<Map<String, Object>>();
        sink.observed("providerClass", provider.getClass().getName());
        sink.observed("cubicWorld", cubic.isCubicWorld());
        sink.observed("domainMin", cubic.getMinHeight());
        sink.observed("domainMax", cubic.getMaxHeight());
        sink.check("world_native_provider", cubic.isCubicWorld() && provider.getClass().getName().equals(
            "io.github.opencubicchunks.cubicchunks.core." + (side.equals("server") ? "server.CubeProviderServer" : "client.CubeProviderClient")),
            "Actual pinned owner provider, initialized by the owner's native world path");

        var preparationBefore = WorldProbeCounters.snapshot();
        var negative = new BlockPosition(-17, -17, -17);
        var upper = new BlockPosition(-17, -17 + 4096, -17);
        Cube first = preparation.load(negative);
        Cube second = preparation.load(upper);
        var low = new BlockPosition(20000, cubic.getMinHeight(), 20000);
        var high = new BlockPosition(20000, cubic.getMaxHeight() - 1, 20000);
        preparation.load(low);
        preparation.load(high);
        for (int cubeY = -2; cubeY <= 1; cubeY++) {
            preparation.load(new BlockPosition(20000, cubeY * 16, 20000));
            if (cubeY != -1) preparation.load(new BlockPosition(20032, cubeY * 16, 20000));
            if (cubeY != -2) preparation.load(new BlockPosition(20064, cubeY * 16, 20000));
        }
        if (side.equals("server")) {
            var preparationAfter = WorldProbeCounters.snapshot();
            sink.check("world_counting_io_exercised", preparationAfter.get("readCube") > preparationBefore.get("readCube")
                && preparationAfter.get("readColumn") > preparationBefore.get("readColumn")
                && preparationAfter.get("generateCube") > preparationBefore.get("generateCube"),
                "Controlled fresh native preparation exercised actual cube/column storage reads and generation before zero-delta windows");
            sink.observed("preparationCounters", Map.of("before", preparationBefore, "after", preparationAfter));
        }

        var air = capture("knownAir", observations, BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows);
        sink.check("world_known_air", value(air, negative) == Blocks.AIR.getDefaultState(), "Resident air remains a known immutable state");
        sink.check("world_negative_seam", first.getX() == -2 && first.getY() == -2 && first.getZ() == -2,
            "Negative coordinates select the cube below each -16 seam");
        world.setBlockState(new BlockPos(upper.x(), upper.y(), upper.z()), Blocks.STONE.getDefaultState(), 2);
        var upperValue = capture("y4096", observations, BlockVolume.cell(upper), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows);
        sink.check("world_y4096_distinct", first != second && value(upperValue, upper) == Blocks.STONE.getDefaultState()
            && value(air, negative) == Blocks.AIR.getDefaultState(), "Y and Y+4096 use distinct native cubes and state");

        var missing = new BlockPosition(24000, -16000, 24000);
        sink.check("world_missing_cube", capture("missing", observations, BlockVolume.cell(missing), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows) instanceof WorldObservations.Unavailable<?>, "Absent owner cube is unavailable");
        var completeVolume = new BlockVolume(20000, -20, 20000, 20001, 32, 20001);
        var complete = capture("complete52", observations, completeVolume, WorldObservations.Limits.DEFAULT, loadEvents, loadedCount, windows);
        sink.check("world_complete_52", complete instanceof WorldObservations.Known<?> known && known.snapshot().values().size() == 52,
            "The complete 52-cell consumer footprint is resident");
        var middle = capture("middleGap", observations, new BlockVolume(20032, -20, 20000, 20033, 32, 20001),
            WorldObservations.Limits.DEFAULT, loadEvents, loadedCount, windows);
        sink.check("world_middle_gap", middle instanceof WorldObservations.Unavailable<?> gap && gap.position().y() == -16,
            "A missing middle cube prevents complete capture");
        var lower = capture("lowerGap", observations, new BlockVolume(20064, -20, 20000, 20065, 32, 20001),
            WorldObservations.Limits.DEFAULT, loadEvents, loadedCount, windows);
        sink.check("world_lower_gap", lower instanceof WorldObservations.Unavailable<?> gap && gap.position().y() == -20,
            "The four cells below the consumer reference remain inside admission");
        var upBefore = counters(loadEvents, loadedCount);
        var up = observations.query(new VerticalQuery.Request(20032, -20, 20000, VerticalQuery.Direction.UP, 52),
            VerticalQuery.Limits.DEFAULT, state -> state == Blocks.STONE.getDefaultState(), () -> false);
        windows.add(Map.of("name", "queryUpGap", "before", upBefore, "after", counters(loadEvents, loadedCount),
            "providerCalls", up.work().providerCalls()));
        sink.check("world_query_up_gap", up instanceof VerticalQuery.Unavailable<?> gap && gap.position().y() == -16
            && gap.completedCells() == 4 && gap.work().providerCalls() == 5 && gap.work().predicateCalls() == 4,
            "UP query stops at the missing middle cube after exactly four known nonmatching cells");
        var downBefore = counters(loadEvents, loadedCount);
        var down = observations.query(new VerticalQuery.Request(20032, 31, 20000, VerticalQuery.Direction.DOWN, 52),
            VerticalQuery.Limits.DEFAULT, state -> state == Blocks.STONE.getDefaultState(), () -> false);
        windows.add(Map.of("name", "queryDownGap", "before", downBefore, "after", counters(loadEvents, loadedCount),
            "providerCalls", down.work().providerCalls()));
        sink.check("world_query_down_gap", down instanceof VerticalQuery.Unavailable<?> gap && gap.position().y() == -1
            && gap.completedCells() == 32 && gap.work().providerCalls() == 33 && gap.work().predicateCalls() == 32,
            "DOWN query stops at the same missing cube after its own ordered known prefix");

        var facade = new WorldProbeFacade(cubic);
        var instrumented = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:counted", UUID.randomUUID()),
            facade, requireThread, () -> facade);
        var counted = instrumented.capture(completeVolume, WorldObservations.Limits.DEFAULT);
        sink.check("world_public_seam_counts", counted instanceof WorldObservations.Known<?>
            && facade.loadedLookups() == 104 && facade.forbiddenCalls() == 0,
            "Separate public facade delegates 104 loaded lookups to the actual provider for 52 cells; forbidden provider entry points throw");
        sink.observed("publicSeamCounts", Map.of("boundary", "Separate ICubicWorld facade; actual owner remains unmodified",
            "cells", 52, "loadedLookups", facade.loadedLookups(), "forbiddenProviderCalls", facade.forbiddenCalls()));
        sink.check("world_min_height", value(capture("minHeight", observations, BlockVolume.cell(low), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows), low) == Blocks.AIR.getDefaultState(), "Minimum admitted Y is a native resident cell");
        sink.check("world_max_height", value(capture("maxHeight", observations, BlockVolume.cell(high), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows), high) == Blocks.AIR.getDefaultState(), "Maximum admitted Y minus one is a native resident cell");
        var outside = capture("outside", observations, BlockVolume.cell(new BlockPosition(0, cubic.getMaxHeight(), 0)),
            WorldObservations.Limits.DEFAULT, loadEvents, loadedCount, windows);
        sink.check("world_outside_zero_calls", outside instanceof WorldObservations.Outside<?> && outside.work().providerCalls() == 0,
            "Exclusive upper bound rejects before any provider read");
        var budget = capture("budget", observations, completeVolume, new WorldObservations.Limits(51, 51, 51), loadEvents, loadedCount, windows);
        sink.check("world_budget_zero_calls", budget instanceof WorldObservations.Exhausted<?> && budget.work().providerCalls() == 0,
            "Insufficient whole-volume budget performs zero provider reads");

        world.setBlockState(new BlockPos(negative.x(), negative.y(), negative.z()), Blocks.DIRT.getDefaultState(), 2);
        var edited = capture("sameWorldEdit", observations, BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows);
        sink.check("world_same_world_edit", provider.getLoadedCube(-2, -2, -2) == first
            && value(edited, negative) == Blocks.DIRT.getDefaultState() && value(air, negative) == Blocks.AIR.getDefaultState(),
            "Fresh observation sees an ordinary edit in the same cube; the earlier immutable snapshot stays historical");
        var wrongThread = new AtomicReference<Throwable>();
        Thread thread = Thread.ofPlatform().name("orthlib-world-probe-wrong-thread").start(() -> {
            try { observations.capture(BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT); }
            catch (Throwable failure) { wrongThread.set(failure); }
        });
        thread.join(5000);
        sink.check("world_wrong_thread", !thread.isAlive() && wrongThread.get() instanceof IllegalStateException,
            "Wrong-thread access is rejected by the actual host thread assertion");
        current.set(null);
        var retired = capture("retiredWorld", observations, BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT,
            loadEvents, loadedCount, windows);
        sink.check("world_retired_world", retired instanceof WorldObservations.Stale<?> && retired.work().providerCalls() == 0,
            "Retiring the captured world rejects before owner reads");
        sink.observed("counterWindows", windows);
        sink.check("world_no_load_generation", windows.stream().allMatch(window -> window.get("before").equals(window.get("after"))),
            "Every observation window preserves storage/generation counters, cube-load events and loaded count where exposed");
    }

    static WorldObservations.Result<IBlockState> capture(String name, WorldObservations<IBlockState> observations,
            BlockVolume volume, WorldObservations.Limits limits, IntSupplier events, IntSupplier loaded,
            List<Map<String, Object>> windows) {
        var before = counters(events, loaded);
        var result = observations.capture(volume, limits);
        var after = counters(events, loaded);
        windows.add(Map.of("name", name, "before", before, "after", after, "providerCalls", result.work().providerCalls()));
        return result;
    }

    static Map<String, Long> counters(IntSupplier events, IntSupplier loaded) {
        var counts = new LinkedHashMap<>(WorldProbeCounters.snapshot());
        counts.put("cubeLoadEvents", (long) events.getAsInt());
        counts.put("loadedCubeCount", (long) loaded.getAsInt());
        return Map.copyOf(counts);
    }

    static IBlockState value(WorldObservations.Result<IBlockState> result, BlockPosition position) {
        return result instanceof WorldObservations.Known<IBlockState> known ? known.snapshot().at(position) : null;
    }
}
