package dev.orthlib.verification.coverage.surfaces.facade;

import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Explicit probe policy: coordinate-equal base substitution, radius-one reads,
 * 128 calls, owner thread, no nested delegate callback. It does not implement
 * GTCEu appearance connections and promises no bound on foreign callback time.
 * The recorded ThermalDynamics-derived FacadeBlockAccess is a behavior reference;
 * coordinate equality here is an explicit revised consumer policy, not its identity test.
 */
public final class BoundedFacadeView implements IBlockAccess {
    private final IBlockAccess world;
    private final BlockPos base;
    private final EnumFacing side;
    private final IBlockState state;
    private final Thread owner = Thread.currentThread();
    private boolean active;
    private int calls;

    public BoundedFacadeView(IBlockAccess world, BlockPos base, EnumFacing side, IBlockState state) {
        this.world = Objects.requireNonNull(world);
        this.base = Objects.requireNonNull(base).toImmutable();
        this.side = Objects.requireNonNull(side);
        this.state = Objects.requireNonNull(state);
    }

    public int calls() { return calls; }

    private <T> T read(BlockPos position, Supplier<T> callback) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong facade view owner");
        if (active) throw new IllegalStateException("Reentrant facade view callback");
        if (Math.abs((long) position.getX() - base.getX()) > 1
                || Math.abs((long) position.getY() - base.getY()) > 1
                || Math.abs((long) position.getZ() - base.getZ()) > 1) {
            throw new IllegalArgumentException("Facade callback outside radius-one footprint");
        }
        if (calls == 128) throw new IllegalStateException("Facade callback budget exhausted");
        calls++;
        active = true;
        try { return callback.get(); } finally { active = false; }
    }

    @Override public TileEntity getTileEntity(BlockPos pos) { return read(pos, () -> base.equals(pos) ? null : world.getTileEntity(pos)); }
    @Override public IBlockState getBlockState(BlockPos pos) { return read(pos, () -> base.equals(pos) ? state : world.getBlockState(pos)); }
    @Override public boolean isAirBlock(BlockPos pos) {
        return read(pos, () -> base.equals(pos) ? state.getBlock().isAir(state, this, base) : world.isAirBlock(pos));
    }
    @Override public int getCombinedLight(BlockPos pos, int minimum) {
        return read(pos, () -> {
            long outward = ((long) pos.getX() - base.getX()) * side.getXOffset()
                    + ((long) pos.getY() - base.getY()) * side.getYOffset()
                    + ((long) pos.getZ() - base.getZ()) * side.getZOffset();
            return world.getCombinedLight(outward < 0 ? base : pos, minimum);
        });
    }
    @Override public int getStrongPower(BlockPos pos, EnumFacing face) { return read(pos, () -> world.getStrongPower(pos, face)); }
    @Override public WorldType getWorldType() { return read(base, world::getWorldType); }
    @Override public Biome getBiome(BlockPos pos) { return read(pos, () -> world.getBiome(pos)); }
    @Override public boolean isSideSolid(BlockPos pos, EnumFacing face, boolean fallback) {
        return read(pos, () -> base.equals(pos) ? state.isSideSolid(this, base, face) : world.isSideSolid(pos, face, fallback));
    }
}
