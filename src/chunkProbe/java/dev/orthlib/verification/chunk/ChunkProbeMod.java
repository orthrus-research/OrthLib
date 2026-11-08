package dev.orthlib.verification.chunk;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;

/** Standalone isolated client fixture, excluded from production artifacts. */
@Mod(modid = ChunkProbeMod.MOD_ID, name = "OrthLib Native Chunk Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class ChunkProbeMod {
    public static final String MOD_ID = "orthlib_chunk_probe";

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        if (Boolean.getBoolean("orthlib.platform.enabled")) new ChunkProbeClient().install();
    }
}
