package dev.orthlib.verification.render;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.LinkedHashMap;
import java.util.Map;

/** Finite fixture data; no World, chunk provider, tile lookup or loading authority. */
final class FiniteBlockView implements IBlockAccess {
    private static final int RADIUS = 4;
    private static final int MAX_READS = 4096;
    private final BlockPos origin;
    private final Thread thread = Thread.currentThread();
    private final Map<String, Integer> reads = new LinkedHashMap<>();
    private int total;
    private int maximumDistance;

    FiniteBlockView(BlockPos origin) {
        this.origin = origin.toImmutable();
    }

    private void read(String kind, BlockPos position) {
        if (Thread.currentThread() != thread) throw new IllegalStateException("Fixture view used from another thread");
        long distance = Math.max(Math.abs((long) position.getX() - origin.getX()),
            Math.max(Math.abs((long) position.getY() - origin.getY()), Math.abs((long) position.getZ() - origin.getZ())));
        if (distance > RADIUS || ++total > MAX_READS) throw new IllegalStateException("Native model exceeded fixture read footprint");
        maximumDistance = Math.max(maximumDistance, (int) distance);
        reads.merge(kind, 1, Integer::sum);
    }

    @Override public TileEntity getTileEntity(BlockPos position) {
        read("tile", position);
        return null;
    }

    @Override public int getCombinedLight(BlockPos position, int minimumBlockLight) {
        read("light", position);
        int sky = Math.clamp(12 + position.getX() - origin.getX(), 0, 15) * 16;
        int block = Math.clamp(Math.max(minimumBlockLight, 6 + position.getY() - origin.getY()
            + position.getZ() - origin.getZ()), 0, 15) * 16;
        return sky << 16 | block;
    }

    @Override public IBlockState getBlockState(BlockPos position) {
        read("state", position);
        int x = position.getX() - origin.getX();
        int y = position.getY() - origin.getY();
        int z = position.getZ() - origin.getZ();
        // An asymmetric, translation-invariant neighborhood exercises native AO.
        return ((x == 0 && y == 0 && z == 0) || y < 0 || (x < 0 && z == 0))
            ? Blocks.STONE.getDefaultState() : Blocks.AIR.getDefaultState();
    }

    @Override public boolean isAirBlock(BlockPos position) {
        read("air", position);
        return getBlockState(position).getBlock() == Blocks.AIR;
    }

    @Override public Biome getBiome(BlockPos position) {
        read("biome", position);
        return Biomes.PLAINS;
    }

    @Override public int getStrongPower(BlockPos position, EnumFacing direction) {
        read("power", position);
        return 0;
    }

    @Override public WorldType getWorldType() {
        read("worldType", origin);
        return WorldType.DEFAULT;
    }

    @Override public boolean isSideSolid(BlockPos position, EnumFacing side, boolean defaultValue) {
        read("solid", position);
        return getBlockState(position).isFullCube();
    }

    Map<String, Object> snapshot() {
        return Map.of("total", total, "maximumChebyshevDistance", maximumDistance,
            "radiusLimit", RADIUS, "callLimit", MAX_READS, "calls", Map.copyOf(reads),
            "worldOrProviderAttached", false);
    }

    int reads() { return total; }
}
