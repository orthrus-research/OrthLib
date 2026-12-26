package dev.orthlib.client.render;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * A mod's rule for whether one block's face joins a neighbor in a connected texture. Declare it with
 * {@link RenderInterface#declareConnectionRule}. Added in interface version 1.2, which is not final until the first
 * OrthLib release that names it. Client side only.
 *
 * <p><b>Threads and purity.</b> It is called on any thread, concurrently. It is pure, fast and does not block. An
 * answer may be cached within one cube build, never longer. After a change it reads, the mod calls
 * {@code World.markBlockRangeForRenderUpdate(pos, pos)} on the client thread.
 *
 * <p><b>Reach.</b> {@code world} is the provider's snapshot, never a {@code World}. A rule reads it at {@code pos}
 * and {@code other} only. {@code getTileEntity} returns the live object, or null, or one of another type. Read only
 * one field that the mod publishes as a volatile reference to an immutable value.
 *
 * <p><b>One-sided.</b> {@code pos} is always the block whose face is drawn. The reverse is never asked for that face,
 * and no answer is reused swapped. For a seamless pair, make the rule symmetric.
 *
 * <p><b>Corners.</b> A diagonal neighbor is asked only when both sides join. Do not rely on being asked.
 *
 * <p><b>Failure.</b> A rule that throws answers false. It is reported once and stays live. Errors propagate. A closed
 * rule may still be called by builds in progress.
 */
@FunctionalInterface
public interface ConnectionRule {

    /**
     * Whether the face of {@code pos} joins {@code other}.
     *
     * @param world the provider's snapshot
     * @param pos the block whose face is drawn
     * @param state what {@code pos} shows on that face; read the stored state from {@code world}
     * @param other one of the 26 positions around {@code pos}
     * @param otherState what {@code other} shows on that face
     * @param face the side the drawn face looks out of, the same for every question of that face
     */
    boolean joins(IBlockAccess world, BlockPos pos, IBlockState state, BlockPos other, IBlockState otherState,
            EnumFacing face);
}
