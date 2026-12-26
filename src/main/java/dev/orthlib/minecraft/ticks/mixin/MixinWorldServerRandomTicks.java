package dev.orthlib.minecraft.ticks.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.orthlib.api.ticks.RandomTickPass;
import dev.orthlib.api.ticks.SectionPosition;
import dev.orthlib.api.world.BlockPosition;
import dev.orthlib.minecraft.ticks.RandomTickPassHolder;
import dev.orthlib.minecraft.ticks.RandomTicks;
import java.util.Random;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The vanilla adapter: reports each chunk section vanilla would random-tick, and each position it draws there,
 * to the world's pass. It never changes which sections vanilla visits or which positions it draws. An owner
 * that replaces this method (a cubic world) never reaches these points; its own adapter reports instead.
 */
@Mixin(WorldServer.class)
public abstract class MixinWorldServerRandomTicks implements RandomTickPassHolder {

    @Unique private @Nullable RandomTickPass<WorldServer, IBlockState> orthlib$pass;
    @Unique private boolean orthlib$sectionAdmitted;
    @Unique private boolean orthlib$suppressTick;

    @Override
    public @Nullable RandomTickPass<WorldServer, IBlockState> orthlib$randomTickPass() {
        return orthlib$pass;
    }

    @Override
    public void orthlib$randomTickPass(RandomTickPass<WorldServer, IBlockState> pass) {
        orthlib$pass = pass;
    }

    @WrapOperation(method = "updateBlocks", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;needsRandomTick()Z"))
    private boolean orthlib$section(ExtendedBlockStorage storage, Operation<Boolean> original, @Local Chunk chunk) {
        orthlib$sectionAdmitted = false;
        if (!original.call(storage)) return false;
        if (!RandomTicks.hasParticipants()) return true;
        var pass = RandomTicks.ownerPass((WorldServer) (Object) this);
        if (!pass.active()) return true;
        boolean admitted = pass.section(new SectionPosition(chunk.x, storage.getYLocation() >> 4, chunk.z));
        orthlib$sectionAdmitted = admitted;
        return admitted;
    }

    @WrapOperation(method = "updateBlocks", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/chunk/storage/ExtendedBlockStorage;get(III)Lnet/minecraft/block/state/IBlockState;"))
    private IBlockState orthlib$draw(ExtendedBlockStorage storage, int x, int y, int z, Operation<IBlockState> original,
            @Local Chunk chunk) {
        IBlockState state = original.call(storage, x, y, z);
        orthlib$suppressTick = false;
        if (orthlib$sectionAdmitted) {
            var position = new BlockPosition((chunk.x << 4) + x, storage.getYLocation() + y, (chunk.z << 4) + z);
            orthlib$suppressTick = !RandomTicks.ownerPass((WorldServer) (Object) this).draw(position, state);
        }
        return state;
    }

    @WrapWithCondition(method = "updateBlocks", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/block/Block;randomTick(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;Ljava/util/Random;)V"))
    private boolean orthlib$tick(Block block, World world, BlockPos pos, IBlockState state, Random random) {
        boolean tick = !orthlib$suppressTick;
        orthlib$suppressTick = false;
        return tick;
    }
}
