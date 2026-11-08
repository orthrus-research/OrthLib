package dev.orthlib.verification.world;

import io.github.opencubicchunks.cubicchunks.api.util.Box;
import io.github.opencubicchunks.cubicchunks.api.world.ICube;
import io.github.opencubicchunks.cubicchunks.api.worldgen.CubePrimer;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubeGenerator;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;

import java.util.Arrays;
import java.util.List;

/** Flat spawn floor with empty test columns; all generation enters counted public methods. */
final class WorldProbeGenerator implements ICubeGenerator {
    @Override public CubePrimer generateCube(int x, int y, int z) {
        return generateCube(x, y, z, new CubePrimer());
    }

    @Override public CubePrimer generateCube(int x, int y, int z, CubePrimer primer) {
        WorldProbeCounters.GENERATE_CUBE.incrementAndGet();
        primer.reset();
        if (y == 3) for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++)
                primer.setBlockState(localX, 15, localZ, Blocks.STONE.getDefaultState());
        }
        return primer;
    }

    @Override public void generateColumn(Chunk column) {
        WorldProbeCounters.GENERATE_COLUMN.incrementAndGet();
        Arrays.fill(column.getBiomeArray(), (byte) Biome.getIdForBiome(Biomes.PLAINS));
    }

    @Override public void populate(ICube cube) { WorldProbeCounters.POPULATE.incrementAndGet(); }
    @Override public Box getFullPopulationRequirements(ICube cube) { return NO_REQUIREMENT; }
    @Override public Box getPopulationPregenerationRequirements(ICube cube) { return NO_REQUIREMENT; }
    @Override public void recreateStructures(ICube cube) { }
    @Override public void recreateStructures(Chunk column) { }
    @Override public List<Biome.SpawnListEntry> getPossibleCreatures(EnumCreatureType type, BlockPos pos) { return List.of(); }
    @Override public BlockPos getClosestStructure(String name, BlockPos pos, boolean findUnexplored) { return null; }
}
