package dev.orthlib.minecraft.ticks;

import dev.orthlib.api.ticks.RandomTickPass;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.WorldServer;
import org.jspecify.annotations.Nullable;

/**
 * Internal: OrthLib's WorldServer Mixin keeps each world's latest pass on the world itself, so the pass lives
 * and dies with it and no static map outlives an unloaded world. Mods use {@link RandomTicks}.
 */
public interface RandomTickPassHolder {
    @Nullable RandomTickPass<WorldServer, IBlockState> orthlib$randomTickPass();

    void orthlib$randomTickPass(RandomTickPass<WorldServer, IBlockState> pass);
}
