package dev.orthlib.integration.cubature;

import static org.junit.jupiter.api.Assertions.*;

import dev.orthlib.api.ticks.ParticipantKey;
import dev.orthlib.api.ticks.PassIdentity;
import dev.orthlib.api.ticks.RandomTickParticipant;
import dev.orthlib.api.ticks.RandomTickPass;
import dev.orthlib.api.ticks.RandomTickRegistry;
import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

final class CubatureRandomTicksTest {

    private static final IBlockState STATE = (IBlockState) Proxy.newProxyInstance(IBlockState.class.getClassLoader(),
        new Class<?>[] {IBlockState.class}, (p, m, a) -> m.getName().equals("toString") ? "state" : null);

    private static ICube cube(int x, int y, int z) {
        return (ICube) Proxy.newProxyInstance(ICube.class.getClassLoader(), new Class<?>[] {ICube.class}, (p, m, a) -> switch (m.getName()) {
            case "getX" -> x;
            case "getY" -> y;
            case "getZ" -> z;
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }

    private static CubatureRandomTicks<String> listener(RandomTickRegistry<String, IBlockState> registry) {
        var pass = RandomTickPass.open(registry, "fixture", new PassIdentity(1, 0, 20), () -> {});
        return new CubatureRandomTicks<>(world -> pass);
    }

    @Test
    void withoutParticipantsEveryCubeAndDrawPasses() {
        var listener = listener(new RandomTickRegistry<>());
        assertTrue(listener.admitCube(null, cube(0, 0, 0)));
        assertTrue(listener.onDraw(null, cube(0, 0, 0), new BlockPos(1, 2, 3), STATE));
    }

    @Test
    void cubesAreSectionsAndDrawsKeepTheirFullCoordinates() {
        var registry = new RandomTickRegistry<String, IBlockState>();
        var sections = new ArrayList<SectionPosition>();
        var draws = new ArrayList<BlockPosition>();
        registry.register(RandomTickParticipant.<String, IBlockState>builder(new ParticipantKey("orthlib_test:probe"))
            .policy((w, s) -> sections.add(s))
            .draws((w, p, s, stream) -> { draws.add(p); return p.y() % 2 == 0; }).build());
        var listener = listener(registry);
        var cube = cube(-2, 300, 5);
        assertTrue(listener.admitCube(null, cube));
        assertTrue(listener.onDraw(null, cube, new BlockPos(-17, 4800, 95), STATE));
        assertFalse(listener.onDraw(null, cube, new BlockPos(-32, 4815, 80), STATE));
        assertEquals(List.of(new SectionPosition(-2, 300, 5)), sections);
        assertEquals(List.of(new BlockPosition(-17, 4800, 95), new BlockPosition(-32, 4815, 80)), draws);
    }

    @Test
    void aDeniedCubeGetsNoDrawReports() {
        var registry = new RandomTickRegistry<String, IBlockState>();
        var draws = new ArrayList<BlockPosition>();
        registry.register(RandomTickParticipant.<String, IBlockState>builder(new ParticipantKey("orthlib_test:planets"))
            .policy((w, s) -> s.y() < 0)
            .draws((w, p, s, stream) -> draws.add(p)).build());
        var listener = listener(registry);
        assertFalse(listener.admitCube(null, cube(0, 3, 0)));
        assertTrue(listener.onDraw(null, cube(0, 3, 0), new BlockPos(0, 48, 0), STATE));
        assertTrue(listener.admitCube(null, cube(0, -1, 0)));
        assertTrue(listener.onDraw(null, cube(0, -1, 0), new BlockPos(0, -1, 0), STATE));
        assertEquals(List.of(new BlockPosition(0, -1, 0)), draws);
    }
}
