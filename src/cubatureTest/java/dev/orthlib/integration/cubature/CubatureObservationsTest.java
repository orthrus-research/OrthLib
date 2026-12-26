package dev.orthlib.integration.cubature;

import dev.orthlib.api.ownership.OwnerIdentity;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.api.world.BlockVolume;
import dev.orthlib.api.world.VerticalQuery;
import dev.orthlib.api.world.WorldObservations;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubeProvider;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import net.minecraft.block.state.IBlockState;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class CubatureObservationsTest {
    private static final WorldObservations.Limits LIMITS = new WorldObservations.Limits(64, 64, 64);
    private static final OwnerIdentity IDENTITY = new OwnerIdentity("orthlib:fixture", UUID.randomUUID());

    @Test
    void negativeSeamsAndHeightSeparatedBy4096RemainDistinctWithoutLoading() {
        var fixture = new Fixture();
        var service = fixture.service();
        int[] coordinates = {-17, -16, -1, 0, 15, 16};
        for (int coordinate : coordinates) {
            var low = new BlockPosition(coordinate, -17, coordinate);
            var high = new BlockPosition(coordinate, 4079, coordinate);
            IBlockState lowState = state("low" + coordinate);
            IBlockState highState = state("high" + coordinate);
            fixture.put(low, lowState);
            fixture.put(high, highState);
            assertSame(lowState, known(service.capture(BlockVolume.cell(low), LIMITS)).snapshot().at(low));
            assertSame(highState, known(service.capture(BlockVolume.cell(high), LIMITS)).snapshot().at(high));
        }
        assertEquals(24, fixture.loadedLookups);
        assertEquals(12, fixture.stateReads);
    }

    @Test
    void fullIntegerCoordinatesDoNotUsePackedPositionIdentity() {
        var fixture = new Fixture();
        var position = new BlockPosition(Integer.MAX_VALUE, 17, Integer.MIN_VALUE);
        IBlockState expected = state("extreme");
        fixture.put(position, expected);
        assertSame(expected, known(fixture.service().capture(BlockVolume.cell(position), LIMITS)).snapshot().at(position));
        assertEquals(new CubeKey(Integer.MAX_VALUE >> 4, 1, Integer.MIN_VALUE >> 4), fixture.lastLookup);
    }

    @Test
    void residentAirIsKnownAndAbsentPlaceholderAndRetiredCubesStayUnavailable() {
        var fixture = new Fixture();
        var point = new BlockPosition(-1, -1, -1);
        var volume = BlockVolume.cell(point);
        var service = fixture.service();
        assertEquals(WorldObservations.MissingReason.ABSENT, unavailable(service.capture(volume, LIMITS)).reason());
        var cube = fixture.put(point, state("air"));
        assertSame(cube.state, known(service.capture(volume, LIMITS)).snapshot().at(point));
        cube.contains = false;
        assertEquals(WorldObservations.MissingReason.PLACEHOLDER, unavailable(service.capture(volume, LIMITS)).reason());
        cube.contains = true;
        cube.loaded = false;
        assertEquals(WorldObservations.MissingReason.NOT_READY, unavailable(service.capture(volume, LIMITS)).reason());
        assertEquals(1, fixture.stateReads);
    }

    @Test
    void complete52CellFootprintRejectsAMissingMiddleOrLowerCube() {
        var fixture = new Fixture();
        var volume = new BlockVolume(0, -4, 0, 1, 48, 1);
        for (int y : new int[]{-4, 0, 16, 32}) fixture.put(new BlockPosition(0, y, 0), state("resident" + y));
        var service = fixture.service();
        assertEquals(52, known(service.capture(volume, LIMITS)).snapshot().values().size());
        fixture.cubes.remove(new CubeKey(0, 1, 0));
        fixture.loadedLookups = 0;
        var middle = unavailable(service.capture(volume, LIMITS));
        assertEquals(new BlockPosition(0, 16, 0), middle.position());
        assertEquals(21, middle.work().providerCalls());
        assertEquals(41, fixture.loadedLookups);
        fixture.cubes.remove(new CubeKey(0, -1, 0));
        fixture.loadedLookups = 0;
        assertEquals(new BlockPosition(0, -4, 0), unavailable(service.capture(volume, LIMITS)).position());
        assertEquals(1, fixture.loadedLookups);
    }

    @Test
    void orderedUpAndDownQueriesNeverMatchBeyondAnUnavailablePrefix() {
        for (var direction : VerticalQuery.Direction.values()) {
            var fixture = new Fixture();
            IBlockState air = state("air");
            IBlockState solid = state("solid");
            int referenceY = direction == VerticalQuery.Direction.UP ? 0 : 47;
            int targetY = direction == VerticalQuery.Direction.UP ? 32 : 15;
            fixture.put(new BlockPosition(0, referenceY, 0), air);
            fixture.put(new BlockPosition(0, targetY, 0), solid);
            var result = fixture.service().query(new VerticalQuery.Request(0, referenceY, 0, direction, 33),
                new VerticalQuery.Limits(33, 33, 33), value -> value == solid, () -> false);
            var gap = assertInstanceOf(VerticalQuery.Unavailable.class, result);
            assertEquals(direction == VerticalQuery.Direction.UP ? 16 : 31, gap.position().y());
            assertEquals(16, gap.completedCells());
            assertEquals(17, gap.work().providerCalls());
            assertEquals(16, gap.work().predicateCalls());
            assertEquals(33, fixture.loadedLookups);
            assertEquals(16, fixture.stateReads);
        }
    }

    @Test
    void repeatedObservationsSeeOrdinaryEditsAndCubeReplacementWithoutAWorldRevision() {
        var fixture = new Fixture();
        var point = new BlockPosition(0, 0, 0);
        var volume = BlockVolume.cell(point);
        var cube = fixture.put(point, state("before"));
        var service = fixture.service();
        var historical = known(service.capture(volume, LIMITS));
        IBlockState edited = state("edited");
        cube.state = edited;
        assertSame(edited, known(service.capture(volume, LIMITS)).snapshot().at(point));
        assertNotSame(edited, historical.snapshot().at(point));
        var replacement = fixture.put(point, state("replacement"));
        assertSame(replacement.state, known(service.capture(volume, LIMITS)).snapshot().at(point));
    }

    @Test
    void cubeReplacementOrRetirementDuringReadRejectsTheResult() {
        var fixture = new Fixture();
        var point = new BlockPosition(0, 0, 0);
        var first = fixture.put(point, state("first"));
        var service = fixture.service();
        first.afterRead = () -> fixture.put(point, state("replacement"));
        assertEquals(WorldObservations.MissingReason.NOT_READY,
            unavailable(service.capture(BlockVolume.cell(point), LIMITS)).reason());
        var second = fixture.cubes.get(CubeKey.of(point));
        second.afterRead = () -> second.loaded = false;
        assertEquals(WorldObservations.MissingReason.NOT_READY,
            unavailable(service.capture(BlockVolume.cell(point), LIMITS)).reason());
    }

    @Test
    void worldRetirementReplacementProviderReplacementAndDomainChangeBecomeStale() {
        var fixture = new Fixture();
        var point = new BlockPosition(0, 0, 0);
        var cube = fixture.put(point, state("native"));
        var service = fixture.service();
        cube.afterRead = () -> fixture.current = null;
        assertInstanceOf(WorldObservations.Stale.class, service.capture(BlockVolume.cell(point), LIMITS));
        fixture.current = new Fixture().world;
        assertInstanceOf(WorldObservations.Stale.class, service.capture(BlockVolume.cell(point), LIMITS));
        fixture.current = fixture.world;
        fixture.provider = new Fixture().provider;
        assertInstanceOf(WorldObservations.Stale.class, service.capture(BlockVolume.cell(point), LIMITS));
        var changedBounds = new Fixture();
        var boundsService = changedBounds.service();
        changedBounds.maxY = 16;
        assertInstanceOf(WorldObservations.Stale.class, boundsService.capture(BlockVolume.cell(point), LIMITS));
    }

    @Test
    void outsideDomainAndBudgetRejectionDoNoNativeProviderWork() {
        var fixture = new Fixture();
        var service = fixture.service();
        assertInstanceOf(WorldObservations.Outside.class,
            service.capture(BlockVolume.cell(new BlockPosition(0, fixture.maxY, 0)), LIMITS));
        assertInstanceOf(WorldObservations.Exhausted.class,
            service.capture(new BlockVolume(0, 0, 0, 1, 52, 1), new WorldObservations.Limits(51, 64, 64)));
        assertEquals(0, fixture.loadedLookups);
        assertEquals(0, fixture.stateReads);
    }

    @Test
    void wrongThreadIsRejectedBeforeOwnerAccessAndNonCubicWorldIsRejected() {
        var fixture = new Fixture();
        fixture.correctThread = false;
        assertThrows(IllegalStateException.class, fixture::service);
        assertEquals(0, fixture.worldCalls);
        fixture.correctThread = true;
        var service = fixture.service();
        int calls = fixture.worldCalls;
        fixture.correctThread = false;
        assertThrows(IllegalStateException.class, () -> service.capture(BlockVolume.cell(new BlockPosition(0, 0, 0)), LIMITS));
        assertEquals(calls, fixture.worldCalls);
        fixture.correctThread = true;
        fixture.cubic = false;
        assertThrows(IllegalArgumentException.class, fixture::service);
        assertEquals(0, fixture.loadedLookups);
    }

    @Test
    void ownerFailurePropagatesAndDoesNotPoisonTheNextCapture() {
        var fixture = new Fixture();
        var point = new BlockPosition(0, 0, 0);
        var cube = fixture.put(point, state("native"));
        var service = fixture.service();
        var failure = new IllegalStateException("fixture owner failure");
        cube.afterRead = () -> { throw failure; };
        assertSame(failure, assertThrows(IllegalStateException.class, () -> service.capture(BlockVolume.cell(point), LIMITS)));
        cube.afterRead = () -> {};
        assertSame(cube.state, known(service.capture(BlockVolume.cell(point), LIMITS)).snapshot().at(point));
    }

    @SuppressWarnings("unchecked")
    private static WorldObservations.Known<IBlockState> known(WorldObservations.Result<IBlockState> result) {
        return (WorldObservations.Known<IBlockState>) assertInstanceOf(WorldObservations.Known.class, result);
    }

    @SuppressWarnings("unchecked")
    private static WorldObservations.Unavailable<IBlockState> unavailable(WorldObservations.Result<IBlockState> result) {
        return (WorldObservations.Unavailable<IBlockState>) assertInstanceOf(WorldObservations.Unavailable.class, result);
    }

    private static IBlockState state(String description) {
        return (IBlockState) Proxy.newProxyInstance(IBlockState.class.getClassLoader(), new Class<?>[]{IBlockState.class},
            (proxy, method, arguments) -> {
                if (method.getName().equals("toString")) return description;
                throw new AssertionError("Observation invoked a foreign state callback: " + method);
            });
    }

    private record CubeKey(int x, int y, int z) {
        static CubeKey of(BlockPosition position) { return new CubeKey(position.x() >> 4, position.y() >> 4, position.z() >> 4); }
    }

    private static final class Fixture {
        final Map<CubeKey, CubeState> cubes = new HashMap<>();
        int loadedLookups;
        int stateReads;
        int worldCalls;
        int maxY = 8192;
        boolean correctThread = true;
        boolean cubic = true;
        CubeKey lastLookup;
        ICubeProvider provider;
        final ICubicWorld world;
        ICubicWorld current;

        Fixture() {
            provider = (ICubeProvider) Proxy.newProxyInstance(ICubeProvider.class.getClassLoader(), new Class<?>[]{ICubeProvider.class},
                (proxy, method, arguments) -> {
                    if (!method.getName().equals("getLoadedCube") || arguments.length != 3) {
                        throw new AssertionError("Forbidden native provider call: " + method);
                    }
                    loadedLookups++;
                    lastLookup = new CubeKey((int) arguments[0], (int) arguments[1], (int) arguments[2]);
                    CubeState cube = cubes.get(lastLookup);
                    return cube == null ? null : cube.api;
                });
            world = (ICubicWorld) Proxy.newProxyInstance(ICubicWorld.class.getClassLoader(), new Class<?>[]{ICubicWorld.class},
                (proxy, method, arguments) -> {
                    worldCalls++;
                    return switch (method.getName()) {
                        case "isCubicWorld" -> cubic;
                        case "getCubeCache" -> provider;
                        case "getMinHeight" -> -8192;
                        case "getMaxHeight" -> maxY;
                        default -> throw new AssertionError("Forbidden world call: " + method);
                    };
                });
            current = world;
        }

        WorldObservations<IBlockState> service() {
            return CubatureObservations.create(IDENTITY, world, () -> {
                if (!correctThread) throw new IllegalStateException("Wrong thread");
            }, () -> current);
        }

        CubeState put(BlockPosition position, IBlockState state) {
            var cube = new CubeState(this, state);
            cubes.put(CubeKey.of(position), cube);
            return cube;
        }
    }

    private static final class CubeState {
        final ICube api;
        boolean contains = true;
        boolean loaded = true;
        IBlockState state;
        Runnable afterRead = () -> {};

        CubeState(Fixture fixture, IBlockState state) {
            this.state = state;
            api = (ICube) Proxy.newProxyInstance(ICube.class.getClassLoader(), new Class<?>[]{ICube.class},
                (proxy, method, arguments) -> {
                    return switch (method.getName()) {
                        case "containsBlockPos" -> contains;
                        case "isCubeLoaded" -> loaded;
                        case "getBlockState" -> {
                            assertEquals(3, arguments.length);
                            fixture.stateReads++;
                            IBlockState value = this.state;
                            afterRead.run();
                            yield value;
                        }
                        default -> throw new AssertionError("Forbidden cube call: " + method);
                    };
                });
        }
    }
}
