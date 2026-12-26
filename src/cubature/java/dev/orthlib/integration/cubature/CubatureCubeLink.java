package dev.orthlib.integration.cubature;

import dev.orthlib.minecraft.updates.CubeLink;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorld;
import io.github.opencubicchunks.cubicchunks.api.world.ICubicWorldServer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import org.jspecify.annotations.Nullable;

/** Tells OrthLib's chunk updates about cubes: Cubature sends, and players have, cubes and not columns. */
final class CubatureCubeLink implements CubeLink {

    @Override
    public boolean isCubic(WorldServer world) {
        return ((ICubicWorld) world).isCubicWorld();
    }

    @Override
    public @Nullable TileEntity loadedTileEntity(WorldServer world, BlockPos position) {
        return loadedTileEntity((ICubicWorld) world, position);
    }

    static @Nullable TileEntity loadedTileEntity(ICubicWorld world, BlockPos position) {
        var cube = world.getCubeCache().getLoadedCube(
            position.getX() >> 4, position.getY() >> 4, position.getZ() >> 4);
        return cube == null ? null : cube.getTileEntityMap().get(position);
    }

    @Override
    public boolean hasCube(WorldServer world, EntityPlayerMP player, int cubeX, int cubeY, int cubeZ) {
        return ((ICubicWorldServer) world).isPlayerWatchingCube(player, cubeX, cubeY, cubeZ);
    }
}
