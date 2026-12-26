package dev.orthlib.minecraft.appearance;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.jspecify.annotations.Nullable;

/**
 * What a block shows on a face, for connected textures. A {@code Block} implements it. Added in render interface 1.2,
 * which is not final until the first OrthLib release that names it. A dedicated server loads it, and OrthLib never
 * calls it there.
 *
 * <p>Providers and rules call {@link #shown}, never {@link #appearance}.
 *
 * <p><b>The answer is half the job.</b> It makes the neighbors join. For the block's own face to join too, the quad
 * its model draws there must carry the sprite of the block shown, cover the whole face of the cell and show the whole
 * sprite. A provider draws any other quad as the model made it, so that face keeps its own frame.
 *
 * <p><b>Threads and purity.</b> It is called on any thread, concurrently. It is pure, fast and does not block. An
 * answer may be cached within one cube build, never longer. After a change it reads, the mod calls
 * {@code World.markBlockRangeForRenderUpdate(pos, pos)} on the client thread.
 *
 * <p><b>Reach.</b> {@code world} is the provider's snapshot, never a {@code World}. It reads it at {@code pos} and
 * {@code queryPos} only. {@code getTileEntity} returns the live object, or null, or one of another type. Read only one
 * field that the mod publishes as a volatile reference to an immutable value.
 *
 * <p><b>One step.</b> The answer is never asked for its own appearance. Where it differs from the stored state, the
 * provider's block word reads 0.
 */
public interface BlockAppearance {

    /**
     * What this block shows on {@code face}.
     *
     * @param world the provider's snapshot
     * @param pos this block
     * @param state its stored state
     * @param face the side the drawn face looks out of
     * @param queryPos the block whose face asks, or {@code null} when this block's own face asks
     * @param queryState the state the asking block shows on that face; its stored state can be read from {@code world}
     *     at {@code queryPos}. {@code null} when this block's own face asks: {@code queryPos} and {@code queryState}
     *     are always both null or both given
     * @return the state shown; {@code state} for no change
     */
    IBlockState appearance(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
            @Nullable BlockPos queryPos, @Nullable IBlockState queryState);

    /**
     * The one guarded way to ask what a block shows: {@code state} if its block does not implement this interface, and
     * otherwise the block's {@link #appearance}. An appearance that throws or returns null answers {@code state}, and
     * is reported once for that block. Errors propagate. Any thread.
     */
    static IBlockState shown(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
            @Nullable BlockPos queryPos, @Nullable IBlockState queryState) {
        if (!(state.getBlock() instanceof BlockAppearance source)) return state;
        try {
            IBlockState shown = source.appearance(world, pos, state, face, queryPos, queryState);
            if (shown != null) return shown;
            AppearanceFailures.report(state.getBlock(), "returned null", null);
        } catch (Exception failure) {
            AppearanceFailures.report(state.getBlock(), "threw", failure);
        }
        return state;
    }
}
