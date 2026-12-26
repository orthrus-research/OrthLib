package dev.orthlib.integration.cubature;

import static org.junit.jupiter.api.Assertions.*;

import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.world.ICubeProvider;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;

final class CubatureCubeLinkTest {

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    /** Every other owner operation throws, so a lookup that could load or create something fails the test. */
    @Test
    void onlyLoadedCubesAreLookedInto() {
        var position = new BlockPos(-17, 4801, 95);
        var tile = new TileEntity() { };
        var cube = proxy(ICube.class, (p, method, arguments) -> {
            if (method.getName().equals("getTileEntityMap")) return Map.of(position, tile);
            throw new UnsupportedOperationException(method.getName());
        });
        var provider = proxy(ICubeProvider.class, (p, method, arguments) -> {
            if (method.getName().equals("getLoadedCube") && arguments.length == 3) {
                return List.of(arguments).equals(List.of(-2, 300, 5)) ? cube : null;
            }
            throw new UnsupportedOperationException(method.getName());
        });
        var world = proxy(ICubicWorld.class, (p, method, arguments) -> {
            if (method.getName().equals("getCubeCache")) return provider;
            throw new UnsupportedOperationException(method.getName());
        });
        assertSame(tile, CubatureCubeLink.loadedTileEntity(world, position));
        assertNull(CubatureCubeLink.loadedTileEntity(world, position.up()));
        assertNull(CubatureCubeLink.loadedTileEntity(world, position.up(16)));
    }
}
