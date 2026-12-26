package dev.orthlib.minecraft.updates;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Sends the updates of many tile entities together: to each player one packet per world tick, with every chunk they have
 * that changed. A chunk is a cube in a cubic world and a column in any other.
 */
public final class ChunkUpdates {

    private ChunkUpdates() {
    }

    /**
     * Whether OrthLib sends updates in this world. If not, a tile entity sends its own, as with
     * {@code World.notifyBlockUpdate}. The answer for a world never changes.
     *
     * <p>False on a client, for a world that is no {@code WorldServer}, and wherever Cubature is installed without
     * OrthLib's adapter for it ({@code orthlib_cubature}), since OrthLib then cannot tell who has a cube.
     */
    public static boolean serves(World world) {
        return ChunkUpdateService.serves(world);
    }

    /**
     * Says that the {@link ChunkUpdating} tile entity at a position has updates. What it has at the start of the world's
     * next tick is sent at the end of that tick, after the game's own block and chunk packets. Marking again before then
     * changes nothing.
     *
     * <p>Only a position is kept: if there is no such tile entity by then, or its chunk is not loaded, nothing is sent.
     * No chunk is ever loaded for it.
     *
     * @return false if the mark was refused: the world is not served, the position is outside it, or the caller is not on
     *     the server thread, which is also logged
     */
    public static boolean mark(World world, BlockPos position) {
        return ChunkUpdateService.mark(world, position);
    }
}
