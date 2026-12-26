package dev.orthlib.minecraft.updates;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import org.jspecify.annotations.Nullable;

/** What OrthLib's Cubature adapter tells about cubic worlds. For that adapter only; it is no part of the API. */
public interface CubeLink {

    boolean isCubic(WorldServer world);

    /** Of a cubic world. Loads nothing. */
    @Nullable TileEntity loadedTileEntity(WorldServer world, BlockPos position);

    /** Whether the cube has been sent to the player, who still has it. */
    boolean hasCube(WorldServer world, EntityPlayerMP player, int cubeX, int cubeY, int cubeZ);
}
