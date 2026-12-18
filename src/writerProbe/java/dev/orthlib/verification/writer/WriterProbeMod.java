package dev.orthlib.verification.writer;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;

/**
 * OrthLib's pixel probes, a client fixture excluded from production artifacts: the plain writer's (step O4), which acts
 * only when {@code -Dorthlib.writerProbe.out} names a folder (see {@link WriterProbeClient}), and the item probe (step
 * O7), only when {@code -Dorthlib.itemProbe.out} does (see {@link ItemProbeClient}).
 */
@Mod(modid = WriterProbeMod.MOD_ID, name = "OrthLib Writer Probe", version = "1",
    clientSideOnly = true, dependencies = "required-after:orthlib", acceptableRemoteVersions = "*")
public final class WriterProbeMod {
    public static final String MOD_ID = "orthlib_writer_probe";

    @Mod.EventHandler
    public void initialized(FMLPostInitializationEvent event) {
        String out = System.getProperty("orthlib.writerProbe.out", "");
        if (!out.isEmpty()) MinecraftForge.EVENT_BUS.register(new WriterProbeClient(out));
        String items = System.getProperty("orthlib.itemProbe.out", "");
        if (!items.isEmpty()) MinecraftForge.EVENT_BUS.register(new ItemProbeClient(items));
    }
}
