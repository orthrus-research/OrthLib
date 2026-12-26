package dev.orthlib.minecraft.appearance;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * Which layers a block draws in at one position, where its state cannot say. A {@code Block} implements it. Added in
 * render interface 1.2, which is not final until the first OrthLib release that names it. A dedicated server loads it,
 * and OrthLib never calls it there.
 *
 * <p>The block's answers by state ({@code canRenderInLayer} and a declared layer's membership) stay and must allow
 * every layer it may draw in anywhere. This one can only remove from them. Providers call {@link #narrowed}, never
 * {@link #narrowLayers}.
 *
 * <p><b>Threads and purity.</b> It is called on any thread, concurrently. It is pure, fast and takes no lock.
 *
 * <p><b>Data.</b> It reads the same data as the block's quads. After a change the mod publishes it, then calls
 * {@code World.markBlockRangeForRenderUpdate} on the client thread.
 *
 * <p><b>Actual state.</b> A block whose quads are asked with a different state than its stored one (it overrides
 * {@code getActualState}) must answer for the stored state or leave the interface out.
 */
public interface LayersByPosition {

    /**
     * Removes the layers this block draws nothing in at {@code pos}. One left in needlessly costs time; one removed
     * wrongly loses geometry. No layer is being meshed now: do not ask for Forge's layer or {@code isCurrent}.
     *
     * @param world the provider's snapshot, never a {@code World}
     * @param pos this block; may be mutable, do not keep it
     * @param state its stored state, neither actual nor extended
     * @param layers what its state allows and the provider draws; valid during this call only
     */
    void narrowLayers(IBlockAccess world, BlockPos pos, IBlockState state, LayerSet layers);

    /**
     * The one guarded way to ask. Bit {@code i} is the game layer of ordinal {@code i}, other mods' included; bit
     * {@code 32 + i} is declared layer {@code i} of {@code scratch}'s list. Answers {@code allowed} if the block does
     * not implement this or throws, which is reported once for that block. Errors propagate. Any thread, with a
     * {@code scratch} no other thread is using.
     *
     * <p>Providers call this inside their own providing scope, so a question such as {@code gameLayerFor} answers as
     * it does while the block is meshed. This is a rule for providers.
     */
    static long narrowed(IBlockAccess world, BlockPos pos, IBlockState state, long allowed, LayerSet scratch) {
        if (!(state.getBlock() instanceof LayersByPosition block)) return allowed;
        scratch.bits = allowed;
        try {
            block.narrowLayers(world, pos, state, scratch);
            return scratch.bits;
        } catch (Exception failure) {
            LayerFailures.report(state.getBlock(), failure);
            return allowed; // never a half-finished answer
        }
    }
}
