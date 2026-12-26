package dev.orthlib.verification.world;

import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.WorldObservations;
import dev.orthlib.api.world.VerticalQuery;
import dev.orthlib.integration.cubature.CubatureObservations;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.core.server.CubeProviderServer;
import io.github.opencubicchunks.cubicchunks.core.server.chunkio.AsyncBatchingCubeIO;
import io.github.opencubicchunks.cubicchunks.core.server.chunkio.RegionsCubeStorage;
import io.github.opencubicchunks.cubicchunks.core.world.ICubeProviderInternal;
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
import java.util.function.Supplier;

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

    /** The world's cube storage when it is the owner's cubature:regions storage, else null. */
    static RegionsCubeStorage regionsStorage(World world) {
        if (!(((ICubicWorld) world).getCubeCache() instanceof ICubeProviderInternal.Server server)) return null;
        return server.getCubeIO() instanceof AsyncBatchingCubeIO io && io.getStorage() instanceof RegionsCubeStorage regions ? regions : null;
    }

    /** The records committed so far by the codec they were stored with (codec0, codec1, codec2); zeros for no storage. */
    private static Map<String, Long> codecs(dev.orthlib.storage.StorageGroup.Counters counters) {
        return counters == null ? Map.of("codec0", 0L, "codec1", 0L, "codec2", 0L)
            : Map.of("codec0", counters.committedCodec0(), "codec1", counters.committedCodec1(), "codec2", counters.committedCodec2());
    }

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

        var regions = side.equals("server") ? regionsStorage(world) : null;
        // Looked up in this world each time, so that no earlier world's storage can be counted for this one.
        var counted = new Counted(loadEvents, loadedCount, () -> side.equals("server") ? regionsStorage(world) : null);
        var preparationBefore = WorldProbeCounters.snapshot(regions);
        var storageBefore = regions == null ? null : regions.counters();
        var negative = new BlockPosition(-17, -17, -17);
        var upper = new BlockPosition(-17, -17 + 4096, -17);
        // Every preparation load asks for a cube this run has never had, so each is a new cube to generate, save and read back.
        var requested = new int[1];
        java.util.function.Function<BlockPosition, Cube> load = position -> { requested[0]++; return preparation.load(position); };
        Cube first = load.apply(negative);
        Cube second = load.apply(upper);
        var low = new BlockPosition(20000, cubic.getMinHeight(), 20000);
        var high = new BlockPosition(20000, cubic.getMaxHeight() - 1, 20000);
        load.apply(low);
        load.apply(high);
        for (int cubeY = -2; cubeY <= 1; cubeY++) {
            load.apply(new BlockPosition(20000, cubeY * 16, 20000));
            if (cubeY != -1) load.apply(new BlockPosition(20032, cubeY * 16, 20000));
            if (cubeY != -2) load.apply(new BlockPosition(20064, cubeY * 16, 20000));
        }
        if (side.equals("server")) {
            var preparationAfter = WorldProbeCounters.snapshot(regions);
            long cubes = requested[0];
            long generated = preparationAfter.get("generateCube") - preparationBefore.get("generateCube");
            long generatedColumns = preparationAfter.get("generateColumn") - preparationBefore.get("generateColumn");
            long reads = preparationAfter.get("storageReads") - preparationBefore.get("storageReads");
            long misses = preparationAfter.get("storageReadMisses") - preparationBefore.get("storageReadMisses");
            sink.check("world_generation_exercised", generated >= cubes && generatedColumns > 0,
                "Controlled fresh native preparation generated at least the " + cubes + " cubes it asked for, before the zero-delta windows");
            sink.check("world_regions_reads_exercised", regions != null && reads >= cubes && misses >= cubes,
                "Controlled fresh native preparation read the owner's cubature:regions storage at least once for each of its " + cubes
                    + " cubes, and found no value for them");
            sink.observed("preparationCounters", Map.of("before", preparationBefore, "after", preparationAfter));
            sink.observed("preparationCubes", cubes);
            // Save what the preparation generated, so that the committed-record counters have something to move for.
            // saveChunks(true) hands each dirty cube and column to the cube I/O on this thread; flush() takes the writer lock
            // (waiting for a round the I/O thread holds), writes every pending batch itself, and returns only when none is
            // left, so the counters read below include every round of this save. A failed round throws from flush.
            boolean saved = false;
            try {
                saved = ((CubeProviderServer) provider).saveChunks(true);
                ((ICubeProviderInternal.Server) provider).getCubeIO().flush();
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("The native storage did not accept the preparation's save", failure);
            }
            var storageAfter = regions == null ? null : regions.counters();
            long before = regions == null ? 0 : storageBefore.committedRecords();
            long after = regions == null ? 0 : storageAfter.committedRecords();
            sink.check("world_regions_writes_exercised", regions != null && saved && after - before >= cubes
                && storageAfter.corruptReads() == storageBefore.corruptReads() && storageAfter.refusedFiles() == storageBefore.refusedFiles(),
                "Saving the controlled preparation committed at least a record for each of its " + cubes
                    + " cubes to the owner's cubature:regions storage, with no corrupt or refused file");
            sink.observed("storageCounters", Map.of("committedRecordsBefore", before, "committedRecordsAfter", after,
                "committedCodecBefore", codecs(storageBefore), "committedCodecAfter", codecs(storageAfter)));
        }

        var air = capture("knownAir", observations, BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT,
            counted, windows);
        sink.check("world_known_air", value(air, negative) == Blocks.AIR.getDefaultState(), "Resident air remains a known immutable state");
        sink.check("world_negative_seam", first.getX() == -2 && first.getY() == -2 && first.getZ() == -2,
            "Negative coordinates select the cube below each -16 seam");
        world.setBlockState(new BlockPos(upper.x(), upper.y(), upper.z()), Blocks.STONE.getDefaultState(), 2);
        var upperValue = capture("y4096", observations, BlockVolume.cell(upper), WorldObservations.Limits.DEFAULT,
            counted, windows);
        sink.check("world_y4096_distinct", first != second && value(upperValue, upper) == Blocks.STONE.getDefaultState()
            && value(air, negative) == Blocks.AIR.getDefaultState(), "Y and Y+4096 use distinct native cubes and state");

        var missing = new BlockPosition(24000, -16000, 24000);
        sink.check("world_missing_cube", capture("missing", observations, BlockVolume.cell(missing), WorldObservations.Limits.DEFAULT,
            counted, windows) instanceof WorldObservations.Unavailable<?>, "Absent owner cube is unavailable");
        var completeVolume = new BlockVolume(20000, -20, 20000, 20001, 32, 20001);
        var complete = capture("complete52", observations, completeVolume, WorldObservations.Limits.DEFAULT, counted, windows);
        sink.check("world_complete_52", complete instanceof WorldObservations.Known<?> known && known.snapshot().values().size() == 52,
            "The complete 52-cell consumer footprint is resident");
        var middle = capture("middleGap", observations, new BlockVolume(20032, -20, 20000, 20033, 32, 20001),
            WorldObservations.Limits.DEFAULT, counted, windows);
        sink.check("world_middle_gap", middle instanceof WorldObservations.Unavailable<?> gap && gap.position().y() == -16,
            "A missing middle cube prevents complete capture");
        var lower = capture("lowerGap", observations, new BlockVolume(20064, -20, 20000, 20065, 32, 20001),
            WorldObservations.Limits.DEFAULT, counted, windows);
        sink.check("world_lower_gap", lower instanceof WorldObservations.Unavailable<?> gap && gap.position().y() == -20,
            "The four cells below the consumer reference remain inside admission");
        var upBefore = counters(counted);
        var up = observations.query(new VerticalQuery.Request(20032, -20, 20000, VerticalQuery.Direction.UP, 52),
            VerticalQuery.Limits.DEFAULT, state -> state == Blocks.STONE.getDefaultState(), () -> false);
        windows.add(Map.of("name", "queryUpGap", "before", upBefore, "after", counters(counted),
            "providerCalls", up.work().providerCalls()));
        sink.check("world_query_up_gap", up instanceof VerticalQuery.Unavailable<?> gap && gap.position().y() == -16
            && gap.completedCells() == 4 && gap.work().providerCalls() == 5 && gap.work().predicateCalls() == 4,
            "UP query stops at the missing middle cube after exactly four known nonmatching cells");
        var downBefore = counters(counted);
        var down = observations.query(new VerticalQuery.Request(20032, 31, 20000, VerticalQuery.Direction.DOWN, 52),
            VerticalQuery.Limits.DEFAULT, state -> state == Blocks.STONE.getDefaultState(), () -> false);
        windows.add(Map.of("name", "queryDownGap", "before", downBefore, "after", counters(counted),
            "providerCalls", down.work().providerCalls()));
        sink.check("world_query_down_gap", down instanceof VerticalQuery.Unavailable<?> gap && gap.position().y() == -1
            && gap.completedCells() == 32 && gap.work().providerCalls() == 33 && gap.work().predicateCalls() == 32,
            "DOWN query stops at the same missing cube after its own ordered known prefix");

        var facade = new WorldProbeFacade(cubic);
        var instrumented = CubatureObservations.create(new OwnerIdentity("orthlib_world_probe:counted", UUID.randomUUID()),
            facade, requireThread, () -> facade);
        var seam = instrumented.capture(completeVolume, WorldObservations.Limits.DEFAULT);
        sink.check("world_public_seam_counts", seam instanceof WorldObservations.Known<?>
            && facade.loadedLookups() == 104 && facade.forbiddenCalls() == 0,
            "Separate public facade delegates 104 loaded lookups to the actual provider for 52 cells; forbidden provider entry points throw");
        sink.observed("publicSeamCounts", Map.of("boundary", "Separate ICubicWorld facade; actual owner remains unmodified",
            "cells", 52, "loadedLookups", facade.loadedLookups(), "forbiddenProviderCalls", facade.forbiddenCalls()));
        sink.check("world_min_height", value(capture("minHeight", observations, BlockVolume.cell(low), WorldObservations.Limits.DEFAULT,
            counted, windows), low) == Blocks.AIR.getDefaultState(), "Minimum admitted Y is a native resident cell");
        sink.check("world_max_height", value(capture("maxHeight", observations, BlockVolume.cell(high), WorldObservations.Limits.DEFAULT,
            counted, windows), high) == Blocks.AIR.getDefaultState(), "Maximum admitted Y minus one is a native resident cell");
        var outside = capture("outside", observations, BlockVolume.cell(new BlockPosition(0, cubic.getMaxHeight(), 0)),
            WorldObservations.Limits.DEFAULT, counted, windows);
        sink.check("world_outside_zero_calls", outside instanceof WorldObservations.Outside<?> && outside.work().providerCalls() == 0,
            "Exclusive upper bound rejects before any provider read");
        var budget = capture("budget", observations, completeVolume, new WorldObservations.Limits(51, 51, 51), counted, windows);
        sink.check("world_budget_zero_calls", budget instanceof WorldObservations.Exhausted<?> && budget.work().providerCalls() == 0,
            "Insufficient whole-volume budget performs zero provider reads");

        world.setBlockState(new BlockPos(negative.x(), negative.y(), negative.z()), Blocks.DIRT.getDefaultState(), 2);
        var edited = capture("sameWorldEdit", observations, BlockVolume.cell(negative), WorldObservations.Limits.DEFAULT,
            counted, windows);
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
            counted, windows);
        sink.check("world_retired_world", retired instanceof WorldObservations.Stale<?> && retired.work().providerCalls() == 0,
            "Retiring the captured world rejects before owner reads");
        sink.observed("counterWindows", windows);
        sink.check("world_no_load_generation", windows.stream().allMatch(window -> window.get("before").equals(window.get("after"))),
            "Every observation window preserves storage/generation counters, cube-load events and loaded count where exposed");
    }

    static WorldObservations.Result<IBlockState> capture(String name, WorldObservations<IBlockState> observations,
            BlockVolume volume, WorldObservations.Limits limits, Counted counted,
            List<Map<String, Object>> windows) {
        var before = counters(counted);
        var result = observations.capture(volume, limits);
        var after = counters(counted);
        windows.add(Map.of("name", name, "before", before, "after", after, "providerCalls", result.work().providerCalls()));
        return result;
    }

    /** What each window counts: the load events and loaded cubes, and this world's own storage (null on a client). */
    record Counted(IntSupplier events, IntSupplier loaded, Supplier<RegionsCubeStorage> storage) {
    }

    static Map<String, Long> counters(Counted counted) {
        var counts = new LinkedHashMap<>(WorldProbeCounters.snapshot(counted.storage().get()));
        counts.put("cubeLoadEvents", (long) counted.events().getAsInt());
        counts.put("loadedCubeCount", (long) counted.loaded().getAsInt());
        return Map.copyOf(counts);
    }

    static IBlockState value(WorldObservations.Result<IBlockState> result, BlockPosition position) {
        return result instanceof WorldObservations.Known<IBlockState> known ? known.snapshot().at(position) : null;
    }
}
